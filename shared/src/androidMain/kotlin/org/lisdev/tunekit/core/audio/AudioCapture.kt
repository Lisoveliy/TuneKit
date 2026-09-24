package org.lisdev.tunekit.core.audio

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlin.jvm.Volatile

/**
 * Android implementation of [AudioCapture] backed by [AudioRecord].
 *
 * The device is initialized lazily: the recording stream is opened when the
 * returned flow is collected, is read in that (background) coroutine using
 * a blocking read and is stopped and released once the collection ends, is
 * cancelled or [stop] is called.
 */
actual class AudioCapture {

    private val stopRequested = AtomicBoolean(false)

    @Volatile
    private var record: AudioRecord? = null

    actual fun start(): Flow<FloatArray> = callbackFlow {
        stopRequested.set(false)
        val created = createRecord()
        if (created == null) {
            close(IllegalStateException("AudioRecord initialization failed"))
            return@callbackFlow
        }
        record = created
        val shortBuffer = ShortArray(CHUNK_FRAMES)
        try {
            created.startRecording()
            while (currentCoroutineContext().isActive && !stopRequested.get()) {
                val read = created.read(shortBuffer, 0, shortBuffer.size, AudioRecord.READ_BLOCKING)
                if (read > 0) {
                    val chunk = FloatArray(read)
                    for (index in 0 until read) {
                        chunk[index] = shortBuffer[index] / FULL_SCALE
                    }
                    send(chunk)
                } else if (read < 0) {
                    // A negative read is a device error; the stream ends.
                    break
                } else {
                    delay(NO_DATA_PAUSE_MS)
                }
            }
            close()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            close(e)
        } finally {
            releaseRecord(created)
        }
    }

    actual fun stop() {
        stopRequested.set(true)
        // Interrupting the blocking read unblocks the collector, which then
        // exits the loop and releases the device in the flow's `finally`.
        record?.let { active -> runCatching { active.stop() } }
    }

    /** Creates an initialized [AudioRecord]; `null` when it is impossible. */
    private fun createRecord(): AudioRecord? {
        val minBufferBytes = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBufferBytes <= 0) return null
        val bufferBytes = maxOf(minBufferBytes * 2, CHUNK_FRAMES * BYTES_PER_FRAME * 2)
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

        /** Frames per emitted chunk: about 46 ms of audio. */
        const val CHUNK_FRAMES = 2048

        /** Bytes per 16-bit PCM frame. */
        const val BYTES_PER_FRAME = 2

        /** Scale converting 16-bit PCM samples to `-1f..1f` floats. */
        const val FULL_SCALE = 32768f

        /** Pause between reads that return no data yet, milliseconds. */
        const val NO_DATA_PAUSE_MS = 2L
    }
}