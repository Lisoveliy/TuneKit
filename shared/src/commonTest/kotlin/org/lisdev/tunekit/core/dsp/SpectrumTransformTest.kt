package org.lisdev.tunekit.core.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Tests for [SpectrumTransform], [findSpectrumPeak] and [FrequencyAxis].
 */
class SpectrumTransformTest {

    private val sampleRate = 44_100

    private fun sine(size: Int, frequencyHz: Double, amplitude: Double = 1.0): FloatArray =
        FloatArray(size) { n -> (amplitude * sin(2.0 * PI * frequencyHz * n / sampleRate)).toFloat() }

    /** A bin-centered full-scale sine reads 0 dBFS at its bin. */
    @Test
    fun binCenteredSineHasExactLevel() {
        val fftSize = 4096
        val bin = 93
        val frequency = bin.toDouble() * sampleRate / fftSize
        val signal = sine(fftSize, frequency)
        val levels = FloatArray(fftSize / 2 + 1)

        SpectrumTransform(fftSize, sampleRate).computeDb(signal, output = levels)

        assertEquals(0f, levels[bin], 0.05f, "Sine bin level")
        val peak = assertNotNull(findSpectrumPeak(levels, fftSize, sampleRate))
        assertEquals(bin, peak.bin)
        assertEquals(frequency.toFloat(), peak.frequencyHz, 0.2f)
        assertEquals(0f, peak.levelDb, 0.05f)
    }

    /** Amplitude 0.5 reads -6.02 dBFS. */
    @Test
    fun halfAmplitudeSineReadsMinusSixDb() {
        val fftSize = 4096
        val bin = 47
        val frequency = bin.toDouble() * sampleRate / fftSize
        val signal = sine(fftSize, frequency, amplitude = 0.5)
        val levels = FloatArray(fftSize / 2 + 1)

        SpectrumTransform(fftSize, sampleRate).computeDb(signal, output = levels)

        assertEquals(-6.0206f, levels[bin], 0.05f)
        val peak = assertNotNull(findSpectrumPeak(levels, fftSize, sampleRate))
        assertEquals(frequency.toFloat(), peak.frequencyHz, 0.2f)
        assertEquals(-6.0206f, peak.levelDb, 0.05f)
    }

    /** Parabolic interpolation recovers a non-bin-centered sine. */
    @Test
    fun nonBinCenteredSineIsInterpolated() {
        val fftSize = 4096
        val signal = sine(fftSize, 1000.0, amplitude = 0.8)
        val levels = FloatArray(fftSize / 2 + 1)

        SpectrumTransform(fftSize, sampleRate).computeDb(signal, output = levels)

        val peak = assertNotNull(findSpectrumPeak(levels, fftSize, sampleRate))
        assertTrue(abs(peak.frequencyHz - 1000f) < 1.5f, "Peak was ${peak.frequencyHz} Hz")
        // The interpolated peak level is above the sampled bin level.
        assertTrue(peak.levelDb >= levels[peak.bin] - 1e-4f)
        assertTrue(peak.levelDb <= 0f)
    }

    /** Silence collapses every bin to the internal floor. */
    @Test
    fun silenceIsFloor() {
        val fftSize = 1024
        val levels = FloatArray(fftSize / 2 + 1)
        SpectrumTransform(fftSize, sampleRate).computeDb(FloatArray(fftSize), output = levels)

        assertTrue(levels.all { it == SPECTRUM_FLOOR_DB })
        val peak = assertNotNull(findSpectrumPeak(levels, fftSize, sampleRate))
        assertEquals(SPECTRUM_FLOOR_DB, peak.levelDb)
    }

    /** DC and bins above 20 kHz are excluded from the main peak. */
    @Test
    fun peakSearchExcludesDcAndOutOfRangeBins() {
        val fftSize = 4096
        val levels = FloatArray(fftSize / 2 + 1) { SPECTRUM_FLOOR_DB }
        levels[0] = -1f
        levels[41] = -20f
        levels[1900] = -5f
        levels[2000] = -3f

        val peak = assertNotNull(findSpectrumPeak(levels, fftSize, sampleRate))

        assertEquals(41, peak.bin)
        assertTrue(peak.frequencyHz in 430f..450f)
    }

    /** An impulse produces a flat, finite spectrum above the floor. */
    @Test
    fun impulseSpectrumIsFlat() {
        val fftSize = 1024
        val impulse = FloatArray(fftSize).also { it[fftSize / 2] = 1f }
        val levels = FloatArray(fftSize / 2 + 1)
        SpectrumTransform(fftSize, sampleRate).computeDb(impulse, output = levels)

        val expected = levels[100]
        for (bin in 1 until fftSize / 2) {
            assertEquals(expected, levels[bin], 0.01f, "Bin $bin")
        }
        assertTrue(expected > SPECTRUM_FLOOR_DB)
    }

