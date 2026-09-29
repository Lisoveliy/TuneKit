package org.lisdev.tunekit.core.dsp

import kotlin.math.ceil
import kotlin.math.max

/**
 * Platform-independent implementation of the YIN fundamental frequency
 * estimator described by A. de Cheveigné and H. Kawahara in
 * "YIN, a fundamental frequency estimator for speech and music" (2002).
 *
 * The estimator runs the classic four steps of the paper: the difference
 * function, the cumulative mean normalized difference, the absolute
 * threshold picking of the first dip and a parabolic interpolation of the
 * minimum for sub-sample period resolution. When no dip passes the absolute
 * threshold (typical for faint bass signals whose normalized dips stay
 * shallow), the estimator falls back to the best local minimum on the lag
 * grid, gated by [fallbackThreshold] — the strategy suggested by the paper
 * for exactly this case. The algorithm is pure Kotlin without dependencies
 * on Compose or Android, so it is unit-testable on the JVM and reusable by
 * other targets.
 *
 * @param windowSize Number of samples taken from the input for a single
 * analysis; the constant default covers the 21 Hz detection floor at a
 * 44.1 kHz sample rate.
 * @param threshold Absolute threshold of the normalized difference below
 * which a dip is accepted as the period estimate.
 * @param fallbackThreshold Upper bound of the normalized difference at the
 * best local minimum; a value above this bound rejects the fallback, since
 * such a shallow dip more likely belongs to noise than to a tone.
 */
