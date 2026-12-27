package org.lisdev.tunekit.core.audio

import android.media.AudioFormat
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
import org.lisdev.tunekit.core.telemetry.DebugAudioRecorder
import org.lisdev.tunekit.core.telemetry.DebugTelemetry
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.jvm.Volatile

/**
 * Android implementation of [AudioCapture] backed by [AudioRecord].
 *
 * The device is initialized lazily: the recording stream is opened when the
 * returned flow is collected. The blocking device reads run on a dedicated
 * coroutine on [Dispatchers.IO]; the consumer receives the chunks over a
 * small bounded channel that drops the oldest chunk when the consumer falls
 * behind, so the analysis always sees the freshest audio instead of a
 * growing backlog. Chunk buffers are recycled through [recycle] and pooled,
 * keeping steady-state recording allocation-free; a chunk received from the
 * flow must be copied before it is recycled.
 *
 * The lifetime of the capture is guarded by a three-state machine
 * ([CaptureState]): the flow collection enters `RUNNING` from `IDLE` via
 * `compareAndSet`, so a second simultaneous collection fails fast instead
 * of overwriting the `record` slot and leaking a stream; [stop] moves the
 * state to the terminal `STOPPING`, which the read loop observes and which
 * pre-empts a collection that has not started yet (the stop signal can no
 * longer be erased by the cold flow body).
 *
 * The stream is stopped and released once the collection ends, is cancelled
 * or [stop] is called. Starting without the runtime microphone permission
 * fails with [MicrophonePermissionDeniedException] before any device
 * allocation; a device-level failure (no microphone, unsupported format)
 * fails with [IllegalStateException].
 */