    /** The transform is reusable: a second frame overwrites the output. */
    @Test
    fun transformIsReusable() {
        val fftSize = 1024
        val transform = SpectrumTransform(fftSize, sampleRate)
        val levels = FloatArray(fftSize / 2 + 1)
        transform.computeDb(sine(fftSize, 1000.0), output = levels)
        assertTrue(levels.any { it > -20f })

        transform.computeDb(FloatArray(fftSize), output = levels)
        assertTrue(levels.all { it == SPECTRUM_FLOOR_DB })
    }

    /** Invalid input geometry is rejected. */
    @Test
    fun rejectsShortBuffers() {
        val transform = SpectrumTransform(1024, sampleRate)
        val output = FloatArray(transform.binCount)
        assertTrue(
            runCatching { transform.computeDb(FloatArray(10), output = output) }.isFailure,
        )
        assertTrue(
            runCatching { transform.computeDb(FloatArray(1024), output = FloatArray(10)) }.isFailure,
        )
    }

    /** Logarithmic axis maps 20 Hz..20 kHz, geometric center to the middle. */
    @Test
    fun logarithmicAxisMapping() {
        val axis = FrequencyAxis(FrequencyAxisScale.Logarithmic)

        assertEquals(0f, axis.fractionOf(20f), 1e-6f)
        assertEquals(1f, axis.fractionOf(20_000f), 1e-6f)
        assertEquals(0.5f, axis.fractionOf(632.4555f), 1e-4f)
        assertEquals(632.4555f, axis.frequencyAt(0.5f), 0.01f)
        assertEquals(0f, axis.fractionOf(-10f))
        assertEquals(1f, axis.fractionOf(48_000f))
        assertEquals(20f, axis.frequencyAt(-1f), 1e-4f)
        assertEquals(20_000f, axis.frequencyAt(2f), 0.1f)
    }

    /** Linear axis runs from 0 Hz to 20 kHz. */
    @Test
    fun linearAxisMapping() {
        val axis = FrequencyAxis(FrequencyAxisScale.Linear)

        assertEquals(0f, axis.fractionOf(0f), 1e-6f)
        assertEquals(0.5f, axis.fractionOf(10_000f), 1e-6f)
        assertEquals(1f, axis.fractionOf(20_000f), 1e-6f)
        assertEquals(10_000f, axis.frequencyAt(0.5f), 1e-3f)
        assertEquals(0f, axis.frequencyAt(0f), 1e-3f)
        assertEquals(20_000f, axis.frequencyAt(1f), 1e-3f)
        assertEquals(0f, axis.fractionOf(-5f))
        assertEquals(1f, axis.fractionOf(25_000f))
        val roundTrip = axis.frequencyAt(axis.fractionOf(3_500f))
        assertEquals(3_500f, roundTrip, 0.01f)
    }

    /** Window sum normalization keeps zero amplitude at the floor. */
    @Test
    fun amplitudeToDbfsHandlesDegenerateInput() {
        assertEquals(SPECTRUM_FLOOR_DB, amplitudeToDbfs(0.0, 512.0))
        assertEquals(SPECTRUM_FLOOR_DB, amplitudeToDbfs(Double.NaN, 512.0))
        assertEquals(SPECTRUM_FLOOR_DB, amplitudeToDbfs(10.0, 0.0))
        assertEquals(0f, amplitudeToDbfs(512.0, 512.0), 1e-4f)
    }

    /** Cursor level interpolation blends neighboring bins linearly in dB. */
    @Test
    fun levelInterpolationAcrossBins() {
        val fftSize = 1024
        val levels = FloatArray(fftSize / 2 + 1) { -100f }
        levels[10] = -20f
        levels[11] = -40f
        // Bin spacing is 44100 / 1024 ~= 43.066 Hz.
        val bin10 = 10f * sampleRate / fftSize
        val bin11 = 11f * sampleRate / fftSize
        val mid = (bin10 + bin11) / 2f

        assertEquals(-20f, interpolateLevelDb(levels, bin10, fftSize, sampleRate), 0.1f)
        assertEquals(-30f, interpolateLevelDb(levels, mid, fftSize, sampleRate), 0.3f)
        assertEquals(-100f, interpolateLevelDb(FloatArray(fftSize / 2 + 1) { -100f }, mid, fftSize, sampleRate))
        // Out-of-range frequencies clamp to the nearest edge bins.
        assertEquals(-100f, interpolateLevelDb(levels, -500f, fftSize, sampleRate))
        assertEquals(SPECTRUM_FLOOR_DB, interpolateLevelDb(levels, Float.NaN, fftSize, sampleRate))
    }
}
