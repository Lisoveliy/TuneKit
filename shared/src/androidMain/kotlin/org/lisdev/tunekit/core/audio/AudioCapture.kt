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
import java.util.ArrayDeque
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
        // Dropped chunks (oldest on overflow, leftovers on close) are
        // reclaimed by the channel itself, so no buffer can slip through.
        val chunkChannel = Channel<FloatArray>(
            capacity = CHUNK_CHANNEL_CAPACITY,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
            onUndeliveredElement = { chunk -> returnChunk(chunk) },
        )
        return flow {
            if (!state.compareAndSet(CaptureState.IDLE, CaptureState.RUNNING)) {
                throw IllegalStateException(
                    "AudioCapture can only be collected once at a time",
                )
            }
            try {
                val created = createRecord()
                if (created == null) {
                    throw IllegalStateException("AudioRecord initialization failed")
                }
                record = created
                try {
                    created.startRecording()
                    coroutineScope {
                        val reader = launch(Dispatchers.IO) { readLoop(created, chunkChannel) }
                        try {
                            for (chunk in chunkChannel) {
                                emit(chunk)
                            }
                        } finally {
                            reader.cancel()
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } finally {
                    releaseRecord(created)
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
        // STOPPING is terminal for the session: set before starting a new
        // collection as well, so a stop() racing with the cold flow launch
        // wins and the collection fails fast instead of capturing anyway.
        if (state.compareAndSet(CaptureState.IDLE, CaptureState.STOPPING)) return
        state.compareAndSet(CaptureState.RUNNING, CaptureState.STOPPING)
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
    private suspend fun readLoop(created: AudioRecord, channel: Channel<FloatArray>) {
        val shortBuffer = ShortArray(CHUNK_FRAMES)
        while (currentCoroutineContext().isActive && state.get() == CaptureState.RUNNING) {
            val read = created.read(shortBuffer, 0, shortBuffer.size, AudioRecord.READ_BLOCKING)
            if (read > 0) {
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
            } else if (read < 0) {
                // A negative read is a device error; the stream ends.
                break
            } else {
                delay(NO_DATA_PAUSE_MS)
            }
        }
        channel.close()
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
     * Prefers the `UNPROCESSED` source when the device supports it: the
     * default [MediaRecorder.AudioSource.MIC] stream may run vendor DSP
     * (noise suppression, speech-tuned AGC and low-frequency roll-off)
     * that both weakens bass fundamentals and drains faint notes, which
     * the tuner's analysis does far better without. Devices without the
     * raw source fall back to the regular `MIC` path unchanged.
     *
     * Throws [MicrophonePermissionDeniedException] when the runtime
     * `RECORD_AUDIO` permission is not granted: the check runs before the
     * constructor, so the caller can tell the permission denial apart from
     * a missing microphone ([AudioRecord] hardware problems) and the
     * platform `SecurityException` never escapes out of the device calls.
     */
    private fun createRecord(): AudioRecord? {
        if (!isMicrophonePermissionGranted()) {
            throw MicrophonePermissionDeniedException()
        }
        createUnprocessedRecord()?.let { return it }
        val minBufferBytes = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBufferBytes <= 0) return null
        val bufferBytes = maxOf(minBufferBytes * 2, CHUNK_FRAMES * BYTES_PER_FRAME * 4)
        val created = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferBytes,
        )
        if (created.state == AudioRecord.STATE_INITIALIZED) return created
        runCatching { created.release() }
        return null
    }

    /**
     * Tries to open an `UNPROCESSED` record; `null` when the device does
     * not advertise the raw source or refuses the requested configuration.
     */
    private fun createUnprocessedRecord(): AudioRecord? {
        val manager = AppContextHolder.context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return null
        val supported = manager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        if (!supported) return null
        val bufferBytes = CHUNK_FRAMES * BYTES_PER_FRAME * 4
        val created = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.UNPROCESSED)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(bufferBytes)
            .build()
        if (created.state == AudioRecord.STATE_INITIALIZED) return created
        runCatching { created.release() }
        return null
    }

    /** Stops and releases the record unless it was released already. */
    private fun releaseRecord(created: AudioRecord) {
        if (record === created) record = null
        runCatching { created.stop() }
        runCatching { created.release() }
    }

    private companion object {
        /** Capture sample rate in hertz, mono per the tuner specification. */
        const val SAMPLE_RATE = 44_100

        /**
         * Frames per emitted chunk: ~11.6 ms of audio at [SAMPLE_RATE].
         * Small chunks keep the analysis window full of fresh samples
         * without adding a multi-frame capture delay.
         */
        const val CHUNK_FRAMES = 512

        /**
         * Capacity of the chunk handover channel: about 46 ms of audio.
         * Overflow drops the oldest pending chunk so the backlog never
         * grows, bounding the capture-to-analysis latency.
         */
        const val CHUNK_CHANNEL_CAPACITY = 4

        /** Bytes per 16-bit PCM frame. */
        const val BYTES_PER_FRAME = 2

        /** Scale converting 16-bit PCM samples to `-1f..1f` floats. */
        const val FULL_SCALE = 32768f

        /** Pause between reads that return no data yet, milliseconds. */
        const val NO_DATA_PAUSE_MS = 2L
    }
}
