package org.lisdev.tunekit.core.dsp

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Detailed outcome of one pitch analysis, including the diagnostics needed
 * by debug telemetry.
 *
 * @property frequencyHz Accepted pitch in hertz, or `null` when no dip was
 * found, the estimate fell outside the supported detection range, or the
 * pitch was accepted through the continuation search.
 * @property tau Lag of the selected dip, or `-1` when no dip passed the
 * threshold.
 * @property dipValue Normalized difference at [tau] (lower is more
 * periodic), or `null` when no dip was found.
 * @property interpolatedTau Sub-sample refined lag, or `null` when there is
 * no valid positive lag.
 * @property candidateFrequencyHz Frequency derived from [interpolatedTau]
 * before the supported-range filter, or `null` when there is no valid lag.
 * @property minNormalizedDifference Lowest normalized difference seen while
 * searching for the dip; when no dip was accepted it shows how far the
 * window was from the threshold, and when accepted it equals [dipValue].
 * @property minNormalizedTau Lag of [minNormalizedDifference].
 * @property continuationFrequencyHz Pitch found near a requested expected
 * pitch when the primary dip search did not produce a usable pitch, or
 * `null` when the continuation search did not run or found no confident
 * enough period.
 * @property continuationDipValue Normalized difference at the continuation
 * dip, or `null` when no continuation pitch was found.
 * @property continuationSupport Normalized odd harmonic support of the
 * expected continuation pitch (sum of its 1x, 3x and 5x magnitudes divided
 * by the frame RMS), or `null` when no continuation pitch was requested.
 * @property continuationFundamentalSupport Normalized magnitude of the
 * expected fundamental (1x) divided by the frame RMS, or `null` when no
 * continuation pitch was requested.
 */
data class YinEstimate(
    val frequencyHz: Float?,
    val tau: Int,
    val dipValue: Float?,
    val interpolatedTau: Float?,
    val candidateFrequencyHz: Float?,
    val minNormalizedDifference: Float,
    val minNormalizedTau: Int,
    val continuationFrequencyHz: Float? = null,
    val continuationDipValue: Float? = null,
    val continuationSupport: Float? = null,
    val continuationFundamentalSupport: Float? = null,
)

