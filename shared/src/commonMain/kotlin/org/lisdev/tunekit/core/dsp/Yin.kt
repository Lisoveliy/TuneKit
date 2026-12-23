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
 * The hot path reuses a normalized-difference scratch buffer instead of
 * allocating it on every frame. The instance is therefore not thread-safe:
 * concurrent [findPitch] calls would overwrite each other's scratch data.
 * A single instance can still be reused sequentially, which is how the
 * tuner measurement pipeline uses it.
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
     * Reused cumulative mean normalized difference buffer, sized for the
     * largest lag of a full analysis window. Not thread-safe; see the class
     * documentation.
     */
    private val normalizedDifference = FloatArray(windowSize / 2 + 1)

    /**
     * Estimates the fundamental frequency of the given samples.
     *
     * At most the first [windowSize] samples are analyzed; shorter inputs
     * are analyzed as they are. Returns `null` when no period dip is found
     * or when the resulting frequency is outside the supported detection
     * range of [MIN_FREQUENCY_HZ]..[MAX_FREQUENCY_HZ] hertz.
     *
     * @param samples Monophonic PCM signal normalized to `-1f..1f`.
     * @param sampleRate Sample rate of the signal in hertz.
     * @return Estimated fundamental frequency in hertz or `null` when the
     * signal has no detectable pitch inside the supported range.
     */
    fun findPitch(samples: FloatArray, sampleRate: Int): Float? {
        if (samples.isEmpty() || sampleRate <= 0) return null
        val size = minOf(samples.size, windowSize)
        if (size < MIN_ANALYSIS_SIZE) return null

        val tauMax = size / 2
        val tau = findDip(samples, size)
        if (tau < 0) return null

        val interpolatedTau = parabolicInterpolation(tau, tauMax)
        if (interpolatedTau <= 0f) return null

        val frequency = sampleRate / interpolatedTau
        return frequency.takeIf { it in MIN_FREQUENCY_HZ..MAX_FREQUENCY_HZ }
    }

    /**
     * Computes the difference function, normalizes it by its cumulative mean
     * and finds the first dip below [threshold] in a single pass.
     *
     * The normalized difference is scale-invariant:
     * `cmnd(tau) = d(tau) * tau / sum(d(1..tau))` with `cmnd(0) = 1`. The
     * first element is always `1` on a zero sum to keep constant signals (no
     * periodicity) out of the dip search. The scan starts at
     * [MIN_SEARCH_LAG], then follows the first accepted dip down to its local
     * minimum; the computation stops as soon as the dip starts rising instead
     * of evaluating the remaining lags.
     *
     * @return Lag of the local minimum or `-1` when no dip is found.
     */
    private fun findDip(samples: FloatArray, size: Int): Int {
        val tauMax = size / 2
        normalizedDifference[0] = 1f
        var runningSum = 0f
        var dip = -1
        for (tau in 1..tauMax) {
            var sum = 0f
            val limit = size - tau
            for (index in 0 until limit) {
                val delta = samples[index] - samples[index + tau]
                sum += delta * delta
            }
            runningSum += sum
            val normalized = if (runningSum == 0f) 1f else sum * tau / runningSum
            normalizedDifference[tau] = normalized
            if (dip < 0) {
                if (tau >= MIN_SEARCH_LAG && normalized < threshold) dip = tau
            } else if (normalized < normalizedDifference[dip]) {
                dip = tau
            } else {
                return dip
            }
        }
        return dip
    }

    /**
     * Refines the discrete period estimate with a parabolic fit through the
     * three samples around the dip, giving sub-sample lag resolution.
     *
     * @param tau Lag of the dip found by [findDip].
     * @param tauMax Largest computed lag of the current input.
     * @return Interpolated lag when the three points form a parabola with
     * a unique vertex; the discrete [tau] otherwise.
     */
    private fun parabolicInterpolation(tau: Int, tauMax: Int): Float {
        if (tau <= 0 || tau >= tauMax) return tau.toFloat()
        val left = normalizedDifference[tau - 1]
        val center = normalizedDifference[tau]
        val right = normalizedDifference[tau + 1]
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
