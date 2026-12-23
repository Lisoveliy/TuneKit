package org.lisdev.tunekit.core.dsp

import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests for the YIN fundamental frequency estimator on synthetic signals
 * with well-known ground truth.
 */
class YinTest {

    private val yin = Yin()

    @Test
    fun detectsLowE2() {
        assertPitchDetected(82.41f)
    }

    @Test
    fun detectsG3() {
        assertPitchDetected(196f)
    }

    @Test
    fun detectsDetectionFloor() {
        assertPitchDetected(DETECTION_FLOOR_HZ)
    }

    @Test
    fun detectsDetectionCeiling() {
        assertPitchDetected(DETECTION_CEILING_HZ, CEILING_MAX_RELATIVE_ERROR)
    }

    @Test
    fun detectsA4() {
        assertPitchDetected(440f)
    }

    @Test
    fun detectsE5() {
        assertPitchDetected(659.25f)
    }

    @Test
    fun detectsA5() {
        assertPitchDetected(880f)
    }

    @Test
    fun detectsPitchInShorterThanWindowInput() {
        val samples = sine(440f, SAMPLE_RATE, length = 1_000)
        val actual = assertNotNull(yin.findPitch(samples, SAMPLE_RATE))
        assertEquals(440f, actual, 440f * MAX_RELATIVE_ERROR)
    }

    @Test
    fun silenceReturnsNull() {
        val samples = FloatArray(Yin.DEFAULT_WINDOW_SIZE)
        assertNull(yin.findPitch(samples, SAMPLE_RATE))
    }

    @Test
    fun constantSignalReturnsNull() {
        val samples = FloatArray(Yin.DEFAULT_WINDOW_SIZE) { 0.5f }
        assertNull(yin.findPitch(samples, SAMPLE_RATE))
    }

    @Test
    fun whiteNoiseReturnsNull() {
        val random = Random(RANDOM_SEED)
        val samples = FloatArray(Yin.DEFAULT_WINDOW_SIZE) { random.nextFloat() * 2f - 1f }
        assertNull(yin.findPitch(samples, SAMPLE_RATE))
    }

    @Test
    fun frequencyBelowDetectionRangeReturnsNull() {
        val samples = sine(BELOW_RANGE_HZ, SAMPLE_RATE, Yin.DEFAULT_WINDOW_SIZE)
        assertNull(yin.findPitch(samples, SAMPLE_RATE))
    }

    @Test
    fun frequencyAboveDetectionRangeReturnsNull() {
        val samples = sine(ABOVE_RANGE_HZ, SAMPLE_RATE, Yin.DEFAULT_WINDOW_SIZE)
        assertNull(yin.findPitch(samples, SAMPLE_RATE))
    }

    @Test
    fun estimateReportsAcceptedDipDiagnostics() {
        val samples = sine(440f, SAMPLE_RATE, Yin.DEFAULT_WINDOW_SIZE)
        val estimate = assertNotNull(yin.findEstimate(samples, SAMPLE_RATE))
        val frequency = assertNotNull(estimate.frequencyHz)
        assertEquals(440f, frequency, 440f * MAX_RELATIVE_ERROR)
        assertTrue(estimate.tau > 0)
        val dip = assertNotNull(estimate.dipValue)
        assertTrue(dip < Yin.DEFAULT_THRESHOLD)
        assertEquals(dip, estimate.minNormalizedDifference)
        assertEquals(estimate.tau, estimate.minNormalizedTau)
    }

    @Test
    fun estimateReportsNoDipDiagnosticsOnNoise() {
        val random = Random(RANDOM_SEED)
        val samples = FloatArray(Yin.DEFAULT_WINDOW_SIZE) { random.nextFloat() * 2f - 1f }
        val estimate = assertNotNull(yin.findEstimate(samples, SAMPLE_RATE))
        assertNull(estimate.frequencyHz)
        assertEquals(-1, estimate.tau)
        assertNull(estimate.dipValue)
        assertTrue(estimate.minNormalizedDifference >= Yin.DEFAULT_THRESHOLD)
        assertTrue(estimate.minNormalizedTau in 2..Yin.DEFAULT_WINDOW_SIZE / 2)
    }

    @Test
    fun continuationFindsTrackedPitchWhenPrimaryDipMisses() {
        val noisy = noisySine(440f)
        val strict = Yin(threshold = 0.001f)
        val estimate = assertNotNull(
            strict.findEstimate(
                samples = noisy,
                sampleRate = SAMPLE_RATE,
                continuationFrequencyHz = 440f,
                continuationThreshold = 0.5f,
            ),
        )
        assertNull(estimate.frequencyHz)
        val continuation = assertNotNull(estimate.continuationFrequencyHz)
        assertEquals(440f, continuation, 440f * 0.01f)
        assertTrue(assertNotNull(estimate.continuationDipValue) < 0.5f)
    }

    @Test
    fun continuationRejectsExpectedPitchAbsentFromSignal() {
        val noisy = noisySine(440f)
        val strict = Yin(threshold = 0.001f)
        val estimate = assertNotNull(
            strict.findEstimate(
                samples = noisy,
                sampleRate = SAMPLE_RATE,
                continuationFrequencyHz = 330f,
                continuationThreshold = 0.1f,
            ),
        )
        assertNull(estimate.frequencyHz)
        assertNull(estimate.continuationFrequencyHz)
    }