actual class AudioCapture actual constructor(
    private val preferredSource: AudioSourcePreference,
    private val channel: AudioChannelPreference,
) {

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

    /** Chunk buffers handed back by the consumer, ready for reuse. */
    private val freeBuffers = ArrayDeque<FloatArray>()

    actual fun start(): Flow<FloatArray> {
        val stats = CaptureStats()
        // Dropped chunks (oldest on overflow, leftovers on close) are
        // reclaimed by the channel itself, so no buffer can slip through.
        val chunkChannel = Channel<FloatArray>(
            capacity = CHUNK_CHANNEL_CAPACITY,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
            onUndeliveredElement = { chunk ->
                stats.dropped.incrementAndGet()
                returnChunk(chunk)
            },
        )
        return flow {
            if (!state.compareAndSet(CaptureState.IDLE, CaptureState.RUNNING)) {
                throw IllegalStateException(
                    "AudioCapture can only be collected once at a time",
                )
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
                        "channelMode=${channel.name} " +
                        "sampleRate=${AudioFormatSpec.SAMPLE_RATE} chunk=$CHUNK_FRAMES " +
                        "channelCapacity=$CHUNK_CHANNEL_CAPACITY " +
                        "bufferFrames=${created.bufferSizeInFrames}"
                }
                val startedAtNanos = System.nanoTime()
                val pcmDump = DebugAudioRecorder()
                try {
                    created.startRecording()
                    pcmDump.start()
                    coroutineScope {
                        val reader = launch(Dispatchers.IO) {
                            readLoop(
                                created = created,
                                captureChannels = initialized.channels,
                                channel = chunkChannel,
                                stats = stats,
                                startedAtNanos = startedAtNanos,
                                pcmDump = pcmDump,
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
                    pcmDump.close()
                    releaseRecord(created)
                    val wallMs = (System.nanoTime() - startedAtNanos) / NANOS_PER_MILLI
                    DebugTelemetry.log("audio") {
                        "session_end chunks=${stats.readChunks.get()} frames=${stats.frames.get()} " +
                            "dropped=${stats.dropped.get()} delivered=${stats.delivered.get()} " +
                            "wallMs=$wallMs"
                    }
                }
            } finally {
                // RUNNING -> IDLE only: a session ended by stop() stays in
                // the terminal STOPPING per the contract, while a session
                // ended by the stream itself or by the consumer remains
                // reusable.
                state.compareAndSet(CaptureState.RUNNING, CaptureState.IDLE)
            }
        }
    }

    actual fun recycle(chunk: FloatArray) = returnChunk(chunk)

    actual fun stop() {
        val previous = state.get()
        // STOPPING is terminal for the session: set before starting a new
        // collection as well, so a stop() racing with the cold flow launch
        // wins and the collection fails fast instead of capturing anyway.
        if (state.compareAndSet(CaptureState.IDLE, CaptureState.STOPPING)) {
            DebugTelemetry.log("audio") { "stop previous=$previous" }
            return
        }
        state.compareAndSet(CaptureState.RUNNING, CaptureState.STOPPING)
        DebugTelemetry.log("audio") { "stop previous=$previous" }
        // Interrupting the blocking read unblocks the reader coroutine, which
        // exits its loop, closes the channel and ends the flow.
        record?.let { active -> runCatching { active.stop() } }
    }

    /**
     * Blocking read loop running off the collector coroutine. Reads chunks
     * of [CHUNK_FRAMES] frames, converts them to `-1f..1f` floats and offers
     * them to the channel without suspending; a full channel drops the
     * oldest pending chunk, keeping the pipeline latency-bounded. A stereo
     * capture stream is reduced to the selected [channel] (summed mix, left
     * or right channel), a mono stream is passed through. Ends on a device
     * error, when the state leaves [CaptureState.RUNNING] ([stop]) or when
     * the coroutine is cancelled.
     */
    private suspend fun readLoop(
        created: AudioRecord,
        captureChannels: Int,
        channel: Channel<FloatArray>,
        stats: CaptureStats,
        startedAtNanos: Long,
        pcmDump: DebugAudioRecorder,
    ) {
        val shortBuffer = ShortArray(CHUNK_FRAMES * captureChannels)
        val pcmStereoBuffer = if (captureChannels == 2) ShortArray(CHUNK_FRAMES) else null
        var lastStatsAtNanos = System.nanoTime()
        while (currentCoroutineContext().isActive && state.get() == CaptureState.RUNNING) {
            val read = created.read(shortBuffer, 0, shortBuffer.size, AudioRecord.READ_BLOCKING)
            if (read > 0) {
                val frames = (read / captureChannels).coerceAtMost(CHUNK_FRAMES)
                if (frames <= 0) {
                    delay(NO_DATA_PAUSE_MS)
                    continue
                }
                stats.readChunks.incrementAndGet()
                stats.frames.addAndGet(frames.toLong())
                if (captureChannels == 1) {
                    pcmDump.write(shortBuffer, frames)
                } else if (pcmStereoBuffer != null && pcmDump.isActive()) {
                    writeStereoPcmDump(
                        interleaved = shortBuffer,
                        frames = frames,
                        output = pcmStereoBuffer,
                        mode = channelModeForExtraction(),
                        pcmDump = pcmDump,
                    )
                }
                val chunk = obtainChunk()
                if (captureChannels == 2) {
                    when (channelModeForExtraction()) {
                        AudioChannelPreference.Sum -> {
                            for (index in 0 until frames) {
                                val mixed = (shortBuffer[index * 2] + shortBuffer[index * 2 + 1]) * 0.5f
                                chunk[index] = mixed / FULL_SCALE
                            }
                        }

                        AudioChannelPreference.Right -> {
                            for (index in 0 until frames) {
                                chunk[index] = shortBuffer[index * 2 + 1] / FULL_SCALE
                            }
                        }

                        else -> {
                            for (index in 0 until frames) {
                                chunk[index] = shortBuffer[index * 2] / FULL_SCALE
                            }
                        }
                    }
                } else {
                    for (index in 0 until frames) {
                        chunk[index] = shortBuffer[index] / FULL_SCALE
                    }
                }
                if (frames < CHUNK_FRAMES) {
                    chunk.fill(0f, frames, CHUNK_FRAMES)
                }
                if (channel.trySend(chunk).isFailure) {
                    // The channel is closed (the flow ended): recycle the
                    // buffer here since no consumer will get it.
                    returnChunk(chunk)
                }
                val now = System.nanoTime()
                if (now - lastStatsAtNanos >= STATS_PERIOD_NANOS) {
                    lastStatsAtNanos = now
                    logStats(stats, startedAtNanos, now)
                }
            } else if (read < 0) {
                // A negative read is a device error; the stream ends.
                DebugTelemetry.log("audio") { "read_error code=$read state=${state.get()}" }
                break
            } else {
                delay(NO_DATA_PAUSE_MS)
            }
        }
        channel.close()
    }

    /** Effective channel extraction mode for a stereo capture stream. */
    private fun channelModeForExtraction(): AudioChannelPreference = when (channel) {
        AudioChannelPreference.Sum, AudioChannelPreference.Right -> channel
        else -> AudioChannelPreference.Left
    }

    /**
     * Writes the selected stereo channel (or its `(L + R) / 2` mix) to the
     * debug PCM dump as mono 16-bit samples, matching the emitted stream.
     */
    private fun writeStereoPcmDump(
        interleaved: ShortArray,
        frames: Int,
        output: ShortArray,
        mode: AudioChannelPreference,
        pcmDump: DebugAudioRecorder,
    ) {
        when (mode) {
            AudioChannelPreference.Sum -> {
                for (index in 0 until frames) {
                    val mixed = (interleaved[index * 2] + interleaved[index * 2 + 1]) / 2
                    output[index] = mixed.toShort()
                }
            }

            AudioChannelPreference.Right -> {
                for (index in 0 until frames) {
                    output[index] = interleaved[index * 2 + 1]
                }
            }

            else -> {
                for (index in 0 until frames) {
                    output[index] = interleaved[index * 2]
                }
            }
        }
        pcmDump.write(output, frames)
    }

    /**
     * Emits a compact capture health line: wall clock versus captured audio
     * time exposes a stalled device, while the dropped/delivered counters
     * show whether the analysis consumer falls behind the real-time input.
     */
    private fun logStats(stats: CaptureStats, startedAtNanos: Long, nowNanos: Long) {
        val wallMs = (nowNanos - startedAtNanos) / NANOS_PER_MILLI
        val frames = stats.frames.get()
        val audioMs = frames * 1_000L / AudioFormatSpec.SAMPLE_RATE
        DebugTelemetry.log("audio") {
            "stats wallMs=$wallMs audioMs=$audioMs chunks=${stats.readChunks.get()} " +
                "dropped=${stats.dropped.get()} delivered=${stats.delivered.get()} state=${state.get()}"
        }
    }

    /** Counters of one capture session used by debug telemetry. */
    private class CaptureStats {

        /** Chunks returned by [AudioRecord.read]. */
        val readChunks = AtomicLong()

        /** Captured PCM frames across all chunks. */
        val frames = AtomicLong()

        /** Chunks dropped before reaching the consumer. */
        val dropped = AtomicLong()

        /** Chunks delivered to the flow consumer. */
        val delivered = AtomicLong()
    }

    /** Takes a pooled chunk buffer or allocates a fresh one. */
    private fun obtainChunk(): FloatArray = synchronized(freeBuffers) {
        if (freeBuffers.isEmpty()) FloatArray(CHUNK_FRAMES) else freeBuffers.removeFirst()
    }

    /** Returns a chunk buffer to the pool; foreign arrays are ignored. */
    private fun returnChunk(chunk: FloatArray) {
        if (chunk.size != CHUNK_FRAMES) return
        synchronized(freeBuffers) { freeBuffers.addLast(chunk) }
    }

    /**
     * Creates an initialized [AudioRecord]; `null` when it is impossible.
     *
     * For [AudioChannelPreference.Mono] the capture opens `CHANNEL_IN_MONO`
     * directly with the automatic mono source order (preferred source first).
     * For `Sum`/`Left`/`Right` it first tries `CHANNEL_IN_STEREO` (preferred
     * source first, then the automatic stereo order) and falls back to the
     * mono stream when no stereo source initializes. Each candidate that
     * throws or reports an uninitialized state is released before trying the
     * next one.
     *
     * Throws [MicrophonePermissionDeniedException] when the runtime
     * `RECORD_AUDIO` permission is not granted: the check runs before the
     * constructors, so the caller can tell the permission denial apart from
     * a missing microphone ([AudioRecord] hardware problems) and the
     * platform `SecurityException` never escapes out of the device calls.
     */
    private fun createRecord(): InitializedRecord? {
        if (!isMicrophonePermissionGranted()) {
            throw MicrophonePermissionDeniedException()
        }
        val unprocessedSupported = isUnprocessedSourceSupported()
        if (!unprocessedSupported) {
            DebugTelemetry.log("audio") {
                "source_skipped source=UNPROCESSED reason=unsupported"
            }
        }
        if (channel != AudioChannelPreference.Mono) {
            val stereo = tryCreateRecord(
                candidates = sourceCandidates(stereo = true, unprocessedSupported = unprocessedSupported),
                channels = 2,
            )
            if (stereo != null) return stereo
            DebugTelemetry.log("audio") { "stereo_fallback reason=no_stereo_source" }
        }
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

    /** Tries every source candidate with the requested capture channel count. */
    private fun tryCreateRecord(candidates: List<SourceCandidate>, channels: Int): InitializedRecord? {
        val channelMask = if (channels == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val minBufferBytes = AudioRecord.getMinBufferSize(
            AudioFormatSpec.SAMPLE_RATE,
            channelMask,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBufferBytes <= 0) {
            DebugTelemetry.log("audio") { "init_failed channels=$channels minBufferBytes=$minBufferBytes" }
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
                return InitializedRecord(created, candidate.name, channels)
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

    /** One audio source candidate for [createRecord]. */
    private class SourceCandidate(val source: Int, val name: String)

    /** Successfully initialized [AudioRecord], its source name and channel count. */
    private class InitializedRecord(val record: AudioRecord, val sourceName: String, val channels: Int)

    /** Stops and releases the record unless it was released already. */
    private fun releaseRecord(created: AudioRecord) {
        if (record === created) record = null
        runCatching { created.stop() }
        runCatching { created.release() }
    }

    private companion object {
        /**
         * Frames per emitted chunk: ~11.6 ms of audio at
         * [AudioFormatSpec.SAMPLE_RATE]. Small chunks keep the analysis
         * window full of fresh samples without adding a multi-frame
         * capture delay.
         */
        const val CHUNK_FRAMES = 512

        /**
         * Capacity of the chunk handover channel: about 46 ms of audio.
         * Overflow drops the oldest pending chunk so the backlog never
         * grows, bounding the capture-to-analysis latency.
         */
        const val CHUNK_CHANNEL_CAPACITY = 4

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
