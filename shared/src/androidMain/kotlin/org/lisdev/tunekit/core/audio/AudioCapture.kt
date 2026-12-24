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
actual class AudioCapture {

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
                    "start source=${initialized.sourceName} " +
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
                            readLoop(created, chunkChannel, stats, startedAtNanos, pcmDump)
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
     * oldest pending chunk, keeping the pipeline latency-bounded. Ends on a
     * device error, when the state leaves [CaptureState.RUNNING] ([stop])
     * or when the coroutine is cancelled.
     */
    private suspend fun readLoop(
        created: AudioRecord,
        channel: Channel<FloatArray>,
        stats: CaptureStats,
        startedAtNanos: Long,
        pcmDump: DebugAudioRecorder,
    ) {
        val shortBuffer = ShortArray(CHUNK_FRAMES)
        var lastStatsAtNanos = System.nanoTime()
        while (currentCoroutineContext().isActive && state.get() == CaptureState.RUNNING) {
            val read = created.read(shortBuffer, 0, shortBuffer.size, AudioRecord.READ_BLOCKING)
            if (read > 0) {
                stats.readChunks.incrementAndGet()
                stats.frames.addAndGet(read.toLong())
                pcmDump.write(shortBuffer, read)
                val chunk = obtainChunk()
                for (index in 0 until read) {
                    chunk[index] = shortBuffer[index] / FULL_SCALE
                }
                if (read < CHUNK_FRAMES) {
                    chunk.fill(0f, read, CHUNK_FRAMES)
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
     * Tries audio sources from rawest to most processed: `UNPROCESSED` when
     * the device reports support, then `VOICE_RECOGNITION`, then `MIC` as
     * the last fallback. Each candidate that throws or reports an
     * uninitialized state is released before trying the next one.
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
        val minBufferBytes = AudioRecord.getMinBufferSize(
            AudioFormatSpec.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBufferBytes <= 0) {
            DebugTelemetry.log("audio") { "init_failed minBufferBytes=$minBufferBytes" }
            return null
        }
        val bufferBytes = maxOf(
            minBufferBytes * 2,
            CHUNK_FRAMES * AudioFormatSpec.BYTES_PER_FRAME * 4,
        )
        val candidates = buildList {
            if (isUnprocessedSourceSupported()) {
                add(SourceCandidate(MediaRecorder.AudioSource.UNPROCESSED, "UNPROCESSED"))
            } else {
                DebugTelemetry.log("audio") {
                    "source_skipped source=UNPROCESSED reason=unsupported"
                }
            }
            add(SourceCandidate(MediaRecorder.AudioSource.VOICE_RECOGNITION, "VOICE_RECOGNITION"))
            add(SourceCandidate(MediaRecorder.AudioSource.MIC, "MIC"))
        }
        for (candidate in candidates) {
            val created = try {
                AudioRecord(
                    candidate.source,
                    AudioFormatSpec.SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferBytes,
                )
            } catch (e: Exception) {
                DebugTelemetry.log("audio") {
                    "source_failed source=${candidate.name} " +
                        "error=${e.javaClass.simpleName}:${e.message}"
                }
                continue
            }
            if (created.state == AudioRecord.STATE_INITIALIZED) {
                DebugTelemetry.log("audio") { "source_selected source=${candidate.name}" }
                return InitializedRecord(created, candidate.name)
            }
            DebugTelemetry.log("audio") {
                "source_failed source=${candidate.name} state=${created.state}"
            }
            runCatching { created.release() }
        }
        DebugTelemetry.log("audio") {
            "init_failed no_source minBufferBytes=$minBufferBytes bufferBytes=$bufferBytes"
        }
        return null
    }

    /** Whether the device advertises the raw `UNPROCESSED` audio source. */
    private fun isUnprocessedSourceSupported(): Boolean = runCatching {
        val audioManager = AppContextHolder.context
            .getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        audioManager?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
    }.getOrDefault(false)

    /** One audio source candidate for [createRecord]. */
    private class SourceCandidate(val source: Int, val name: String)

    /** Successfully initialized [AudioRecord] and the chosen source name. */
    private class InitializedRecord(val record: AudioRecord, val sourceName: String)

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