    @Test
    fun continuationAcceptsWeakFundamentalWhenOddSupportIsLow() {
        val samples = harmonicTone(
            fundamentalHz = TRACKED_HZ,
            fundamentalAmplitude = 0.05f,
            secondHarmonicAmplitude = 0.5f,
        )
        val estimate = assertNotNull(
            yin.findEstimate(
                samples = samples,
                sampleRate = SAMPLE_RATE,
                continuationFrequencyHz = TRACKED_HZ,
            ),
        )
        val continuation = assertNotNull(estimate.continuationFrequencyHz)
        assertEquals(TRACKED_HZ, continuation, TRACKED_HZ * MAX_RELATIVE_ERROR)
        val oddSupport = assertNotNull(estimate.continuationSupport)
        assertTrue(oddSupport < 0.40f, "Expected low odd support, got $oddSupport")
        assertTrue(assertNotNull(estimate.continuationFundamentalSupport) >= Yin.CONTINUATION_FUNDAMENTAL_RATIO)
    }

    @Test
    fun continuationRejectsHigherHarmonicTones() {
        for (multiple in HIGHER_HARMONICS) {
            val frequency = TRACKED_HZ * multiple
            val samples = sine(frequency, SAMPLE_RATE, Yin.DEFAULT_WINDOW_SIZE)
            val estimate = assertNotNull(
                yin.findEstimate(
                    samples = samples,
                    sampleRate = SAMPLE_RATE,
                    continuationFrequencyHz = TRACKED_HZ,
                ),
            )
            assertNull(
                estimate.continuationFrequencyHz,
                "Continuation locked onto ${multiple}x tone",
            )
            val detected = assertNotNull(estimate.frequencyHz, "Primary missed ${multiple}x tone")
            assertEquals(frequency, detected, frequency * CEILING_MAX_RELATIVE_ERROR)
        }
    }

    /** A tone with a weak fundamental and a strong second harmonic. */
    private fun harmonicTone(
        fundamentalHz: Float,
        fundamentalAmplitude: Float,
        secondHarmonicAmplitude: Float,
    ): FloatArray = FloatArray(Yin.DEFAULT_WINDOW_SIZE) { index ->
        val phase = 2.0 * PI * fundamentalHz * index / SAMPLE_RATE
        (fundamentalAmplitude * sin(phase) + secondHarmonicAmplitude * sin(2.0 * phase)).toFloat()
    }

    /** A 440 Hz-like tone of the given frequency buried in fixed-seed noise. */
    private fun noisySine(frequencyHz: Float): FloatArray {
        val random = Random(RANDOM_SEED)
        val tone = sine(frequencyHz, SAMPLE_RATE, Yin.DEFAULT_WINDOW_SIZE, amplitude = 0.4f)
        return FloatArray(Yin.DEFAULT_WINDOW_SIZE) { index ->
            tone[index] + (random.nextFloat() * 2f - 1f) * 0.05f
        }
    }

    /**
     * Feeds the estimator with a pure sine at [expectedHz] and asserts the
     * estimate stays within the given relative tolerance of the expected
     * frequency.
     *
     * @param maxRelativeError Accepted relative error for this estimate;
     * the default `0.1%` holds for musically sampled notes, while the
     * detection ceiling needs a wider margin because one lag of the coarse
     * sub-sample grid covers a larger frequency step up there.
     */
    private fun assertPitchDetected(expectedHz: Float, maxRelativeError: Float = MAX_RELATIVE_ERROR) {
        val samples = sine(expectedHz, SAMPLE_RATE, Yin.DEFAULT_WINDOW_SIZE)
        val actual = yin.findPitch(samples, SAMPLE_RATE)
        assertNotNull(actual, "No pitch detected for ${expectedHz}Hz")
        val tolerance = expectedHz * maxRelativeError
        assertEquals(expectedHz, actual, tolerance, "Expected ${expectedHz}Hz, got ${actual}Hz")
    }

    /**
     * Builds a pure sine used by the tests. The amplitude of `0.5` and the
     * zero starting phase are far above the silence level and carry many
     * full periods inside the window for every tested frequency, which is
     * exactly the input shape YIN expects.
     */
    private fun sine(
        frequencyHz: Float,
        sampleRate: Int,
        length: Int,
        amplitude: Float = SINE_AMPLITUDE,
    ): FloatArray = FloatArray(length) { index ->
        amplitude * sin(2.0 * PI * frequencyHz * index / sampleRate).toFloat()
    }

    private companion object {
        /** Sample rate of the synthetic signals in hertz. */
        const val SAMPLE_RATE = 44_100

        /** Amplitude of the test sines; scale-independent for YIN. */
        const val SINE_AMPLITUDE = 0.5f

        /** Seed that fixes the white noise realization of the noise test. */
        const val RANDOM_SEED = 42

        /** Lower bound of the detection range in hertz. */
        const val DETECTION_FLOOR_HZ = 21f

        /** Upper bound of the detection range in hertz. */
        const val DETECTION_CEILING_HZ = 4_000f

        /** Frequency below the supported detection floor in hertz. */
        const val BELOW_RANGE_HZ = 15f

        /** Frequency above the supported detection ceiling in hertz. */
        const val ABOVE_RANGE_HZ = 8_500f

        /** Maximum accepted relative error of the pitch estimate. */
        const val MAX_RELATIVE_ERROR = 0.001f

        /** Pitch of the tracked note in continuation tests. */
        const val TRACKED_HZ = 440f

        /** Higher multiples of [TRACKED_HZ] that must not be mistaken for it. */
        val HIGHER_HARMONICS = intArrayOf(2, 3, 4, 5)

        /** Wider tolerance for the detection ceiling estimate. */
        const val CEILING_MAX_RELATIVE_ERROR = 0.004f
    }
}
