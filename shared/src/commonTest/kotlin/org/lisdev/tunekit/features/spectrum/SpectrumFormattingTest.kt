package org.lisdev.tunekit.features.spectrum

import org.lisdev.tunekit.core.dsp.FrequencyAxisScale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests for the spectrum number formatting, axis ticks and grid helpers.
 */
class SpectrumFormattingTest {

    @Test
    fun formatsFrequencyAndLevel() {
        assertEquals("440.0", formatFrequencyHz(440f))
        assertEquals("20.0", formatFrequencyHz(20f))
        assertEquals("−12.3", formatDbfs(-12.34f))
        assertEquals("0.0", formatDbfs(0f))
        assertEquals("0.0", formatDbfs(-0.04f))
        assertEquals("−120.0", formatDbfs(-120f))
        assertEquals("−100", formatFloorDb(-100f))
        assertEquals("−120", formatFloorDb(-120f))
        assertEquals("3.2", formatSecondsValue(3.24f))
    }

    @Test
    fun formatsTickLabels() {
        assertEquals("0", formatDbfsTick(0f))
        assertEquals("−20", formatDbfsTick(-20f))
        assertEquals("20", formatFrequencyTick(20f))
        assertEquals("500", formatFrequencyTick(500f))
        assertEquals("1k", formatFrequencyTick(1000f))
        assertEquals("2k", formatFrequencyTick(2000f))
        assertEquals("20k", formatFrequencyTick(20000f))
    }

    @Test
    fun axisTicksAndGridLevels() {
        assertEquals(
            listOf(20f, 50f, 100f, 200f, 500f, 1_000f, 2_000f, 5_000f, 10_000f, 20_000f),
            frequencyAxisTicks(FrequencyAxisScale.Logarithmic),
        )
        assertEquals(
            listOf(0f, 5_000f, 10_000f, 15_000f, 20_000f),
            frequencyAxisTicks(FrequencyAxisScale.Linear),
        )
        assertEquals(listOf(0f, -20f, -40f, -60f, -80f, -100f), dbGridLevels(-100f))
        assertEquals(listOf(0f, -20f, -40f, -60f, -80f, -95f), dbGridLevels(-95f))
        assertEquals(listOf(0f, -20f, -40f), dbGridLevels(-40f))
    }

    @Test
    fun timeGridAgesMatchHistoryDuration() {
        assertEquals(listOf(1, 2, 3, 4, 5), timeGridAges(5))
        assertEquals(listOf(2, 4, 6, 8, 10), timeGridAges(10))
        assertEquals(listOf(5, 10, 15, 20, 25, 30), timeGridAges(30))
    }

    @Test
    fun nearestNoteUsesA4Reference() {
        assertEquals("A4", formatNoteLabel(440f, 440f))
        assertEquals("A3", formatNoteLabel(220f, 440f))
        assertEquals("A4", formatNoteLabel(432f, 432f))
        assertNull(formatNoteLabel(0f, 440f))
        assertNull(formatNoteLabel(Float.NaN, 440f))
    }

    @Test
    fun columnMapCoversPlotWidth() {
        val map = buildSpectrumColumnMap(
            width = 100,
            fftSize = 1024,
            sampleRate = 44_100,
            scale = FrequencyAxisScale.Logarithmic,
        )
        val levels = FloatArray(513) { -100f }
        levels[100] = -12f
        val levelAtPeak = (0 until 100).maxOf { map.levelAt(it, null, levels, 1f) }
        assertEquals(-12f, levelAtPeak, 0.01f)
        val linear = buildSpectrumColumnMap(
            width = 100,
            fftSize = 1024,
            sampleRate = 44_100,
            scale = FrequencyAxisScale.Linear,
        )
        // Bin 100 is at 4306.6 Hz: column 21 covers 4200..4400 Hz on the linear axis.
        assertEquals(-12f, linear.levelAt(21, null, levels, 1f), 1f)
        assertTrue(map.width == 100)
    }

    @Test
    fun columnMapInterpolatesBetweenFrames() {
        val map = buildSpectrumColumnMap(
            width = 10,
            fftSize = 1024,
            sampleRate = 44_100,
            scale = FrequencyAxisScale.Logarithmic,
        )
        val previous = FloatArray(513) { -80f }
        val current = FloatArray(513) { -20f }
        val alphaLow = map.levelAt(3, previous, current, 0.25f)
        val alphaHigh = map.levelAt(3, previous, current, 0.75f)
        assertEquals(-65f, alphaLow, 0.1f)
        assertEquals(-35f, alphaHigh, 0.1f)
    }
}
