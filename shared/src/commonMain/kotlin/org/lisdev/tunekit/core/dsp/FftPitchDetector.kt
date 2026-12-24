package org.lisdev.tunekit.core.dsp

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow

/**
 * [PitchDetector] that estimates the fundamental period through the linear
 * autocorrelation computed with the radix-2 FFT, then picks the first dip of
 * the cumulative mean normalized difference (CMNDF) with parabolic
 * interpolation.
 *
 * The window is zero-padded to a power-of-two FFT of at least twice its
 * length, so the inverse transform of the power spectrum yields the linear
 * autocorrelation exactly. The period picking, continuation band around the
 * tracked pitch and spectral fundamental gate mirror [Yin], but the
 * O(n²) difference sum is replaced by two FFTs, which makes the backend a
 * genuinely independent algorithm behind the same [PitchDetector] contract.
 *
 * Working buffers are reused across frames; one instance is not
 * thread-safe and belongs to a single measurement pipeline.
 *
 * @param windowSize Analysis window length in samples; defaults to 8192
 * (about 186 ms at 44.1 kHz).
 * @param threshold Absolute threshold of the normalized difference for a
 * full-search dip.
 * @param continuationThreshold Upper bound of the normalized difference
 * accepted for a continuation dip near the tracked pitch.
 * @param continuationToleranceCents Half-width of the continuation lag band
 * in cents.
 */