class Yin(
    private val windowSize: Int = DEFAULT_WINDOW_SIZE,
    private val threshold: Float = DEFAULT_THRESHOLD,
    private val fallbackThreshold: Float = DEFAULT_FALLBACK_THRESHOLD,
) {

    /** FFT machinery computing the difference function in `O(N log N)`. */
    private val fft = Fft(2 * windowSize)

    /**
     * Estimates the fundamental frequency of the given samples.
     *
     * Only the first [windowSize] samples are analyzed; shorter inputs are
     * analyzed as they are. Returns `null` when no period dip is found or
     * when the resulting frequency is outside the supported detection range
     * of [MIN_FREQUENCY_HZ]..[MAX_FREQUENCY_HZ] hertz.
     *
     * @param samples Monophonic PCM signal normalized to `-1f..1f`.
     * @param sampleRate Sample rate of the signal in hertz.
     * @return Estimated fundamental frequency in hertz or `null` when the
     * signal has no detectable pitch inside the supported range.
     */
    fun findPitch(samples: FloatArray, sampleRate: Int): Float? {
        if (samples.isEmpty() || sampleRate <= 0) return null
        val window = if (samples.size > windowSize) samples.copyOf(windowSize) else samples
        if (window.size < MIN_ANALYSIS_SIZE) return null

        val tauMax = window.size / 2
        val tauMin = max(MIN_SEARCH_LAG, ceil(sampleRate / MAX_FREQUENCY_HZ).toInt())
        if (tauMin >= tauMax) return null

        val difference = differenceFunction(window, tauMax)
        val normalized = cumulativeMeanNormalizedDifference(difference)
        val dip = absoluteThreshold(normalized, tauMin, tauMax)
        val tau = if (dip >= 0) {
            dip
        } else {
            globalMinimumFallback(normalized, tauMin, tauMax)
        }
        if (tau < 0) return null

        val interpolatedTau = parabolicInterpolation(normalized, tau)
        if (interpolatedTau <= 0f) return null
        if (hasSubharmonicDip(normalized, interpolatedTau)) return null

        val frequency = sampleRate / interpolatedTau
        return frequency.takeIf { it in MIN_FREQUENCY_HZ..MAX_FREQUENCY_HZ }
    }

    /**
     * Computes the difference function `d(tau)` of the paper: the sum of
     * squared frame deltas for lags up to [tauMax], written as the two
     * sliding window energies minus twice the FFT-based autocorrelation —
     * `d(tau) = E(0..W-tau) + E(tau..W) - 2 * r(tau)` — which evaluates in
     * `O(W log W)` instead of the naive `O(W^2)` summation.
     */
    private fun differenceFunction(samples: FloatArray, tauMax: Int): FloatArray {
        val size = samples.size
        var energy = 0.0
        val prefixEnergy = DoubleArray(size + 1)
        for (index in 0 until size) {
            val sample = samples[index].toDouble()
            energy += sample * sample
            prefixEnergy[index + 1] = energy
        }
        val correlation = DoubleArray(tauMax + 1)
        fft.correlation(samples, size, tauMax, correlation)
        val difference = FloatArray(tauMax + 1)
        // The FFT leaves a rounding residue on mathematically zero lags
        // (constant frames); anything below this relative floor is exact
        // zero, so the cumulative mean stays cleanly null for them.
        val roundingFloor = energy * ENERGY_FLOOR_FRACTION
        for (tau in 1..tauMax) {
            val windowEnergy = prefixEnergy[size - tau] + (energy - prefixEnergy[tau])
            val delta = windowEnergy - 2.0 * correlation[tau]
            difference[tau] = if (delta > roundingFloor) delta.toFloat() else 0f
        }
        return difference
    }

    /**
     * Normalizes the difference function by its cumulative mean so that the
     * values become scale-invariant: `cmnd(tau) = d(tau) * tau / sum(d(1..tau))`
     * with `cmnd(0) = 1`. Constant signals (no periodicity) carry only the
     * FFT rounding residue, so the first element — and any frame whose
     * running sum sits below that residue — stays at `1`, keeping non-zero
     * constant signals out of the dip search.
     */
    private fun cumulativeMeanNormalizedDifference(difference: FloatArray): FloatArray {
        val normalized = FloatArray(difference.size)
        if (normalized.isEmpty()) return normalized
        normalized[0] = 1f
        var runningSum = 0f
        for (tau in 1 until difference.size) {
            runningSum += difference[tau]
            normalized[tau] = if (runningSum < ROUNDING_FLOOR) {
                1f
            } else {
                difference[tau] * tau / runningSum
            }
        }
        return normalized
    }

    /**
     * Finds the smallest lag in the `tauMin..tauMax` range at which the
     * normalized difference drops below [threshold], then follows the dip
     * down to its local minimum, which is returned as the period candidate.
     * The dip descent is bounded by [tauMax], so the method never returns a
     * lag outside the studied range. Returns `-1` when no dip is found.
     */
    private fun absoluteThreshold(normalized: FloatArray, tauMin: Int, tauMax: Int): Int {
        for (tau in tauMin until tauMax) {
            if (normalized[tau] >= threshold) continue
            var dip = tau
            while (dip + 1 < tauMax && normalized[dip + 1] < normalized[dip]) {
                dip++
            }
            return dip
        }
        return -1
    }

    /**
     * Fallback of the paper for frames whose dips never reach the absolute
     * threshold: takes the best strictly local minimum of the normalized
     * difference on the `tauMin..tauMax` grid. A weak or harmonically rich
     * bass tone often produces exactly such a shallow global minimum, so
     * the fallback rescues it instead of rejecting the frame. The accepted
     * minimum must stay below [fallbackThreshold], otherwise the frame is
     * treated as noise and the method returns `-1`.
     */
    private fun globalMinimumFallback(normalized: FloatArray, tauMin: Int, tauMax: Int): Int {
        var bestTau = -1
        var bestValue = Float.MAX_VALUE
        for (tau in tauMin..tauMax) {
            if (normalized[tau] >= bestValue) continue
            if (tau > tauMin && tau < tauMax) {
                val isStrictLocalMinimum = normalized[tau] < normalized[tau - 1] &&
                    normalized[tau] < normalized[tau + 1]
                if (!isStrictLocalMinimum) continue
            }
            bestTau = tau
            bestValue = normalized[tau]
        }
        return if (bestTau >= 0 && bestValue < fallbackThreshold) bestTau else -1
    }

    /**
     * Rejects a period candidate whose sub-multiple lag dips below the
     * absolute threshold: a signal that repeats every `tau/m` samples has
     * its true period at that shorter lag and its fundamental frequency
     * above the detection ceiling, so returning `m` times lower estimate
     * would display it at the wrong octave. Musical tones never have a
     * genuine dip at half the period (the anti-phase halves cancel out to
     * a large difference), while aliased high tones do.
     *
     * @return Whether a threshold-passing dip exists at an integer
     * fraction of [tau] down to [MIN_SEARCH_LAG].
     */
    private fun hasSubharmonicDip(normalized: FloatArray, tau: Float): Boolean {
        var divisor = 2
        while (tau / divisor >= MIN_SEARCH_LAG) {
            val lag = (tau / divisor).toInt()
            if (normalized[lag] < threshold) return true
            divisor++
        }
        return false
    }

    /**
     * Refines the discrete period estimate with a parabolic fit through the
     * three samples around the dip, giving sub-sample lag resolution.
     *
     * @return Interpolated lag when the three points form a parabola with
     * a unique vertex; the discrete [tau] otherwise.
     */
    private fun parabolicInterpolation(normalized: FloatArray, tau: Int): Float {
        if (tau <= 0 || tau >= normalized.size - 1) return tau.toFloat()
        val left = normalized[tau - 1]
        val center = normalized[tau]
        val right = normalized[tau + 1]
        val denominator = 2f * (2f * center - right - left)
        if (denominator == 0f) return tau.toFloat()
        return tau + (right - left) / denominator
    }

    companion object {
        /**
         * Default analysis window in samples. At the 44.1 kHz capture rate
         * it spans 250 ms of audio — more than ten full periods of a 41 Hz
         * bass E1 — so the picking transient of a low string averages out
         * over the window instead of swinging the estimate sharp, and the
         * long integration also tightens the sub-sample resolution on the
         * bottom strings. The FFT-based difference function keeps this
         * window far cheaper than the old naive one was at a quarter of
         * the size, and the lag search still covers the 21 Hz detection
         * floor with margin.
         */
        const val DEFAULT_WINDOW_SIZE = 11025

        /** Default absolute threshold of the normalized difference. */
        const val DEFAULT_THRESHOLD = 0.15f

        /**
         * Default ceiling of the fallback search: the best local minimum is
         * accepted only below this level, keeping noise frames rejected.
         */
        const val DEFAULT_FALLBACK_THRESHOLD = 0.5f

        /** Lower bound of the detection range in hertz. */
        const val MIN_FREQUENCY_HZ = 21f

        /**
         * Upper bound of the detection range in hertz. It sits slightly
         * above the nominal 4 kHz product ceiling: at the top of the lag
         * grid the sub-sample tolerance of the estimate (about `0.4%` of
         * the frequency) would otherwise clip a genuine 4 kHz tone.
         */
        const val MAX_FREQUENCY_HZ = 4_100f

        /** Smallest lag searched for a periodic dip. */
        private const val MIN_SEARCH_LAG = 2

        /** Smallest input accepted for the analysis. */
        private const val MIN_ANALYSIS_SIZE = 4

        /**
         * Running-sum floor that separates a truly inactive signal (exactly
         * zero in the naive math, FFT rounding residue in practice) from a
         * periodic one; below it the frame is treated as constant.
         */
        private const val ROUNDING_FLOOR = 1e-10f

        /**
         * Fraction of the frame energy below which a lag is considered
         * exactly zero: FFT rounding leaves residues many orders below any
         * genuine periodic mismatch, so the clamp only kills the noise of
         * constant frames.
         */
        private const val ENERGY_FLOOR_FRACTION = 1e-9
    }
}
