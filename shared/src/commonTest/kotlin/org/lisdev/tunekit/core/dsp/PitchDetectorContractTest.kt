package org.lisdev.tunekit.core.dsp

import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Shared contract tests for every [PitchAlgorithm] created through
 * [createPitchDetector], so YIN and FFT adapters are checked identically
 * through the common [PitchDetector] abstraction.
 */
class PitchDetectorContractTest {

    @Test
    fun factoryCreatesExpectedDetectorForEveryAlgorithm() {
        val yin = createPitchDetector(PitchAlgorithm.Yin)
        val fft = createPitchDetector(PitchAlgorithm.Fft)

        assertIs<YinPitchDetector>(yin)
        assertIs<FftPitchDetector>(fft)
        assertEquals(Yin.DEFAULT_WINDOW_SIZE, yin.windowSize)
        assertEquals(FftPitchDetector.DEFAULT_WINDOW_SIZE, fft.windowSize)
    }

    @Test
    fun detectsPitchAcrossRangeForEveryAlgorithm() {
        for (algorithm in PitchAlgorithm.entries) {
            val detector = createPitchDetector(algorithm)
            for (frequency in DETECTED_FREQUENCIES) {
                val samples = sine(frequency, detector.windowSize)
                val analysis = detector.analyze(samples, SAMPLE_RATE)
                val primary = assertNotNull(
                    analysis.primary,
                    "$algorithm: no pitch detected for ${frequency}Hz",
                )
                val tolerance = frequency *
                    if (frequency >= DETECTION_CEILING_HZ) CEILING_MAX_RELATIVE_ERROR else MAX_RELATIVE_ERROR
                assertEquals(
                    frequency,
                    primary.frequencyHz,
                    tolerance,
                    "$algorithm: expected ${frequency}Hz, got ${primary.frequencyHz}Hz",
                )
                assertTrue(primary.quality in 0f..1f, "$algorithm: quality out of range: ${primary.quality}")
                assertTrue(!analysis.expectedPitchPresent, "$algorithm: expected pitch must be absent without hint")
            }
        }
    }

    @Test
    fun detectsPitchInShorterThanWindowInputForEveryAlgorithm() {
        for (algorithm in PitchAlgorithm.entries) {
            val detector = createPitchDetector(algorithm)
            val samples = sine(440f, length = 3_000)
            val analysis = detector.analyze(samples, SAMPLE_RATE)
            val primary = assertNotNull(analysis.primary, "$algorithm: missed short 440Hz input")
            assertEquals(440f, primary.frequencyHz, 440f * MAX_RELATIVE_ERROR, "$algorithm")
        }
    }

    @Test
    fun silentConstantAndNoisySignalsReturnNoPitchForEveryAlgorithm() {
        for (algorithm in PitchAlgorithm.entries) {
            val detector = createPitchDetector(algorithm)
            val length = detector.windowSize
            val random = Random(RANDOM_SEED)
            val inputs = listOf(
                "silence" to FloatArray(length),
                "constant" to FloatArray(length) { 0.5f },
                "noise" to FloatArray(length) { random.nextFloat() * 2f - 1f },
            )
            for ((name, samples) in inputs) {
                val analysis = detector.analyze(samples, SAMPLE_RATE)
                assertNull(analysis.primary, "$algorithm: $name must not produce primary pitch")
                assertNull(analysis.continuation, "$algorithm: $name must not produce continuation")
            }
        }
    }

    @Test
    fun frequenciesOutsideDetectionRangeAreRejectedForEveryAlgorithm() {
        for (algorithm in PitchAlgorithm.entries) {
            val detector = createPitchDetector(algorithm)
            for (frequency in listOf(BELOW_RANGE_HZ, ABOVE_RANGE_HZ)) {
                val samples = sine(frequency, detector.windowSize)
                val analysis = detector.analyze(samples, SAMPLE_RATE)
                assertNull(analysis.primary, "$algorithm: out-of-range ${frequency}Hz accepted")
                assertNull(analysis.continuation, "$algorithm: out-of-range ${frequency}Hz continuation")
            }
        }
    }

    @Test
    fun continuationAcceptsWeakFundamentalForEveryAlgorithm() {
        for (algorithm in PitchAlgorithm.entries) {
            val detector = createPitchDetector(algorithm)
            val samples = FloatArray(detector.windowSize) { index ->
                val phase = 2.0 * PI * TRACKED_HZ * index / SAMPLE_RATE
                (0.05f * sin(phase) + 0.5f * sin(2.0 * phase)).toFloat()
            }
            val analysis = detector.analyze(samples, SAMPLE_RATE, expectedFrequencyHz = TRACKED_HZ)
            val continuation = assertNotNull(analysis.continuation, "$algorithm: weak fundamental missed")
            assertEquals(TRACKED_HZ, continuation.frequencyHz, TRACKED_HZ * MAX_RELATIVE_ERROR, "$algorithm")
            assertTrue(analysis.primary == null, "$algorithm: continuation must suppress primary")
            assertTrue(analysis.expectedPitchPresent, "$algorithm: expected pitch not marked present")
        }
    }

    @Test
    fun continuationRejectsHigherHarmonicTonesForEveryAlgorithm() {
        for (algorithm in PitchAlgorithm.entries) {
            val detector = createPitchDetector(algorithm)
            for (multiple in HIGHER_HARMONICS) {
                val frequency = TRACKED_HZ * multiple
                val samples = sine(frequency, detector.windowSize)
                val analysis = detector.analyze(samples, SAMPLE_RATE, expectedFrequencyHz = TRACKED_HZ)
                assertNull(analysis.continuation, "$algorithm: continuation locked onto ${multiple}x tone")
                val primary = assertNotNull(analysis.primary, "$algorithm: primary missed ${multiple}x tone")
                assertEquals(
                    frequency,
                    primary.frequencyHz,
                    frequency * CEILING_MAX_RELATIVE_ERROR,
                    "$algorithm: ${multiple}x tone",
                )
            }
        }
    }

    /** Builds a pure sine with zero starting phase. */
    private fun sine(
        frequencyHz: Float,
        length: Int,
        amplitude: Float = SINE_AMPLITUDE,
    ): FloatArray = FloatArray(length) { index ->
        amplitude * sin(2.0 * PI * frequencyHz * index / SAMPLE_RATE).toFloat()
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

        /** Frequency below the supported detection floor in hertz. */
        const val BELOW_RANGE_HZ = 15f

        /** Frequency above the supported detection ceiling in hertz. */
        const val ABOVE_RANGE_HZ = 8_500f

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
