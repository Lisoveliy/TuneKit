package org.lisdev.tunekit.core.dsp

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tests for [PowerSpectrumAverager].
 */
class SpectrumAveragingTest {

    /** Averaging off copies the input through unchanged. */
    @Test
    fun offCopiesInput() {
        val averager = PowerSpectrumAverager(binCount = 2, tauMs = 0)
        val input = floatArrayOf(-12f, -45f)
        val output = FloatArray(2)

        averager.process(input, deltaSeconds = 0.01f, outputDb = output)

        assertEquals(-12f, output[0], 1e-4f)
        assertEquals(-45f, output[1], 1e-4f)
    }

    /** The first frame initializes the average without smoothing. */
    @Test
    fun firstFrameInitializes() {
        val averager = PowerSpectrumAverager(binCount = 2, tauMs = 300)
        val output = FloatArray(2)

        averager.process(floatArrayOf(-6f, -60f), deltaSeconds = 0.05f, outputDb = output)

        assertEquals(-6f, output[0], 1e-4f)
        assertEquals(-60f, output[1], 1e-4f)
    }

    /** The smoothing coefficient follows alpha = 1 - exp(-dt/tau). */
    @Test
    fun blendsInPowerDomainWithActualInterval() {
        val tauMs = 100
        val averager = PowerSpectrumAverager(binCount = 2, tauMs = tauMs)
        val output = FloatArray(2)
        averager.process(floatArrayOf(0f, -20f), deltaSeconds = 0.1f, outputDb = output)

        averager.process(floatArrayOf(-20f, -20f), deltaSeconds = 0.1f, outputDb = output)

        val alpha = 1.0 - exp(-1.0)
        val expectedPower = alpha * 10.0.pow(-20.0 / 10.0) + (1.0 - alpha) * 1.0
        val expectedDb = (10.0 * log10(expectedPower)).toFloat()
        assertEquals(expectedDb, output[0], 0.01f)
        assertEquals(-20f, output[1], 0.01f)
    }

    /** A larger actual interval makes the average follow the new frame faster. */
    @Test
    fun largerIntervalFollowsFaster() {
        val shortGap = PowerSpectrumAverager(binCount = 1, tauMs = 100)
        val longGap = PowerSpectrumAverager(binCount = 1, tauMs = 100)
        val shortOut = FloatArray(1)
        val longOut = FloatArray(1)

        shortGap.process(floatArrayOf(0f), 0.05f, shortOut)
        longGap.process(floatArrayOf(0f), 0.05f, longOut)
        shortGap.process(floatArrayOf(-20f), 0.05f, shortOut)
        longGap.process(floatArrayOf(-20f), 0.2f, longOut)

        assertTrue(longOut[0] < shortOut[0], "Longer interval must follow faster")
    }

    /** Reset makes the next frame initialize again. */
    @Test
    fun resetReinitializes() {
        val averager = PowerSpectrumAverager(binCount = 1, tauMs = 300)
        val output = FloatArray(1)
        averager.process(floatArrayOf(0f), 0.05f, output)
        averager.process(floatArrayOf(-60f), 0.05f, output)
        assertTrue(output[0] > -60f)

        averager.reset()
        averager.process(floatArrayOf(-60f), 0.05f, output)

        assertEquals(-60f, output[0], 1e-4f)
    }

    /** Levels are clamped into the supported dBFS range. */
    @Test
    fun clampsLevels() {
        val averager = PowerSpectrumAverager(binCount = 2, tauMs = 0)
        val output = FloatArray(2)

        averager.process(floatArrayOf(10f, -500f), 0.01f, output)

        assertEquals(0f, output[0])
        assertEquals(SPECTRUM_FLOOR_DB, output[1])
    }

    /** Non-positive intervals do not update the running average. */
    @Test
    fun nonPositiveIntervalHoldsAverage() {
        val averager = PowerSpectrumAverager(binCount = 1, tauMs = 100)
        val output = FloatArray(1)
        averager.process(floatArrayOf(0f), 0.1f, output)
        averager.process(floatArrayOf(-60f), 0f, output)
        assertTrue(abs(output[0] - 0f) < 1e-4f, "Output was ${output[0]}")

        averager.process(floatArrayOf(-60f), -1f, output)
        assertTrue(abs(output[0] - 0f) < 1e-4f, "Output was ${output[0]}")
    }
}