/**
 * Platform-independent implementation of the YIN fundamental frequency
 * estimator described by A. de Cheveigné and H. Kawahara in
 * "YIN, a fundamental frequency estimator for speech and music" (2002).
 *
 * The estimator runs the classic four steps of the paper: the difference
 * function, the cumulative mean normalized difference, the absolute
 * threshold picking of the first dip and a parabolic interpolation of the
 * minimum for sub-sample period resolution. The default threshold is kept
 * strict enough that a shallow harmonic dip of a rich guitar tone does not
 * win over the much deeper fundamental dip later in the lag grid.
 *
 * When the caller supplies an expected continuation pitch (the pitch
 * currently being tracked), the search examines a narrow lag band around
 * that pitch first. The band is accepted only when its normalized
 * difference is confident and the window still carries the expected
 * fundamental together with its odd harmonics: a pure tone an octave
 * higher is periodic at the expected lag too, while a tone three or five
 * times higher could masquerade as one of the expected odd harmonics if the
 * fundamental were not checked. Without a confident continuation the
 * classic full search runs and a new note can be acquired.
 *
 * The algorithm is pure Kotlin without dependencies on Compose or Android,
 * so it is unit-testable on the JVM and reusable by other targets.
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

    /** Precomputed Hann window used by the spectral continuation check. */
    private val hannWindow = FloatArray(windowSize) { index ->
        val denominator = maxOf(1, windowSize - 1)
        (0.5 - 0.5 * cos(2.0 * PI * index / denominator)).toFloat()
    }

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
    fun findPitch(samples: FloatArray, sampleRate: Int): Float? =
        findEstimate(samples, sampleRate)?.frequencyHz

    /**
     * Runs the full analysis and returns both the accepted pitch and the
     * intermediate diagnostics of the estimator.
     *
     * Accepting the same inputs as [findPitch], this method can also check a
     * continuation band around [continuationFrequencyHz] and reports the odd
     * harmonic support of that expected pitch in
     * [YinEstimate.continuationSupport].
     *
     * @param samples Monophonic PCM signal normalized to `-1f..1f`.
     * @param sampleRate Sample rate of the signal in hertz.
     * @param continuationFrequencyHz Expected pitch to look for near its
     * period before running the full search, or `null` to disable the
     * continuation search.
     * @param continuationToleranceCents Width of the continuation lag band
     * around [continuationFrequencyHz], in cents on both sides.
     * @param continuationThreshold Upper bound of the normalized difference
     * accepted for a continuation dip.
     * @return Detailed estimate or `null` when the input is empty, has an
     * invalid sample rate or is shorter than the minimum analysis size.
     */
    fun findEstimate(
        samples: FloatArray,
        sampleRate: Int,
        continuationFrequencyHz: Float? = null,
        continuationToleranceCents: Float = CONTINUATION_TOLERANCE_CENTS,
        continuationThreshold: Float = CONTINUATION_THRESHOLD,
    ): YinEstimate? {
        if (samples.isEmpty() || sampleRate <= 0) return null
        val size = minOf(samples.size, windowSize)
        if (size < MIN_ANALYSIS_SIZE) return null

        val tauMax = size / 2
        val band = continuationFrequencyHz?.let {
            continuationBand(it, sampleRate, tauMax, continuationToleranceCents)
        }
        val expectedSupport = continuationFrequencyHz?.let {
            pitchSupport(samples, size, sampleRate, it)
        }
        val expectedOddSupport = expectedSupport?.odd
        val expectedFundamentalSupport = expectedSupport?.fundamental
        val expectedPitchSupported = hasPitchSupport(expectedOddSupport, expectedFundamentalSupport)

        normalizedDifference[0] = 1f
        var runningSum = 0f
        var primaryDip = -1
        var primaryDone = false
        var minTau = MIN_SEARCH_LAG
        var minValue = Float.POSITIVE_INFINITY
        var bandBestTau = -1
        var bandBestValue = Float.POSITIVE_INFINITY
        val bandScanEnd = if (band != null) minOf(tauMax, band.lagMax + 1) else tauMax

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
            if (tau >= MIN_SEARCH_LAG && normalized < minValue) {
                minValue = normalized
                minTau = tau
            }
            if (band != null && tau >= band.lagMin && tau <= band.lagMax && normalized < bandBestValue) {
                bandBestValue = normalized
                bandBestTau = tau
            }
            if (!primaryDone) {
                if (primaryDip < 0) {
                    if (tau >= MIN_SEARCH_LAG && normalized < threshold) primaryDip = tau
                } else if (normalized < normalizedDifference[primaryDip]) {
                    primaryDip = tau
                } else {
                    primaryDone = true
                }
            }
            if (band != null) {
                if (tau >= bandScanEnd) {
                    val bandAccepted = bandBestTau >= 0 &&
                        bandBestValue < continuationThreshold &&
                        expectedPitchSupported
                    if (bandAccepted || primaryDone) break
                }
            } else if (primaryDone) {
                break
            }
        }

        val bandAccepted = band != null &&
            bandBestTau >= 0 &&
            bandBestValue < continuationThreshold &&
            expectedPitchSupported
        if (bandAccepted) {
            val interpolated = parabolicInterpolation(bandBestTau, tauMax)
            if (interpolated > 0f) {
                val frequency = sampleRate / interpolated
                if (frequency in MIN_FREQUENCY_HZ..MAX_FREQUENCY_HZ) {
                    return YinEstimate(
                        frequencyHz = null,
                        tau = bandBestTau,
                        dipValue = bandBestValue,
                        interpolatedTau = interpolated,
                        candidateFrequencyHz = frequency,
                        minNormalizedDifference = minValue,
                        minNormalizedTau = minTau,
                        continuationFrequencyHz = frequency,
                        continuationDipValue = bandBestValue,
                        continuationSupport = expectedOddSupport,
                        continuationFundamentalSupport = expectedFundamentalSupport,
                    )
                }
            }
        }

        if (primaryDip >= 0) {
            val dipValue = normalizedDifference[primaryDip]
            val interpolated = parabolicInterpolation(primaryDip, tauMax)
            if (interpolated <= 0f) {
                return YinEstimate(
                    frequencyHz = null,
                    tau = primaryDip,
                    dipValue = dipValue,
                    interpolatedTau = null,
                    candidateFrequencyHz = null,
                    minNormalizedDifference = dipValue,
                    minNormalizedTau = primaryDip,
                    continuationSupport = expectedOddSupport,
                    continuationFundamentalSupport = expectedFundamentalSupport,
                )
            }
            val frequency = sampleRate / interpolated
            return YinEstimate(
                frequencyHz = frequency.takeIf { it in MIN_FREQUENCY_HZ..MAX_FREQUENCY_HZ },
                tau = primaryDip,
                dipValue = dipValue,
                interpolatedTau = interpolated,
                candidateFrequencyHz = frequency,
                minNormalizedDifference = dipValue,
                minNormalizedTau = primaryDip,
                continuationSupport = expectedOddSupport,
                continuationFundamentalSupport = expectedFundamentalSupport,
            )
        }

        return YinEstimate(
            frequencyHz = null,
            tau = -1,
            dipValue = null,
            interpolatedTau = null,
            candidateFrequencyHz = null,
            minNormalizedDifference = minValue,
            minNormalizedTau = minTau,
            continuationSupport = expectedOddSupport,
            continuationFundamentalSupport = expectedFundamentalSupport,
        )
    }

    /**
     * Computes the lag interval covered by the continuation search around
     * [frequencyHz], clamped to the analyzed lag grid.
     */
    private fun continuationBand(
        frequencyHz: Float,
        sampleRate: Int,
        tauMax: Int,
        toleranceCents: Float,
    ): LagBand? {
        if (!frequencyHz.isFinite() || frequencyHz <= 0f) return null
        val expectedLag = sampleRate / frequencyHz
        if (!expectedLag.isFinite() || expectedLag <= 0f) return null
        val ratio = 2.0.pow(toleranceCents / 1200.0).toFloat()
        val lagMin = maxOf(MIN_SEARCH_LAG, floor(expectedLag / ratio).toInt())
        val lagMax = minOf(tauMax, ceil(expectedLag * ratio).toInt())
        if (lagMin > lagMax) return null
        return LagBand(lagMin, lagMax)
    }

    /**
     * Spectral support of [baseFrequencyHz]: the sum of Hann-windowed
     * Goertzel magnitudes at its first odd harmonics (1x, 3x, 5x) and the
     * magnitude of its fundamental (1x) alone, both divided by the frame
     * RMS. The odd sum confirms harmonic content of the expected note, while
     * the fundamental magnitude separates it from a note three or five
     * times higher whose fundamental lands on one of the expected odd
     * harmonics.
     */
    private fun pitchSupport(
        samples: FloatArray,
        size: Int,
        sampleRate: Int,
        baseFrequencyHz: Float,
    ): PitchSupport? {
        var energy = 0.0
        for (index in 0 until size) {
            val sample = samples[index].toDouble()
            energy += sample * sample
        }
        val rms = sqrt(energy / size)
        if (rms <= 0.0) return null
        var oddSum = 0.0
        var fundamental = 0.0
        for (harmonic in ODD_HARMONICS) {
            val frequency = baseFrequencyHz * harmonic
            if (frequency < sampleRate / 2f) {
                val magnitude = spectralMagnitude(samples, size, sampleRate, frequency)
                oddSum += magnitude
                if (harmonic == 1f) fundamental = magnitude
            }
        }
        return PitchSupport(odd = (oddSum / rms).toFloat(), fundamental = (fundamental / rms).toFloat())
    }

    /** Hann-windowed Goertzel magnitude of one frequency in the frame. */
    private fun spectralMagnitude(
        samples: FloatArray,
        size: Int,
        sampleRate: Int,
        frequencyHz: Float,
    ): Double {
        val coefficient = 2.0 * cos(2.0 * PI * frequencyHz / sampleRate)
        var previous = 0.0
        var previousPrevious = 0.0
        var weightSum = 0.0
        val useHann = size == hannWindow.size
        for (index in 0 until size) {
            val weight = if (useHann) hannWindow[index].toDouble() else 1.0
            weightSum += weight
            val current = samples[index] * weight + coefficient * previous - previousPrevious
            previousPrevious = previous
            previous = current
        }
        if (weightSum <= 0.0) return 0.0
        val power = previous * previous + previousPrevious * previousPrevious -
            coefficient * previous * previousPrevious
        return if (power <= 0.0) 0.0 else 2.0 * sqrt(power) / weightSum
    }

    /**
     * Refines the discrete period estimate with a parabolic fit through the
     * three samples around the dip, giving sub-sample lag resolution.
     *
     * @param tau Lag of the dip found by the scan.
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

    /**
     * Lag interval of the continuation search.
     *
     * @property lagMin First lag of the band.
     * @property lagMax Last lag of the band.
     */
    private data class LagBand(val lagMin: Int, val lagMax: Int)

    /**
     * Normalized spectral metrics of an expected pitch.
     *
     * @property odd Sum of the 1x, 3x and 5x magnitudes divided by RMS.
     * @property fundamental Magnitude of the 1x fundamental divided by RMS.
     */
    private data class PitchSupport(val odd: Float, val fundamental: Float)

    companion object {
        /**
         * Default analysis window in samples. At the 44.1 kHz capture rate
         * it spans more than two full periods of a 21 Hz signal (100 ms of
         * audio), so the detection floor is covered with margin for the
         * lag search.
         */
        const val DEFAULT_WINDOW_SIZE = 4410

        /**
         * Default absolute threshold of the normalized difference. Kept
         * strict so that a shallow harmonic dip of a rich guitar tone
         * (around `0.13–0.15`) does not pre-empt the deeper fundamental dip.
         */
        const val DEFAULT_THRESHOLD = 0.10f

        /** Lag-band half-width of the continuation search in cents. */
        const val CONTINUATION_TOLERANCE_CENTS = 100f

        /** Upper bound of the normalized difference for continuation dips. */
        const val CONTINUATION_THRESHOLD = 0.30f

        /**
         * Minimum odd harmonic support of the expected pitch for accepting
         * a continuation dip; filters out octave-higher notes that share the
         * same period multiple and low-level noise blips.
         */
        const val CONTINUATION_ODD_HARMONIC_RATIO = 0.40f

        /**
         * Minimum normalized magnitude of the expected fundamental (1x) for
         * accepting a continuation dip or treating the tracked note as
         * present. Sits below the weakest observed guitar fundamental while
         * rejecting tones at 2x, 3x or 5x whose energy lies on a higher
         * harmonic of the expected pitch.
         */
        const val CONTINUATION_FUNDAMENTAL_RATIO = 0.02f

        /**
         * Whether the normalized odd support and fundamental magnitude
         * confirm that the expected pitch is actually present in the frame.
         *
         * @param oddSupport Sum of the expected odd harmonic magnitudes
         * divided by RMS, or `null` when no continuation was requested.
         * @param fundamentalSupport Magnitude of the expected fundamental
         * divided by RMS, or `null` when no continuation was requested.
         * @return `true` when both metrics reach their continuation thresholds.
         */
        fun hasPitchSupport(oddSupport: Float?, fundamentalSupport: Float?): Boolean =
            (oddSupport ?: 0f) >= CONTINUATION_ODD_HARMONIC_RATIO &&
                (fundamentalSupport ?: 0f) >= CONTINUATION_FUNDAMENTAL_RATIO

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

        /** Odd harmonics used by the spectral continuation check. */
        private val ODD_HARMONICS = floatArrayOf(1f, 3f, 5f)
    }
}
