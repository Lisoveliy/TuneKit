package org.lisdev.tunekit.core.audio

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.lisdev.tunekit.AppContextHolder
import org.lisdev.tunekit.core.telemetry.DebugTelemetry
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.jvm.Volatile

/**
 * Android implementation of [StereoAudioCapture] backed by [AudioRecord].
 *
 * Initialization first tries to open the microphone with
 * `CHANNEL_IN_STEREO` using the preferred source first and then the automatic
 * fallback order: in stereo `UNPROCESSED` (when advertised) → `MIC` →
 * `VOICE_RECOGNITION`; on several Samsung devices the `VOICE_RECOGNITION`
 * source initializes a stereo stream but does not route the built-in
 * microphones to its channels, while the generic `MIC` source provides
 * working stereo. When every stereo attempt fails, the capture falls back to
 * `CHANNEL_IN_MONO` with the auto order `UNPROCESSED` → `VOICE_RECOGNITION`
 * → `MIC`. A non-[AudioSourcePreference.Auto] preference is tried first in
 * both modes; if it cannot be opened the remaining sources are attempted in
 * the automatic order (see [audioSourceCandidates]). Stereo chunks carry
 * separate left and right buffers; mono fallback chunks carry only the left
 * buffer. Only chunks from the generic `MIC` source are flagged as
 * [StereoAudioChunk.processedSource]. Chunk buffers are pooled and recycled
 * through [recycle] keeping steady-state capture allocation-free. The capture
 * lifetime follows the same three-state machine (idle → running → stopping)
 * as [AudioCapture].
 *
 * @param preferredSource Source selection preference of this capture
 * instance.
 */
