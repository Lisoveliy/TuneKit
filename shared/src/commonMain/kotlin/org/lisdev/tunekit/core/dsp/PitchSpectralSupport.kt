package org.lisdev.tunekit.core.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * Spectral harmonic support of an expected pitch, computed with a Hann
 * windowed Goertzel filter so both pitch detectors gate continuation
 * candidates with the same criterion.
 *
 * The Hann window and the harmonic list are precomputed once per instance,
 * so evaluating a frame allocates nothing.
 *
 * @param windowSize Number of samples of a full analysis window; shorter
 * inputs are analyzed with a rectangular window.
 */
internal class PitchSpectralSupport(
    private val windowSize: Int,
) {

    /** Symmetric Hann window matching the one used by the YIN estimator. */
    private val hannWindow = FloatArray(windowSize) { index ->
        val denominator = maxOf(1, windowSize - 1)
        (0.5 - 0.5 * cos(2.0 * PI * index / denominator)).toFloat()
    }

    /**
     * Normalized spectral support of [baseFrequencyHz]: the sum of the 1x,
     * 3x and 5x Goertzel magnitudes and the magnitude of the fundamental
     * (1x) alone, both divided by the frame RMS.
     *
     * @param samples Input signal.
     * @param size Number of samples to analyze, `<= windowSize`.
     * @param sampleRate Sample rate in hertz.
     * @param baseFrequencyHz Expected fundamental frequency in hertz.
     * @return Support values or `null` when the frame is silent.
     */
    fun evaluate(
        samples: FloatArray,
        size: Int,
        sampleRate: Int,
        baseFrequencyHz: Float,
    ): Support? {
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
        return Support(
            odd = (oddSum / rms).toFloat(),
            fundamental = (fundamental / rms).toFloat(),
        )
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
     * Normalized spectral metrics of an expected pitch.
     *
     * @property odd Sum of the 1x, 3x and 5x magnitudes divided by RMS.
     * @property fundamental Magnitude of the 1x fundamental divided by RMS.
     */
    data class Support(
        val odd: Float,
        val fundamental: Float,
    )

    private companion object {
        /** Odd harmonics used by the spectral continuation check. */
        val ODD_HARMONICS = floatArrayOf(1f, 3f, 5f)
    }
}
