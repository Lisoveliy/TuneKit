package org.lisdev.tunekit.core.dsp

/**
 * One analyzed spectrum frame emitted by [SpectrumAnalyzer].
 *
 * @property index Sequential frame number starting at zero.
 * @property levelsDb Averaged spectrum levels in dBFS; snapshot owned by
 * the caller.
 * @property peak Main peak of the averaged spectrum in 20 Hz – 20 kHz.
 * @property timestampSeconds Frame timestamp: monotonic time supplied to
 * [SpectrumAnalyzer.feed] or the audio sample clock when no timestamp was
 * supplied.
 * @property intervalSeconds Actual interval since the previous frame used
 * by the averaging filter, or the nominal hop interval for the first frame.
 * @property sampleDelaySamples Samples of the current input chunk that were
 * already accepted after this frame's window ended and are not part of it.
 * @property latency Digital path latency breakdown of this frame.
 */
data class SpectrumFrame(
    val index: Long,
    val levelsDb: FloatArray,
    val peak: SpectrumPeak?,
    val timestampSeconds: Double,
    val intervalSeconds: Float,
    val sampleDelaySamples: Int,
    val latency: LatencyBreakdown,
)

/**
 * Streaming spectrum analyzer: ring buffer, windowing, FFT, dBFS
 * normalization, exponential averaging and main peak extraction.
 *
 * Samples are pushed in arbitrary chunk sizes through [feed]. A new window
 * of [fftSize] samples is analyzed once the first window is filled and then
 * every [hopSamples] samples; the latest window always ends at the trigger
 * sample. All FFT working buffers are reused, while each emitted
 * [SpectrumFrame] owns a snapshot array of its averaged levels so the
 * consumer can keep the last frames for interpolation without copying.
 *
 * The analyzer is not thread-safe; it is expected to be driven from one
 * background analysis coroutine.
 *
 * @param fftSize FFT window length in samples; a power of two.
 * @param sampleRate Sample rate in hertz.
 * @param hopSamples Samples between consecutive frames, `1..fftSize`.
 * @param averagingTauMs Averaging time constant in milliseconds; `0`
 * disables smoothing.
 */
