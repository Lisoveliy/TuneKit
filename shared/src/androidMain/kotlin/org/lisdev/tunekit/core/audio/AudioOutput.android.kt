package org.lisdev.tunekit.core.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import org.lisdev.tunekit.core.telemetry.DebugTelemetry
import kotlin.jvm.Volatile

/**
 * Android implementation of [createAudioOutput]: a streaming [AudioTrack]
 * routed to the media stream, fed by a dedicated output thread.
 *
 * The render callback runs on the output thread; the output keeps a bounded
 * streaming buffer, so underruns are handled by the platform track while the
 * generator renders the next chunk. To keep the synthesizer keyboard
 * responsive, the track is first created with the low-latency performance
 * mode and a small buffer; when the platform rejects that configuration the
 * output falls back to the framework minimum buffer in the regular mode. The
 * state transition is guarded by [lock], allowing [stop] to be called from
 * any thread (including the UI main thread) while the loop blocks in `write`.
 */
actual fun createAudioOutput(): AudioOutput = AndroidAudioOutput()

/**
 * [AudioOutput] backed by a streaming [AudioTrack].
 */
private class AndroidAudioOutput : AudioOutput {

    private val lock = Any()

    /** Whether the render loop should keep producing chunks. */
    @Volatile
    private var running = false

    /** Active platform track, `null` when no stream is open. */
    @Volatile
    private var track: AudioTrack? = null

    /** Number of frames the active track buffer can hold. */
    @Volatile
    private var activeBufferFrames = 0

    /** Background output thread of the active stream. */
    private var worker: Thread? = null

    override val bufferDurationMs: Long
        get() = activeBufferFrames.toLong() * 1000L / AudioFormatSpec.SAMPLE_RATE

