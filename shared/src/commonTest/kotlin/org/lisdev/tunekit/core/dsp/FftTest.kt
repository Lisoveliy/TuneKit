package org.lisdev.tunekit.core.dsp

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tests for the FFT-based linear autocorrelation: the transform must match
 * the naive double-loop correlation within floating point rounding, hold
 * for non-power-of-two input sizes, and stay correct for trivial signals.
 */
class FftTest {

    @Test
    fun matchesNaiveCorrelationOnRandomSignal() {
        val random = Random(RANDOM_SEED)
        val samples = FloatArray(SIZE) { random.nextFloat() * 2f - 1f }
        val fft = Fft(SIZE)
        val actual = DoubleArray(MAX_LAG + 1)
        fft.correlation(samples, SIZE, MAX_LAG, actual)

        for (tau in 0..MAX_LAG) {
            var expected = 0.0
            for (index in 0 until SIZE - tau) {
                expected += samples[index].toDouble() * samples[index + tau]
            }
            assertEquals(
                expected,
                actual[tau],
                kotlin.math.abs(expected) * RELATIVE_TOLERANCE + ABSOLUTE_TOLERANCE,
                "Lag $tau diverges from the naive correlation",
            )
        }
    }

    @Test
    fun impulseProducesDeltaCorrelation() {
        val samples = FloatArray(SIZE)
        samples[IMPULSE_OFFSET] = 1f
        val fft = Fft(SIZE)
        val actual = DoubleArray(MAX_LAG + 1)
        fft.correlation(samples, SIZE, MAX_LAG, actual)

        assertEquals(1.0, actual[0], ABSOLUTE_TOLERANCE)
        for (tau in 1..MAX_LAG) {
            assertEquals(0.0, actual[tau], ABSOLUTE_TOLERANCE, "Lag $tau must be silent for an impulse")
        }
    }

    @Test
    fun silenceProducesZeroCorrelation() {
        val fft = Fft(SIZE)
        val actual = DoubleArray(MAX_LAG + 1) { Double.POSITIVE_INFINITY }
        fft.correlation(FloatArray(SIZE), SIZE, MAX_LAG, actual)

        for (tau in 0..MAX_LAG) {
            assertEquals(0.0, actual[tau], 0.0, "Lag $tau must be exactly zero on silence")
        }
    }

    @Test
    fun handlesSizesBelowTheCapacity() {
        val random = Random(RANDOM_SEED + 1)
        val shortSize = 37
        val samples = FloatArray(SIZE) { random.nextFloat() - 0.5f }
        val fft = Fft(SIZE)
        val actual = DoubleArray(shortSize / 2 + 1)
        fft.correlation(samples, shortSize, shortSize / 2, actual)

        for (tau in 0..shortSize / 2) {
            var expected = 0.0
            for (index in 0 until shortSize - tau) {
                expected += samples[index].toDouble() * samples[index + tau]
            }
            assertTrue(
                kotlin.math.abs(expected - actual[tau]) < 1e-9,
                "Lag $tau diverges for a short input",
            )
        }
    }

    @Test
    fun powerOfTwoSizeWorks() {
        val random = Random(RANDOM_SEED + 2)
        val size = 512
        val samples = FloatArray(size) { random.nextFloat() - 0.5f }
        val fft = Fft(Fft.nextPowerOfTwo(2L * size - 1))
        val actual = DoubleArray(size / 2 + 1)
        fft.correlation(samples, size, size / 2, actual)
        var expectedMax = 0.0
        for (tau in 0..size / 2) {
            var expected = 0.0
            for (index in 0 until size - tau) {
                expected += samples[index].toDouble() * samples[index + tau]
            }
            expectedMax = maxOf(expectedMax, kotlin.math.abs(expected - actual[tau]))
        }
        assertTrue(expectedMax < 1e-9, "Power-of-two size diverges by $expectedMax")
    }

    private companion object {
        /** Size of the synthesized test signal. */
        const val SIZE = 333

        /** Largest lag compared against the naive loop. */
        const val MAX_LAG = 140

        /** Offset of the impulse inside the frame. */
        const val IMPULSE_OFFSET = 17

        /** Seed of the test noise realization. */
        const val RANDOM_SEED = 99

        /** Relative tolerance of the correlation comparison. */
        const val RELATIVE_TOLERANCE = 1e-9

        /** Absolute tolerance floor of the correlation comparison. */
        const val ABSOLUTE_TOLERANCE = 1e-12
    }
}
