package org.lisdev.tunekit.core.dsp

import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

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

        /** Wider tolerance for the detection ceiling estimate. */
        const val CEILING_MAX_RELATIVE_ERROR = 0.004f
    }
}