class SpectrumAnalyzer(
    val fftSize: Int,
    val sampleRate: Int,
    val hopSamples: Int,
    val averagingTauMs: Int,
) {

    init {
        require(fftSize >= 2) { "FFT size must be at least 2: $fftSize" }
        require(sampleRate > 0) { "Sample rate must be positive: $sampleRate" }
        require(hopSamples in 1..fftSize) {
            "Hop $hopSamples must be within 1..$fftSize"
        }
        require(averagingTauMs >= 0) {
            "Averaging time constant must be non-negative: $averagingTauMs"
        }
    }

    /** Number of spectrum bins: `fftSize / 2 + 1`. */
    val binCount: Int = fftSize / 2 + 1

    private val transform = SpectrumTransform(fftSize, sampleRate)
    private val averager = PowerSpectrumAverager(binCount, averagingTauMs)

    /** Circular input buffer of the latest [fftSize] samples. */
    private val ring = FloatArray(fftSize)

    /** Physical index of the next sample to write (oldest sample once full). */
    private var writePos = 0

    /** Samples until the next frame trigger. */
    private var countdown = fftSize

    /** Total samples accepted since creation or reset. */
    private var samplesFed = 0L

    /** Sequential frame counter. */
    private var nextFrameIndex = 0L

    /** Timestamp of the previous frame, seconds; NaN before the first. */
    private var previousFrameTimeSeconds = Double.NaN

    /** Contiguous window copied out of the ring before the transform. */
    private val window = FloatArray(fftSize)

    /** Raw dBFS levels of the current window. */
    private val rawDb = FloatArray(binCount)

    /** Averaged dBFS levels of the current frame. */
    private val averagedDb = FloatArray(binCount)

    /**
     * Drops the buffered samples, the averaging state and the frame clock,
     * returning the analyzer to its freshly constructed state.
     */
    fun reset() {
        writePos = 0
        countdown = fftSize
        samplesFed = 0L
        nextFrameIndex = 0L
        previousFrameTimeSeconds = Double.NaN
        averager.reset()
    }

    /**
     * Feeds input samples and returns all spectrum frames completed by them.
     *
     * A chunk can complete zero, one or several frames. Every resulting
     * frame carries a snapshot of the averaged levels and its latency
     * breakdown, where [SpectrumFrame.sampleDelaySamples] is the number of
     * trailing samples of the same chunk accepted after that frame's window
     * ended.
     *
     * @param samples Source buffer.
     * @param offset Start index of the samples in [samples].
     * @param count Number of samples to feed.
     * @param timestampNanos Optional monotonic timestamp of the chunk in
     * nanoseconds; defaults to [NO_TIMESTAMP], which uses the audio sample
     * clock instead.
     * @return Frames completed by this chunk in chronological order.
     */
    fun feed(
        samples: FloatArray,
        offset: Int = 0,
        count: Int = samples.size - offset,
        timestampNanos: Long = NO_TIMESTAMP,
    ): List<SpectrumFrame> {
        require(offset >= 0 && count >= 0 && offset + count <= samples.size) {
            "Invalid range [$offset, ${offset + count}) in ${samples.size} samples"
        }
        if (count == 0) return emptyList()

        val frames = ArrayList<SpectrumFrame>(1 + count / hopSamples)
        for (local in 0 until count) {
            ring[writePos] = samples[offset + local]
            writePos++
            if (writePos == fftSize) writePos = 0
            samplesFed++
            countdown--
            if (countdown == 0) {
                val trailingSamples = count - 1 - local
                frames += emitFrame(trailingSamples, timestampNanos)
                countdown = hopSamples
            }
        }
        return frames
    }

    /** Copies the latest ring window, transforms and averages it. */
    private fun emitFrame(trailingSamples: Int, timestampNanos: Long): SpectrumFrame {
        var read = writePos
        for (i in 0 until fftSize) {
            window[i] = ring[read]
            read++
            if (read == fftSize) read = 0
        }
        transform.computeDb(window, 0, rawDb)

        val rawFrameTimeSeconds = if (timestampNanos == NO_TIMESTAMP) {
            samplesFed.toDouble() / sampleRate
        } else {
            val trailingNanos = trailingSamples.toLong() * NANOS_PER_SECOND / sampleRate
            (timestampNanos - trailingNanos) / NANOS_PER_SECOND.toDouble()
        }
        val nominalInterval = hopSamples.toDouble() / sampleRate
        val frameTimeSeconds: Double
        val intervalSeconds: Double
        val previousTime = previousFrameTimeSeconds
        if (previousTime.isNaN()) {
            frameTimeSeconds = rawFrameTimeSeconds
            intervalSeconds = nominalInterval
        } else if (rawFrameTimeSeconds > previousTime) {
            frameTimeSeconds = rawFrameTimeSeconds
            intervalSeconds = rawFrameTimeSeconds - previousTime
        } else {
            // Chunks drained from a capture backlog can arrive almost at the
            // same moment; subtracting their trailing samples would make the
            // frame clock move backwards. Keep the frame clock monotonic by
            // advancing one nominal hop instead.
            frameTimeSeconds = previousTime + nominalInterval
            intervalSeconds = nominalInterval
        }
        previousFrameTimeSeconds = frameTimeSeconds

        averager.process(rawDb, intervalSeconds.toFloat(), averagedDb)
        val peak = findSpectrumPeak(averagedDb, fftSize, sampleRate)
        val latency = LatencyBreakdown(
            sampleDelaySamples = trailingSamples,
            fftSamples = fftSize,
            hopSamples = hopSamples,
            sampleRate = sampleRate,
            averagingTauMs = averagingTauMs,
        )
        return SpectrumFrame(
            index = nextFrameIndex++,
            levelsDb = averagedDb.copyOf(),
            peak = peak,
            timestampSeconds = frameTimeSeconds,
            intervalSeconds = intervalSeconds.toFloat(),
            sampleDelaySamples = trailingSamples,
            latency = latency,
        )
    }

    companion object {
        /** Sentinel timestamp requesting the audio sample clock. */
        const val NO_TIMESTAMP: Long = Long.MIN_VALUE

        /** Nanoseconds in one second. */
        private const val NANOS_PER_SECOND: Long = 1_000_000_000L
    }
}