actual class StereoAudioCapture actual constructor(private val preferredSource: AudioSourcePreference) {

    /** Lifetime state of the single capture session owned by this instance. */
    private enum class CaptureState {
        /** No session: a collection may enter [RUNNING]. */
        IDLE,

        /** A collection is running and owns the [record] slot. */
        RUNNING,

        /** [stop] was called; terminal, no new session starts. */
        STOPPING,
    }

    private val state = AtomicReference(CaptureState.IDLE)

    @Volatile
    private var record: AudioRecord? = null

    /** Chunk objects handed back by the consumer, ready for reuse. */
    private val freeChunks = ArrayDeque<StereoAudioChunk>()

    actual fun start(): Flow<StereoAudioChunk> {
        val stats = CaptureStats()
        val chunkChannel = Channel<StereoAudioChunk>(
            capacity = CHUNK_CHANNEL_CAPACITY,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
            onUndeliveredElement = { chunk ->
                stats.dropped.incrementAndGet()
                returnChunk(chunk)
            },
        )
        return flow {
            if (!state.compareAndSet(CaptureState.IDLE, CaptureState.RUNNING)) {
                throw IllegalStateException("StereoAudioCapture can only be collected once at a time")
            }
            try {
                val initialized = createRecord()
                if (initialized == null) {
                    throw IllegalStateException("AudioRecord initialization failed")
                }
                val created = initialized.record
                record = created
                DebugTelemetry.log("audio") {
                    "start source=${initialized.sourceName} channels=${initialized.channels} " +
                        "sampleRate=${AudioFormatSpec.SAMPLE_RATE} chunk=$CHUNK_FRAMES " +
                        "bufferFrames=${created.bufferSizeInFrames}"
                }
                val startedAtNanos = System.nanoTime()
                try {
                    created.startRecording()
                    coroutineScope {
                        val reader = launch(Dispatchers.IO) {
                            readLoop(
                                created,
                                initialized.channels,
                                initialized.processed,
                                chunkChannel,
                                stats,
                                startedAtNanos,
                            )
                        }
                        try {
                            for (chunk in chunkChannel) {
                                stats.delivered.incrementAndGet()
                                emit(chunk)
                            }
                        } finally {
                            reader.cancel()
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } finally {
                    runCatching { created.stop() }
                    runCatching { created.release() }
                    if (record === created) record = null
                    val wallMs = (System.nanoTime() - startedAtNanos) / NANOS_PER_MILLI
                    DebugTelemetry.log("audio") {
                        "session_end channels=${initialized.channels} chunks=${stats.readChunks.get()} " +
                            "frames=${stats.frames.get()} dropped=${stats.dropped.get()} " +
                            "delivered=${stats.delivered.get()} wallMs=$wallMs"
                    }
                }
            } finally {
                state.compareAndSet(CaptureState.RUNNING, CaptureState.IDLE)
            }
        }
    }

    actual fun recycle(chunk: StereoAudioChunk) = returnChunk(chunk)

    actual fun stop() {
        val previous = state.get()
        if (state.compareAndSet(CaptureState.IDLE, CaptureState.STOPPING)) {
            DebugTelemetry.log("audio") { "stop previous=$previous" }
            return
        }
        state.compareAndSet(CaptureState.RUNNING, CaptureState.STOPPING)
        DebugTelemetry.log("audio") { "stop previous=$previous" }
        record?.let { active -> runCatching { active.stop() } }
    }

    /**
     * Blocking read loop running off the collector coroutine. Reads interleaved
     * frames, deinterleaves stereo samples and offers chunks without
     * suspending; a full channel drops the oldest pending chunk.
     */
    private suspend fun readLoop(
        created: AudioRecord,
        channels: Int,
        processed: Boolean,
        channel: Channel<StereoAudioChunk>,
        stats: CaptureStats,
        startedAtNanos: Long,
    ) {
        val shortBuffer = ShortArray(CHUNK_FRAMES * channels)
        var lastStatsAtNanos = System.nanoTime()
        while (currentCoroutineContext().isActive && state.get() == CaptureState.RUNNING) {
            val read = created.read(shortBuffer, 0, shortBuffer.size, AudioRecord.READ_BLOCKING)
            if (read > 0) {
                val frames = (read / channels).coerceAtMost(CHUNK_FRAMES)
                if (frames <= 0) {
                    delay(NO_DATA_PAUSE_MS)
                    continue
                }
                stats.readChunks.incrementAndGet()
                stats.frames.addAndGet(frames.toLong())
                val chunk = obtainChunk(channels, processed)
                if (channels == 2) {
                    val left = chunk.left
                    val right = chunk.right!!
                    for (index in 0 until frames) {
                        left[index] = shortBuffer[index * 2] / FULL_SCALE
                        right[index] = shortBuffer[index * 2 + 1] / FULL_SCALE
                    }
                    if (frames < CHUNK_FRAMES) {
                        left.fill(0f, frames, CHUNK_FRAMES)
                        right.fill(0f, frames, CHUNK_FRAMES)
                    }
                } else {
                    val left = chunk.left
                    for (index in 0 until frames) {
                        left[index] = shortBuffer[index] / FULL_SCALE
                    }
                    if (frames < CHUNK_FRAMES) {
                        left.fill(0f, frames, CHUNK_FRAMES)
                    }
                }
                if (channel.trySend(chunk).isFailure) {
                    returnChunk(chunk)
                }
                val now = System.nanoTime()
                if (now - lastStatsAtNanos >= STATS_PERIOD_NANOS) {
                    lastStatsAtNanos = now
                    logStats(stats, startedAtNanos, now, channels)
                }
            } else if (read < 0) {
                DebugTelemetry.log("audio") { "read_error code=$read state=${state.get()}" }
                break
            } else {
                delay(NO_DATA_PAUSE_MS)
            }
        }
        channel.close()
    }

    /** Emits a capture health line with frame, drop and channel counters. */
    private fun logStats(stats: CaptureStats, startedAtNanos: Long, nowNanos: Long, channels: Int) {
        val wallMs = (nowNanos - startedAtNanos) / NANOS_PER_MILLI
        val frames = stats.frames.get()
        val audioMs = frames * 1_000L / AudioFormatSpec.SAMPLE_RATE
        DebugTelemetry.log("audio") {
            "stats wallMs=$wallMs audioMs=$audioMs channels=$channels " +
                "chunks=${stats.readChunks.get()} dropped=${stats.dropped.get()} " +
                "delivered=${stats.delivered.get()} state=${state.get()}"
        }
    }

    /** Counters of one capture session used by debug telemetry. */
    private class CaptureStats {
        val readChunks = AtomicLong()
        val frames = AtomicLong()
        val dropped = AtomicLong()
        val delivered = AtomicLong()
    }

    /** Takes a pooled chunk matching the active channel count or allocates one. */
    private fun obtainChunk(channels: Int, processed: Boolean): StereoAudioChunk = synchronized(freeChunks) {
        val iterator = freeChunks.iterator()
        while (iterator.hasNext()) {
            val candidate = iterator.next()
            val matches = (candidate.right != null) == (channels == 2) &&
                candidate.processedSource == processed
            if (matches) {
                iterator.remove()
                return candidate
            }
        }
        if (channels == 2) {
            StereoAudioChunk(
                left = FloatArray(CHUNK_FRAMES),
                right = FloatArray(CHUNK_FRAMES),
                frameCount = CHUNK_FRAMES,
                processedSource = processed,
            )
        } else {
            StereoAudioChunk(
                left = FloatArray(CHUNK_FRAMES),
                right = null,
                frameCount = CHUNK_FRAMES,
                processedSource = processed,
            )
        }
    }

    /** Returns a chunk to the pool; foreign chunks are ignored. */
    private fun returnChunk(chunk: StereoAudioChunk) {
        if (chunk.left.size != CHUNK_FRAMES) return
        val right = chunk.right
        if (right != null && right.size != CHUNK_FRAMES) return
        synchronized(freeChunks) {
            if (freeChunks.size < MAX_POOLED_CHUNKS) {
                freeChunks.addLast(chunk)
            }
        }
    }

    /**
     * Creates an initialized [AudioRecord]: stereo first across source
     * candidates, then mono fallback. Returns `null` when nothing initializes.
     * Throws [MicrophonePermissionDeniedException] before any device call when
     * the runtime permission is missing.
     */
    private fun createRecord(): InitializedRecord? {
        if (!isMicrophonePermissionGranted()) {
            throw MicrophonePermissionDeniedException()
        }
        val unprocessedSupported = isUnprocessedSourceSupported()
        if (!unprocessedSupported && preferredSource == AudioSourcePreference.Unprocessed) {
            DebugTelemetry.log("audio") {
                "source_skipped source=UNPROCESSED reason=unsupported"
            }
        }
        val stereo = tryCreateRecord(
            candidates = sourceCandidates(stereo = true, unprocessedSupported = unprocessedSupported),
            channels = 2,
        )
        if (stereo != null) return stereo
        DebugTelemetry.log("audio") { "stereo_fallback reason=no_stereo_source" }
        return tryCreateRecord(
            candidates = sourceCandidates(stereo = false, unprocessedSupported = unprocessedSupported),
            channels = 1,
        )
    }

    /** Builds the ordered source candidates for the selected preference. */
    private fun sourceCandidates(stereo: Boolean, unprocessedSupported: Boolean): List<SourceCandidate> =
        audioSourceCandidates(
            preferred = preferredSource,
            unprocessedSupported = unprocessedSupported,
            stereo = stereo,
        ).map { preference ->
            when (preference) {
                AudioSourcePreference.Unprocessed ->
                    SourceCandidate(MediaRecorder.AudioSource.UNPROCESSED, "UNPROCESSED")

                AudioSourcePreference.VoiceRecognition ->
                    SourceCandidate(MediaRecorder.AudioSource.VOICE_RECOGNITION, "VOICE_RECOGNITION")

                AudioSourcePreference.Mic -> SourceCandidate(MediaRecorder.AudioSource.MIC, "MIC")

                AudioSourcePreference.Auto -> error("Unresolved audio source preference")
            }
        }

    /** Tries every source candidate with the requested channel count. */
    private fun tryCreateRecord(candidates: List<SourceCandidate>, channels: Int): InitializedRecord? {
        val channelMask = if (channels == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val minBufferBytes = AudioRecord.getMinBufferSize(
            AudioFormatSpec.SAMPLE_RATE,
            channelMask,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBufferBytes <= 0) {
            DebugTelemetry.log("audio") {
                "init_failed channels=$channels minBufferBytes=$minBufferBytes"
            }
            return null
        }
        val bytesPerFrame = channels * AudioFormatSpec.BYTES_PER_SAMPLE
        val bufferBytes = maxOf(minBufferBytes * 2, CHUNK_FRAMES * bytesPerFrame * 4)
        for (candidate in candidates) {
            val created = try {
                AudioRecord(
                    candidate.source,
                    AudioFormatSpec.SAMPLE_RATE,
                    channelMask,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferBytes,
                )
            } catch (e: Exception) {
                DebugTelemetry.log("audio") {
                    "source_failed source=${candidate.name} channels=$channels " +
                        "error=${e.javaClass.simpleName}:${e.message}"
                }
                continue
            }
            if (created.state == AudioRecord.STATE_INITIALIZED) {
                DebugTelemetry.log("audio") {
                    "source_selected source=${candidate.name} channels=$channels"
                }
                return InitializedRecord(
                    record = created,
                    sourceName = candidate.name,
                    channels = channels,
                    processed = candidate.name == "MIC",
                )
            }
            DebugTelemetry.log("audio") {
                "source_failed source=${candidate.name} channels=$channels state=${created.state}"
            }
            runCatching { created.release() }
        }
        DebugTelemetry.log("audio") {
            "init_failed channels=$channels no_source minBufferBytes=$minBufferBytes bufferBytes=$bufferBytes"
        }
        return null
    }

    /** Whether the device advertises the raw `UNPROCESSED` audio source. */
    private fun isUnprocessedSourceSupported(): Boolean = runCatching {
        val audioManager = AppContextHolder.context
            .getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        audioManager?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
    }.getOrDefault(false)

    /** One audio source candidate for [tryCreateRecord]. */
    private class SourceCandidate(val source: Int, val name: String)

    /** Successfully initialized [AudioRecord], its source name and channel count. */
    private class InitializedRecord(
        val record: AudioRecord,
        val sourceName: String,
        val channels: Int,
        val processed: Boolean,
    )

    private companion object {
        /** Frames per emitted chunk: ~11.6 ms of audio at 44.1 kHz. */
        const val CHUNK_FRAMES = 512

        /** Capacity of the chunk handover channel: about 46 ms of audio. */
        const val CHUNK_CHANNEL_CAPACITY = 4

        /** Maximum number of pooled chunk objects kept for reuse. */
        const val MAX_POOLED_CHUNKS = 16

        /** Scale converting 16-bit PCM samples to `-1f..1f` floats. */
        const val FULL_SCALE = 32768f

        /** Pause between reads that return no data yet, milliseconds. */
        const val NO_DATA_PAUSE_MS = 2L

        /** Period of the capture health telemetry lines, nanoseconds. */
        const val STATS_PERIOD_NANOS = 1_000_000_000L

        /** Nanoseconds in one millisecond. */
        const val NANOS_PER_MILLI = 1_000_000L
    }
}