    override fun start(fill: (FloatArray) -> Unit) {
        synchronized(lock) {
            check(!running) { "AudioOutput is already running" }
            val minBufferBytes = AudioTrack.getMinBufferSize(
                AudioFormatSpec.SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBufferBytes <= 0) {
                throw IllegalStateException("AudioTrack buffer size unavailable: $minBufferBytes")
            }
            val chunkBytes = CHUNK_FRAMES * AudioFormatSpec.BYTES_PER_FRAME
            val lowLatencyBytes = maxOf(chunkBytes * LOW_LATENCY_BUFFER_CHUNKS, chunkBytes)
            val safeBytes = maxOf(minBufferBytes, chunkBytes * SAFE_BUFFER_CHUNKS)
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            val format = AudioFormat.Builder()
                .setSampleRate(AudioFormatSpec.SAMPLE_RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
            // Small low-latency buffer first; fall back to the framework
            // minimum in low-latency mode and finally to the regular mode so
            // every device gets a working stream. Low-latency performance
            // mode exists only since API 26, so older platforms go straight
            // to the safe regular buffer instead of allocating a tiny buffer
            // without low-latency scheduling.
            val lowLatencySupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            val lowLatencyTrack = if (lowLatencySupported) {
                createTrack(attributes, format, lowLatencyBytes, lowLatency = true)
            } else {
                null
            }
            val created = lowLatencyTrack
                ?: (
                    if (lowLatencySupported) {
                        createTrack(attributes, format, safeBytes, lowLatency = true)
                    } else {
                        null
                    }
                    )
                ?: createTrack(attributes, format, safeBytes, lowLatency = false)
                ?: throw IllegalStateException("AudioTrack initialization failed")
            val startedWithLowLatency = lowLatencyTrack != null
            if (startedWithLowLatency) {
                // Some devices honor the low-latency mode only partially and
                // allocate a larger buffer than requested; shrinking the
                // effective buffer keeps the queued audio short for a
                // responsive keyboard. Failures keep the allocated size.
                runCatching { created.setBufferSizeInFrames(EFFECTIVE_BUFFER_CHUNKS * CHUNK_FRAMES) }
            }
            val effectiveFrames = created.bufferSizeInFrames.takeIf { it > 0 }
                ?: created.bufferCapacityInFrames
            val floatBuffer = FloatArray(CHUNK_FRAMES)
            val shortBuffer = ShortArray(CHUNK_FRAMES)
            val startedAtNanos = System.nanoTime()
            val outputThread = Thread(
                { renderLoop(created, fill, floatBuffer, shortBuffer, startedAtNanos) },
                "TuneKitAudioOutput",
            )
            track = created
            worker = outputThread
            activeBufferFrames = effectiveFrames
            running = true
            try {
                created.play()
                if (created.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    throw IllegalStateException("AudioTrack did not enter the playing state")
                }
                outputThread.start()
                DebugTelemetry.log("output") {
                    "start sampleRate=${AudioFormatSpec.SAMPLE_RATE} chunk=$CHUNK_FRAMES " +
                        "minBufferBytes=$minBufferBytes requestedBytes=" +
                        "${if (startedWithLowLatency) lowLatencyBytes else safeBytes} " +
                        "bufferBytes=${effectiveFrames * AudioFormatSpec.BYTES_PER_FRAME} " +
                        "capacityFrames=${created.bufferCapacityInFrames} " +
                        "perf=${created.safePerformanceMode()} lowLatency=$startedWithLowLatency"
                }
            } catch (e: Exception) {
                running = false
                track = null
                worker = null
                activeBufferFrames = 0
                runCatching { created.release() }
                throw IllegalStateException("AudioTrack start failed", e)
            }
        }
    }

    override fun stop() {
        val activeTrack: AudioTrack?
        val workerToJoin: Thread?
        synchronized(lock) {
            activeTrack = track
            workerToJoin = worker
            if (!running && activeTrack == null && workerToJoin == null) return
            running = false
            track = null
            worker = null
            activeBufferFrames = 0
            if (activeTrack != null) {
                // pause/flush unblock a pending blocking write; the track is
                // released only after the render thread has finished, so it
                // is never released while `write` is still using it.
                runCatching { activeTrack.pause() }
                runCatching { activeTrack.flush() }
                runCatching { activeTrack.stop() }
            }
        }
        if (workerToJoin != null && workerToJoin !== Thread.currentThread()) {
            runCatching { workerToJoin.join(STOP_JOIN_TIMEOUT_MS) }
        }
        // The render loop releases the track in its finally block; calling
        // release here covers the case where the thread never started or
        // did not exit within the join timeout, and is safe to repeat.
        activeTrack?.let { runCatching { it.release() } }
        DebugTelemetry.log("output") { "stop" }
    }

    /**
     * Builds and initializes a streaming track with the given buffer size and
     * performance mode; returns `null` when the platform rejects it.
     */
    private fun createTrack(
        attributes: AudioAttributes,
        format: AudioFormat,
        bufferBytes: Int,
        lowLatency: Boolean,
    ): AudioTrack? {
        val builder = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(bufferBytes)
        if (lowLatency && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        }
        val created = runCatching { builder.build() }.getOrNull() ?: return null
        if (created.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { created.release() }
            return null
        }
        return created
    }

    /**
     * Render loop running on the dedicated output thread: asks [fill] for
     * the next chunk, converts it to 16-bit PCM and writes it blocking until
     * the stream is stopped, an error occurs or the callback throws.
     */
    private fun renderLoop(
        activeTrack: AudioTrack,
        fill: (FloatArray) -> Unit,
        floatBuffer: FloatArray,
        shortBuffer: ShortArray,
        startedAtNanos: Long,
    ) {
        var frames = 0L
        var lastStatsAtNanos = System.nanoTime()
        try {
            while (running) {
                fill(floatBuffer)
                for (index in floatBuffer.indices) {
                    val sample = floatBuffer[index].let { if (it.isFinite()) it else 0f }
                    shortBuffer[index] = (sample.coerceIn(-1f, 1f) * FULL_SCALE).toInt().toShort()
                }
                val written = activeTrack.write(shortBuffer, 0, shortBuffer.size, AudioTrack.WRITE_BLOCKING)
                if (written < 0) {
                    DebugTelemetry.log("output") { "write_error code=$written" }
                    break
                }
                frames += written
                val now = System.nanoTime()
                if (now - lastStatsAtNanos >= STATS_PERIOD_NANOS) {
                    lastStatsAtNanos = now
                    val framesPerSec = frames * NANOS_PER_SECOND / (now - startedAtNanos).coerceAtLeast(1L)
                    DebugTelemetry.log("output") {
                        "stats frames=$frames framesPerSec=$framesPerSec " +
                            "capacityFrames=${activeTrack.bufferCapacityInFrames} " +
                            "bufferFrames=${activeTrack.bufferSizeInFrames} " +
                            "underruns=${activeTrack.underrunCount} perf=${activeTrack.safePerformanceMode()}"
                    }
                }
            }
        } catch (e: Exception) {
            if (running) {
                DebugTelemetry.log("output") { "error message=${e.message}" }
            }
        } finally {
            val underruns = runCatching { activeTrack.underrunCount }.getOrDefault(-1)
            DebugTelemetry.log("output") { "stream_end frames=$frames underruns=$underruns" }
            running = false
            runCatching { activeTrack.release() }
            synchronized(lock) {
                if (track === activeTrack) {
                    track = null
                    worker = null
                    activeBufferFrames = 0
                }
            }
        }
    }

    private companion object {
        /** Output chunk size in frames (~5.8 ms at 44.1 kHz). */
        const val CHUNK_FRAMES = 256

        /** Requested low-latency buffer size in chunks (~17.4 ms). */
        const val LOW_LATENCY_BUFFER_CHUNKS = 3

        /**
         * Effective low-latency buffer size in chunks (~29 ms): small enough
         * for a responsive keyboard while leaving enough headroom for the
         * output thread to be scheduled without underruns.
         */
        const val EFFECTIVE_BUFFER_CHUNKS = 5

        /** Fallback buffer size in chunks beyond the framework minimum. */
        const val SAFE_BUFFER_CHUNKS = 4

        /** Upper bound of the stop join wait; a stuck output thread must not freeze the caller. */
        const val STOP_JOIN_TIMEOUT_MS = 500L

        /** Interval of the output telemetry statistics. */
        const val STATS_PERIOD_NANOS = 1_000_000_000L

        /** Nanoseconds in one second. */
        const val NANOS_PER_SECOND = 1_000_000_000L

        /** Peak amplitude of 16-bit PCM. */
        const val FULL_SCALE = Short.MAX_VALUE.toFloat()
    }
}

/**
 * Performance mode of the track, or `-1` below API 26 where
 * [AudioTrack.getPerformanceMode] does not exist.
 */
private fun AudioTrack.safePerformanceMode(): Int =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) performanceMode else -1
