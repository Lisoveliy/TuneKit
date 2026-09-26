package org.lisdev.tunekit.core.audio

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean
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
 * The stream is stopped and released once the collection ends, is cancelled
 * or [stop] is called.
 */
actual class AudioCapture {

    private val stopRequested = AtomicBoolean(false)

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
            stopRequested.set(false)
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
        }
    }

    actual fun recycle(chunk: FloatArray) = returnChunk(chunk)

    actual fun stop() {
        stopRequested.set(true)
        // Interrupting the blocking read unblocks the reader coroutine, which
        // exits its loop, closes the channel and ends the flow.
        record?.let { active -> runCatching { active.stop() } }
    }

    /**
     * Blocking read loop running off the collector coroutine. Reads chunks
     * of [CHUNK_FRAMES] frames, converts them to `-1f..1f` floats and offers
     * them to the channel without suspending; a full channel drops the
     * oldest pending chunk, keeping the pipeline latency-bounded. Ends on a
     * device error, on [stop] or when the coroutine is cancelled.
     */
    private suspend fun readLoop(created: AudioRecord, channel: Channel<FloatArray>) {
        val shortBuffer = ShortArray(CHUNK_FRAMES)
        while (currentCoroutineContext().isActive && !stopRequested.get()) {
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

    /** Creates an initialized [AudioRecord]; `null` when it is impossible. */
    private fun createRecord(): AudioRecord? {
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