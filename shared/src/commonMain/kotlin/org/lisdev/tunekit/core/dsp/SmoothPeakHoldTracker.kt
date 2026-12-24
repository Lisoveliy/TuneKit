package org.lisdev.tunekit.core.dsp

import kotlin.math.floor

/**
 * Peak-hold tracker over a smoothed, high-resolution spectrum curve.
 *
 * The source FFT levels are linearly interpolated up to an effective FFT
 * size of at least [SMOOTH_FFT_SIZE] (8192 points by default), i.e. about
 * 5.4 Hz per sample at 44.1 kHz, and peak hold is maintained for every
 * interpolated sample independently. This lets each displayed point between
 * two FFT bins have its own peak value and hold deadline starting from the
 * moment that point reaches its peak, instead of blending already-decayed
 * neighboring bins with different timers.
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

    /** Effective FFT size of the smoothed peak-hold grid. */
    val effectiveFftSize: Int = maxOf(fftSize, SMOOTH_FFT_SIZE)

    /** Number of sample points in the smoothed peak-hold curve. */
    val binCount: Int = effectiveFftSize / 2 + 1

    private val tracker = PeakHoldTracker(
        binCount = binCount,
        holdSeconds = holdSeconds,
        decayDbPerSecond = decayDbPerSecond,
        floorDb = floorDb,
        ceilingDb = ceilingDb,
    )

    /** Reusable source-position scale from target sample to source bin. */
    private val sourceBinScale = fftSize.toDouble() / effectiveFftSize

    /** Reusable upsampled frame buffer. */
    private val smoothLevelsDb = FloatArray(binCount)

    /** Clears all held peaks. */
    fun reset() {
        tracker.reset()
    }

    /**
     * Interpolates the source frame onto the high-resolution curve and
     * updates the peak hold of every interpolated point.
     *
     * @param levelsDb Source FFT levels in dBFS, at least [sourceBinCount]
     * entries.
     * @param timeSeconds Monotonic frame time in seconds.
     */
    fun update(levelsDb: FloatArray, timeSeconds: Double) {
        require(levelsDb.size >= sourceBinCount) {
            "Frame has ${levelsDb.size} bins, expected at least $sourceBinCount"
        }
        for (index in 0 until binCount) {
            val position = index * sourceBinScale
            val low = floor(position).toInt().coerceIn(0, sourceBinCount - 1)
            val high = (low + 1).coerceAtMost(sourceBinCount - 1)
            val fraction = (position - low).toFloat().coerceIn(0f, 1f)
            val a = levelsDb[low].let {
                if (it.isFinite()) it else SPECTRUM_FLOOR_DB
            }
            val b = if (low == high) {
                a
            } else {
                levelsDb[high].let { if (it.isFinite()) it else SPECTRUM_FLOOR_DB }
            }
            smoothLevelsDb[index] = a + (b - a) * fraction
        }
        tracker.update(smoothLevelsDb, timeSeconds)
    }

    /** Held peak level of one smoothed sample at a frame-clock time. */
    fun levelAt(index: Int, timeSeconds: Double): Float = tracker.levelAt(index, timeSeconds)

    /** Captures the held peaks relative to [timeSeconds] for display decay. */
    fun snapshot(timeSeconds: Double): PeakHoldSnapshot = tracker.snapshot(timeSeconds)

    companion object {
        /** Minimum effective FFT size of the smoothed peak-hold grid. */
        const val SMOOTH_FFT_SIZE: Int = 8192
    }
}
