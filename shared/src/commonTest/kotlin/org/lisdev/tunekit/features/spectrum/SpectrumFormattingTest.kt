package org.lisdev.tunekit.features.spectrum

import org.lisdev.tunekit.core.dsp.FrequencyAxisScale
import org.lisdev.tunekit.core.music.NoteNaming
import org.lisdev.tunekit.core.settings.SpectrumDbfsScale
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
    fun logarithmicDbfsScaleTicksAndPositions() {
        assertEquals(
            listOf(0f, -1f, -2f, -4f, -8f, -16f, -32f, -64f, -100f),
            dbGridLevels(-100f, SpectrumDbfsScale.Logarithmic),
        )
        // Ticks too close to the floor are omitted instead of overlapping it.
        assertEquals(
            listOf(0f, -1f, -2f, -4f, -8f, -16f, -40f),
            dbGridLevels(-40f, SpectrumDbfsScale.Logarithmic),
        )
        assertEquals(
            listOf(0f, -1f, -2f, -4f, -8f, -16f, -32f, -41f),
            dbGridLevels(-41f, SpectrumDbfsScale.Logarithmic),
        )
        // The logarithmic mapping expands the range near 0 dBFS and stays
        // monotonic from top to the floor.
        assertEquals(0f, dbfsPosition(0f, -100f, SpectrumDbfsScale.Logarithmic), 1e-6f)
        assertEquals(1f, dbfsPosition(-100f, -100f, SpectrumDbfsScale.Logarithmic), 1e-6f)
        val nearFullScale = dbfsPosition(-6f, -100f, SpectrumDbfsScale.Logarithmic)
        val linear = dbfsPosition(-6f, -100f, SpectrumDbfsScale.Linear)
        assertTrue(nearFullScale > linear, "Log scale must expand the top range")
        val quarter = dbfsPosition(-25f, -100f, SpectrumDbfsScale.Logarithmic)
        val threeQuarters = dbfsPosition(-75f, -100f, SpectrumDbfsScale.Logarithmic)
        assertTrue(nearFullScale < quarter && quarter < threeQuarters && threeQuarters < 1f)
    }

    @Test
    fun timeGridAgesMatchHistoryDuration() {
        assertEquals(listOf(1, 2, 3, 4, 5), timeGridAges(5))
        assertEquals(listOf(2, 4, 6, 8, 10), timeGridAges(10))
        assertEquals(listOf(5, 10, 15, 20, 25, 30), timeGridAges(30))
        assertEquals(listOf(1, 2), timeGridAges(2))
        assertEquals(listOf(15, 30, 45, 60), timeGridAges(60))
        assertTrue(timeGridAges(7).first() > 0)
        assertTrue(timeGridAges(7).last() == 7)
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
    fun nearestNoteFollowsNamingConventionAndLanguage() {
        assertEquals("Ля4", formatNoteLabel(440f, 440f, NoteNaming.Solfeggio, "ru"))
        assertEquals("До#4", formatNoteLabel(277.18f, 440f, NoteNaming.Solfeggio, "ru"))
        assertEquals("La4", formatNoteLabel(440f, 440f, NoteNaming.Solfeggio, "en"))
        assertEquals("A4", formatNoteLabel(440f, 440f, NoteNaming.Letter, "ru"))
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

    /** Narrow log-axis columns below 1 kHz follow an interpolated slope, not blocks. */
    @Test
    fun columnMapInterpolatesBetweenNeighboringBins() {
        val map = buildSpectrumColumnMap(
            width = 400,
            fftSize = 1024,
            sampleRate = 44_100,
            scale = FrequencyAxisScale.Logarithmic,
        )
        val levels = FloatArray(513) { -100f }
        levels[1] = -100f
        levels[2] = -20f
        levels[3] = -100f
        val intermediate = (0 until 400)
            .map { map.levelAt(it, null, levels, 1f) }
            .filter { it > -95f && it < -25f }
        assertTrue(intermediate.size > 2, "Expected a smooth ramp across bins, got $intermediate")
        assertTrue(intermediate.any { it > -80f && it < -40f })
    }

    /** Quantized waterfall columns use the same smooth bin interpolation. */
    @Test
    fun columnMapQuantizedLevelsAreInterpolated() {
        val map = buildSpectrumColumnMap(
            width = 400,
            fftSize = 1024,
            sampleRate = 44_100,
            scale = FrequencyAxisScale.Logarithmic,
        )
        val low = org.lisdev.tunekit.core.dsp.quantizeDbfs(-100f).toByte()
        val high = org.lisdev.tunekit.core.dsp.quantizeDbfs(-20f).toByte()
        val levelsQ = ByteArray(513) { low }
        levelsQ[1] = low
        levelsQ[2] = high
        levelsQ[3] = low
        val intermediate = (0 until 400)
            .map { map.maxQuantizedLevel(it, levelsQ) }
            .filter { it > (low.toInt() and 0xFF) + 4 && it < (high.toInt() and 0xFF) - 4 }
        assertTrue(intermediate.size > 2, "Expected smooth quantized map columns")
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
