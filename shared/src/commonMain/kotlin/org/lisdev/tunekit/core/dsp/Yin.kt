package org.lisdev.tunekit.core.dsp

/**
 * Platform-independent implementation of the YIN fundamental frequency
 * estimator described by A. de Cheveigné and H. Kawahara in
 * "YIN, a fundamental frequency estimator for speech and music" (2002).
 *
 * The estimator runs the classic four steps of the paper: the difference
 * function, the cumulative mean normalized difference, the absolute
 * threshold picking of the first dip and a parabolic interpolation of the
 * minimum for sub-sample period resolution. The algorithm is pure Kotlin
 * without dependencies on Compose or Android, so it is unit-testable on
 * the JVM and reusable by other targets.
 *
 * @param windowSize Number of samples taken from the input for a single
 * analysis; the constant default covers the 21 Hz detection floor at a
 * 44.1 kHz sample rate.
 * @param threshold Absolute threshold of the normalized difference below
 * which a dip is accepted as the period estimate.
 */
class Yin(
    private val windowSize: Int = DEFAULT_WINDOW_SIZE,
    private val threshold: Float = DEFAULT_THRESHOLD,
) {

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
        val difference = differenceFunction(window, tauMax)
        val normalized = cumulativeMeanNormalizedDifference(difference)
        val tau = absoluteThreshold(normalized)
        if (tau < 0) return null

        val interpolatedTau = parabolicInterpolation(normalized, tau)
        if (interpolatedTau <= 0f) return null

        val frequency = sampleRate / interpolatedTau
        return frequency.takeIf { it in MIN_FREQUENCY_HZ..MAX_FREQUENCY_HZ }
    }

    /**
     * Computes the difference function `d(tau)` of the paper: the sum of
     * squared frame deltas for lags up to [tauMax].
     */
    private fun differenceFunction(samples: FloatArray, tauMax: Int): FloatArray {
        val difference = FloatArray(tauMax + 1)
        for (tau in 0..tauMax) {
            var sum = 0f
            for (index in 0 until samples.size - tau) {
                val delta = samples[index] - samples[index + tau]
                sum += delta * delta
            }
            difference[tau] = sum
        }
        return difference
    }

    /**
     * Normalizes the difference function by its cumulative mean so that the
     * values become scale-invariant: `cmnd(tau) = d(tau) * tau / sum(d(1..tau))`
     * with `cmnd(0) = 1`. The first element is always `1` on a zero sum to
     * keep constant signals (no periodicity) out of the dip search.
     */
    private fun cumulativeMeanNormalizedDifference(difference: FloatArray): FloatArray {
        val normalized = FloatArray(difference.size)
        if (normalized.isEmpty()) return normalized
        normalized[0] = 1f
        var runningSum = 0f
        for (tau in 1 until difference.size) {
            runningSum += difference[tau]
            normalized[tau] = if (runningSum == 0f) {
                1f
            } else {
                difference[tau] * tau / runningSum
            }
        }
        return normalized
    }

    /**
     * Finds the smallest lag at which the normalized difference drops below
     * [threshold], then follows the dip down to its local minimum, which is
     * returned as the period candidate. Returns `-1` when no dip is found.
     */
    private fun absoluteThreshold(normalized: FloatArray): Int {
        for (tau in MIN_SEARCH_LAG until normalized.size) {
            if (normalized[tau] >= threshold) continue
            var dip = tau
            while (dip + 1 < normalized.size && normalized[dip + 1] < normalized[dip]) {
                dip++
            }
            return dip
        }
        return -1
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
         * it spans more than two full periods of a 21 Hz signal (100 ms of
         * audio), so the detection floor is covered with margin for the
         * lag search.
         */
        const val DEFAULT_WINDOW_SIZE = 4410

        /** Default absolute threshold of the normalized difference. */
        const val DEFAULT_THRESHOLD = 0.15f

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
    }
}
