package org.lisdev.tunekit.core.dsp

/**
 * Peak-hold tracker over the real FFT bin grid.
 *
 * Peak hold is maintained per control point of the analyzed spectrum: the
 * source FFT bins are used directly, and only very large FFT windows are
 * reduced to at most [MAX_CONTROL_FFT_SIZE] by max-pooling neighboring bins
 * so narrow peaks are preserved. Intermediate points between control points
 * are not tracked with independent hold timers; the renderer interpolates
 * between the control points while sampling the decayed curve, which spreads
 * the fall over the whole segment and avoids neighboring curve points
 * starting to decay at different frame-quantized moments.
 *
 * @param fftSize Source FFT window length in samples.
 * @param sampleRate Sample rate in hertz.
 * @param holdSeconds Hold time after reaching the peak in seconds; `null`
 * holds peaks until [reset].
 * @param decayDbPerSecond Decay rate after the hold time, default 40 dB/s.
 * @param floorDb Lower bound of the displayed level in dBFS.
 * @param ceilingDb Upper bound of incoming levels in dBFS.
 */
class SmoothPeakHoldTracker(
    val fftSize: Int,
    val sampleRate: Int,
    val holdSeconds: Float?,
    decayDbPerSecond: Float = PeakHoldTracker.DEFAULT_DECAY_DB_PER_SECOND,
    floorDb: Float = SPECTRUM_FLOOR_DB,
    ceilingDb: Float = SPECTRUM_CEILING_DB,
) {

    init {
        require(fftSize >= 2) { "FFT size must be at least 2: $fftSize" }
        require(sampleRate > 0) { "Sample rate must be positive: $sampleRate" }
    }

    /** Number of source FFT bins. */
    val sourceBinCount: Int = fftSize / 2 + 1

    /**
     * Effective FFT size of the peak-hold control grid: the source FFT size,
     * capped at [MAX_CONTROL_FFT_SIZE] to keep the number of independent hold
     * timers bounded.
     */
    val effectiveFftSize: Int = minOf(fftSize, MAX_CONTROL_FFT_SIZE)

    /** Number of control points in the peak-hold grid. */
    val binCount: Int = effectiveFftSize / 2 + 1

    private val tracker = PeakHoldTracker(
        binCount = binCount,
        holdSeconds = holdSeconds,
        decayDbPerSecond = decayDbPerSecond,
        floorDb = floorDb,
        ceilingDb = ceilingDb,
    )

    /** Reusable buffer for the max-pooled control grid on downsampled FFTs. */
    private val controlLevelsDb = FloatArray(binCount)

    /** Source bins represented by one control point; `1` when not downsampled. */
    private val poolWidth: Int = fftSize / effectiveFftSize

    /** Clears all held peaks. */
    fun reset() {
        tracker.reset()
    }

    /**
     * Updates the peak hold of every control point from one source frame.
     *
     * When the source FFT is larger than [MAX_CONTROL_FFT_SIZE], each control
     * point takes the maximum of the source bins it covers, so a narrow peak
     * between pooled bins still registers and the held envelope follows the
     * upper spectrum envelope. Non-finite levels are treated as the floor.
     *
     * @param levelsDb Source FFT levels in dBFS, at least [sourceBinCount]
     * entries.
     * @param timeSeconds Monotonic frame time in seconds.
     */
    fun update(levelsDb: FloatArray, timeSeconds: Double) {
        require(levelsDb.size >= sourceBinCount) {
            "Frame has ${levelsDb.size} bins, expected at least $sourceBinCount"
        }
        if (poolWidth == 1) {
            tracker.update(levelsDb, timeSeconds)
            return
        }
        for (index in 0 until binCount) {
            val start = (index * poolWidth).coerceAtMost(sourceBinCount - 1)
            val end = (start + poolWidth).coerceAtMost(sourceBinCount)
            var level = SPECTRUM_FLOOR_DB
            for (bin in start until end) {
                val value = levelsDb[bin].let { if (it.isFinite()) it else SPECTRUM_FLOOR_DB }
                if (value > level) level = value
            }
            controlLevelsDb[index] = level
        }
        tracker.update(controlLevelsDb, timeSeconds)
    }

    /** Held peak level of one control point at a frame-clock time. */
    fun levelAt(index: Int, timeSeconds: Double): Float = tracker.levelAt(index, timeSeconds)

    /** Captures the held peaks relative to [timeSeconds] for display decay. */
    fun snapshot(timeSeconds: Double): PeakHoldSnapshot = tracker.snapshot(timeSeconds)

    companion object {
        /**
         * Maximum effective FFT size of the peak-hold control grid. FFT
         * windows larger than this are max-pooled down to this grid; smaller
         * windows keep their own bins without upsampling.
         */
        const val MAX_CONTROL_FFT_SIZE: Int = 4096
    }
}
