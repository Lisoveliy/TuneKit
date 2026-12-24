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
 * Tests for the FFT autocorrelation pitch detector on synthetic signals with
 * well-known ground truth.
 */
class FftPitchDetectorTest {

    private val detector = FftPitchDetector()

    @Test
    fun detectsPitchAcrossRange() {
        for (frequency in DETECTED_FREQUENCIES) {
            val samples = sine(frequency, SAMPLE_RATE, FftPitchDetector.DEFAULT_WINDOW_SIZE)
            val analysis = detector.analyze(samples, SAMPLE_RATE)
            val primary = assertNotNull(analysis.primary, "No pitch detected for ${frequency}Hz")
            val tolerance =
                frequency * if (frequency >= DETECTION_CEILING_HZ) CEILING_MAX_RELATIVE_ERROR else MAX_RELATIVE_ERROR
            assertEquals(
                frequency,
                primary.frequencyHz,
                tolerance,
                "Expected ${frequency}Hz, got ${primary.frequencyHz}Hz",
            )
            assertTrue(primary.quality >= 0f && primary.quality <= 1f)
        }
    }

    @Test
    fun detectsPitchInShorterThanWindowInput() {
        val samples = sine(440f, SAMPLE_RATE, length = 3_000)
        val analysis = detector.analyze(samples, SAMPLE_RATE)
        val primary = assertNotNull(analysis.primary)
        assertEquals(440f, primary.frequencyHz, 440f * MAX_RELATIVE_ERROR)
    }

    @Test
    fun silenceReturnsEmptyAnalysis() {
        val analysis = detector.analyze(FloatArray(FftPitchDetector.DEFAULT_WINDOW_SIZE), SAMPLE_RATE)
        assertNull(analysis.primary)
        assertNull(analysis.continuation)
    }

    @Test
    fun constantSignalReturnsEmptyAnalysis() {
        val samples = FloatArray(FftPitchDetector.DEFAULT_WINDOW_SIZE) { 0.5f }
        val analysis = detector.analyze(samples, SAMPLE_RATE)
        assertNull(analysis.primary)
        assertNull(analysis.continuation)
    }

    @Test
    fun whiteNoiseReturnsEmptyAnalysis() {
        val random = Random(RANDOM_SEED)
        val samples = FloatArray(FftPitchDetector.DEFAULT_WINDOW_SIZE) { random.nextFloat() * 2f - 1f }
        val analysis = detector.analyze(samples, SAMPLE_RATE)
        assertNull(analysis.primary)
        assertNull(analysis.continuation)
    }

    @Test
    fun continuationFindsTrackedPitchWhenPrimaryDipMisses() {
        val noisy = noisySine(440f)
        val strict = FftPitchDetector(threshold = 0.001f)
        val analysis = strict.analyze(noisy, SAMPLE_RATE, expectedFrequencyHz = 440f)
        assertNull(analysis.primary)
        val continuation = assertNotNull(analysis.continuation)
        assertEquals(440f, continuation.frequencyHz, 440f * 0.01f)
        assertTrue(continuation.quality > 0.5f)
        assertTrue(analysis.expectedPitchPresent)
    }

    @Test
    fun continuationAcceptsWeakFundamental() {
        val samples = FloatArray(FftPitchDetector.DEFAULT_WINDOW_SIZE) { index ->
            val phase = 2.0 * PI * TRACKED_HZ * index / SAMPLE_RATE
            (0.05f * sin(phase) + 0.5f * sin(2.0 * phase)).toFloat()
        }
        val analysis = detector.analyze(samples, SAMPLE_RATE, expectedFrequencyHz = TRACKED_HZ)
        val continuation = assertNotNull(analysis.continuation)
        assertEquals(TRACKED_HZ, continuation.frequencyHz, TRACKED_HZ * MAX_RELATIVE_ERROR)
        assertTrue(analysis.expectedPitchPresent)
    }

    @Test
    fun continuationRejectsHigherHarmonicTones() {
        for (multiple in HIGHER_HARMONICS) {
            val frequency = TRACKED_HZ * multiple
            val samples = sine(frequency, SAMPLE_RATE, FftPitchDetector.DEFAULT_WINDOW_SIZE)
            val analysis = detector.analyze(samples, SAMPLE_RATE, expectedFrequencyHz = TRACKED_HZ)
            assertNull(
                analysis.continuation,
                "Continuation locked onto ${multiple}x tone",
            )
            val primary = assertNotNull(analysis.primary, "Primary missed ${multiple}x tone")
            assertEquals(frequency, primary.frequencyHz, frequency * CEILING_MAX_RELATIVE_ERROR)
        }
    }

    /** A 440 Hz-like tone of the given frequency buried in fixed-seed noise. */
    private fun noisySine(frequencyHz: Float): FloatArray {
        val random = Random(RANDOM_SEED)
        val tone = sine(frequencyHz, SAMPLE_RATE, FftPitchDetector.DEFAULT_WINDOW_SIZE, amplitude = 0.4f)
        return FloatArray(FftPitchDetector.DEFAULT_WINDOW_SIZE) { index ->
            tone[index] + (random.nextFloat() * 2f - 1f) * 0.05f
        }
    }

    /** Builds a pure sine with zero starting phase. */
    private fun sine(frequencyHz: Float, sampleRate: Int, length: Int, amplitude: Float = SINE_AMPLITUDE): FloatArray =
        FloatArray(length) { index ->
            amplitude * sin(2.0 * PI * frequencyHz * index / sampleRate).toFloat()
        }

    private companion object {
        /** Sample rate of the synthetic signals in hertz. */
        const val SAMPLE_RATE = 44_100

        /** Amplitude of the test sines. */
        const val SINE_AMPLITUDE = 0.5f

        /** Seed that fixes the white noise realization of the noise test. */
        const val RANDOM_SEED = 42

        /** Upper bound of the detection range in hertz. */
        const val DETECTION_CEILING_HZ = 4_000f

        /** Frequencies covering the tuner detection range. */
        val DETECTED_FREQUENCIES = floatArrayOf(
            21f,
            41.2034f,
            69.2957f,
            82.4069f,
            110f,
            195.9977f,
            277.1826f,
            440f,
            659.2551f,
            880f,
            DETECTION_CEILING_HZ,
        )

        /** Maximum accepted relative error of the pitch estimate. */
        const val MAX_RELATIVE_ERROR = 0.001f

        /** Wider tolerance for the detection ceiling estimate. */
        const val CEILING_MAX_RELATIVE_ERROR = 0.004f

        /** Pitch of the tracked note in continuation tests. */
        const val TRACKED_HZ = 440f

        /** Higher multiples of [TRACKED_HZ] that must not be mistaken for it. */
        val HIGHER_HARMONICS = intArrayOf(2, 3, 4, 5)
    }
}