class FftPitchDetector(
    override val windowSize: Int = DEFAULT_WINDOW_SIZE,
    private val threshold: Float = DEFAULT_THRESHOLD,
    private val continuationThreshold: Float = CONTINUATION_THRESHOLD,
    private val continuationToleranceCents: Float = CONTINUATION_TOLERANCE_CENTS,
) : PitchDetector {

    init {
        require(windowSize >= MIN_WINDOW_SIZE) {
            "FFT pitch window must be at least $MIN_WINDOW_SIZE samples: $windowSize"
        }
    }

    /** FFT length: smallest power of two covering the zero-padded window. */
    private val fftSize: Int = nextPowerOfTwo(windowSize * 2)

    /** Reusable radix-2 FFT transform. */
    private val fft = Radix2Fft(fftSize)

    /** Real part scratch buffer of the forward and inverse transforms. */
    private val real = DoubleArray(fftSize)

    /** Imaginary part scratch buffer of the forward and inverse transforms. */
    private val imag = DoubleArray(fftSize)

    /** Cumulative energy prefix sums of the samples for the difference function. */
    private val prefixEnergy = DoubleArray(windowSize + 1)

    /** Cumulative mean normalized difference for every lag. */
    private val normalizedDifference = FloatArray(windowSize / 2 + 1)

    /** Spectral support meter of the expected continuation pitch. */
    private val spectralSupport = PitchSpectralSupport(windowSize)

    override fun analyze(
        samples: FloatArray,
        sampleRate: Int,
        expectedFrequencyHz: Float?,
    ): PitchAnalysis {
        if (samples.isEmpty() || sampleRate <= 0) return PitchAnalysis()
        val size = minOf(samples.size, windowSize)
        if (size < MIN_ANALYSIS_SIZE) return PitchAnalysis()
        val tauMax = size / 2
        computeNormalizedDifference(samples, size, tauMax)

        val expectedSupport = expectedFrequencyHz?.let {
            spectralSupport.evaluate(samples, size, sampleRate, it)
        }
        val expectedPresent = Yin.hasFundamentalSupport(expectedSupport?.fundamental)

        val band = expectedFrequencyHz?.let {
            continuationBand(it, sampleRate, tauMax)
        }
        if (band != null) {
            var bestTau = -1
            var bestValue = Float.POSITIVE_INFINITY
            for (tau in band.lagMin..band.lagMax) {
                val value = normalizedDifference[tau]
                if (value < bestValue) {
                    bestValue = value
                    bestTau = tau
                }
            }
            if (bestTau >= 0 && bestValue < continuationThreshold && expectedPresent) {
                val interpolated = parabolicInterpolation(bestTau, tauMax)
                if (interpolated > 0f) {
                    val frequency = sampleRate / interpolated
                    if (frequency in MIN_FREQUENCY_HZ..MAX_FREQUENCY_HZ) {
                        return PitchAnalysis(
                            continuation = PitchCandidate(frequency, qualityOf(bestValue)),
                            expectedPitchPresent = true,
                        )
                    }
                }
            }
        }

        var primaryDip = -1
        for (tau in MIN_SEARCH_LAG..tauMax) {
            val value = normalizedDifference[tau]
            if (primaryDip < 0) {
                if (value < threshold) primaryDip = tau
            } else if (value < normalizedDifference[primaryDip]) {
                primaryDip = tau
            } else {
                break
            }
        }
        val primary = if (primaryDip >= 0) {
            val interpolated = parabolicInterpolation(primaryDip, tauMax)
            if (interpolated > 0f) {
                val frequency = sampleRate / interpolated
                if (frequency in MIN_FREQUENCY_HZ..MAX_FREQUENCY_HZ) {
                    PitchCandidate(frequency, qualityOf(normalizedDifference[primaryDip]))
                } else {
                    null
                }
            } else {
                null
            }
        } else {
            null
        }
        return PitchAnalysis(primary = primary, expectedPitchPresent = expectedPresent)
    }

    /**
     * Computes the CMNDF of the first [size] samples up to [tauMax] using
     * FFT autocorrelation and the cumulative energy prefix sums.
     */
    private fun computeNormalizedDifference(samples: FloatArray, size: Int, tauMax: Int) {
        real.fill(0.0)
        imag.fill(0.0)
        for (index in 0 until size) {
            real[index] = samples[index].toDouble()
        }
        fft.transform(real, imag)
        for (index in 0 until fftSize) {
            val power = real[index] * real[index] + imag[index] * imag[index]
            real[index] = power
            imag[index] = 0.0
        }
        fft.transform(real, imag)

        prefixEnergy[0] = 0.0
        for (index in 0 until size) {
            val sample = samples[index].toDouble()
            prefixEnergy[index + 1] = prefixEnergy[index] + sample * sample
        }
        val totalEnergy = prefixEnergy[size]
        val energyFloor = totalEnergy * ENERGY_ROUNDING_EPSILON
        normalizedDifference[0] = 1f
        var runningSum = 0.0
        for (tau in 1..tauMax) {
            val leftEnergy = prefixEnergy[size - tau]
            val rightEnergy = totalEnergy - prefixEnergy[tau]
            val autocorrelation = real[tau] / fftSize
            var difference = leftEnergy + rightEnergy - 2.0 * autocorrelation
            if (difference < energyFloor) difference = 0.0
            runningSum += difference
            normalizedDifference[tau] = if (runningSum == 0.0) {
                1f
            } else {
                (difference * tau / runningSum).toFloat()
            }
        }
    }

    /**
     * Lag interval covered by the continuation search around [frequencyHz],
     * clamped to the analyzed lag grid.
     */
    private fun continuationBand(
        frequencyHz: Float,
        sampleRate: Int,
        tauMax: Int,
    ): LagBand? {
        if (!frequencyHz.isFinite() || frequencyHz <= 0f) return null
        val expectedLag = sampleRate / frequencyHz
        if (!expectedLag.isFinite() || expectedLag <= 0f) return null
        val ratio = 2.0.pow(continuationToleranceCents / 1200.0).toFloat()
        val lagMin = maxOf(MIN_SEARCH_LAG, floor(expectedLag / ratio).toInt())
        val lagMax = minOf(tauMax, ceil(expectedLag * ratio).toInt())
        if (lagMin > lagMax) return null
        return LagBand(lagMin, lagMax)
    }

    /**
     * Refines the discrete period estimate with a parabolic fit through the
     * three samples around the dip, giving sub-sample lag resolution.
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

    /** Converts a normalized difference into a `0..1` confidence. */
    private fun qualityOf(normalizedDifference: Float): Float =
        (1f - normalizedDifference).coerceIn(0f, 1f)

    /** Lag interval of the continuation search. */
    private data class LagBand(val lagMin: Int, val lagMax: Int)

    companion object {
        /** Default analysis window in samples: 8192 (~186 ms at 44.1 kHz). */
        const val DEFAULT_WINDOW_SIZE = 8_192

        /** Default absolute threshold of the normalized difference. */
        const val DEFAULT_THRESHOLD = 0.10f

        /** Lag-band half-width of the continuation search in cents. */
        const val CONTINUATION_TOLERANCE_CENTS = 100f

        /** Upper bound of the normalized difference for continuation dips. */
        const val CONTINUATION_THRESHOLD = 0.30f

        /** Lower bound of the detection range in hertz. */
        const val MIN_FREQUENCY_HZ = 21f

        /** Upper bound of the detection range in hertz. */
        const val MAX_FREQUENCY_HZ = 4_100f

        /** Smallest lag searched for a periodic dip. */
        private const val MIN_SEARCH_LAG = 2

        /** Smallest input accepted for the analysis. */
        private const val MIN_ANALYSIS_SIZE = 4

        /** Smallest supported analysis window. */
        private const val MIN_WINDOW_SIZE = 16

        /**
         * Relative energy floor below which a difference is treated as zero:
         * the round-trip FFT autocorrelation leaves tiny numerical residuals
         * on perfectly periodic or constant signals.
         */
        private const val ENERGY_ROUNDING_EPSILON = 1e-9

        /** Smallest power of two greater than or equal to [value]. */
        private fun nextPowerOfTwo(value: Int): Int {
            var result = 1
            while (result < value) result = result shl 1
            return result
        }
    }
}
