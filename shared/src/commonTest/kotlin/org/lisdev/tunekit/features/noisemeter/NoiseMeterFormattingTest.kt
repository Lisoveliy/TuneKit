package org.lisdev.tunekit.features.noisemeter

import org.lisdev.tunekit.core.settings.NoiseMeterSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Tests for noise meter formatting, input filtering, range parsing and
 * meter scale mapping.
 */
class NoiseMeterFormattingTest {

    @Test
    fun formatsLevelsWithOneDecimalAndUnicodeMinus() {
        assertEquals("52.3", formatNoiseLevel(52.34f))
        assertEquals("0.0", formatNoiseLevel(0.04f))
        assertEquals("0.0", formatNoiseLevel(-0.04f))
        assertEquals("\u221212.3", formatNoiseLevel(-12.34f))
        assertEquals(NOISE_NO_VALUE, formatNoiseLevel(null))
        assertEquals(NOISE_NO_VALUE, formatNoiseLevel(Float.NaN))
    }

    @Test
    fun formatsIntegerTicks() {
        assertEquals("20", formatNoiseTick(20f))
        assertEquals("\u2212120", formatNoiseTick(-120f))
        assertEquals("0", formatNoiseTick(Float.NaN))
    }

    @Test
    fun filtersDecimalInputAndNormalizesComma() {
        assertEquals("94.5", filterNoiseDecimalInput("94,5"))
        assertEquals("124.0", filterNoiseDecimalInput("abc124.0xyz"))
        assertNull(filterNoiseDecimalInput("1.2.3"))
        assertEquals("12345678", filterNoiseDecimalInput("1234567890"))
    }

    @Test
    fun parsesDecimalInRange() {
        assertEquals(124.5f, parseNoiseDecimalInRange("124,5", 80f, 160f))
        assertEquals(94f, parseNoiseDecimalInRange(" 94 ", 40f, 140f))
        assertNull(parseNoiseDecimalInRange("", 80f, 160f))
        assertNull(parseNoiseDecimalInRange("abc", 80f, 160f))
        assertNull(parseNoiseDecimalInRange("79.9", 80f, 160f))
        assertNull(parseNoiseDecimalInRange("160.1", 80f, 160f))
        assertNull(parseNoiseDecimalInRange("NaN", 80f, 160f))
    }

    @Test
    fun mapsSplMeterFraction() {
        assertEquals(0f, splMeterFraction(null))
        assertEquals(0f, splMeterFraction(10f))
        assertEquals(0f, splMeterFraction(20f))
        assertEquals(0.5f, splMeterFraction(70f))
        assertEquals(1f, splMeterFraction(120f))
        assertEquals(1f, splMeterFraction(150f))
    }

    @Test
    fun mapsDbfsMeterFraction() {
        assertEquals(0f, dbfsMeterFraction(null))
        assertEquals(0f, dbfsMeterFraction(-130f))
        assertEquals(0.5f, dbfsMeterFraction(-60f))
        assertEquals(1f, dbfsMeterFraction(0f))
        assertEquals(1f, dbfsMeterFraction(6f))
    }

    @Test
    fun meterScaleTicksCoverKeyPoints() {
        assertEquals(listOf(20f, 40f, 60f, 80f, 100f, 120f), meterScaleTicks(20f, 120f))
        assertEquals(listOf(-120f, -90f, -60f, -30f, 0f), meterScaleTicks(-120f, 0f))
        assertEquals(listOf(10f, 50f), meterScaleTicks(10f, 50f))
    }

    @Test
    fun clampsGraphLevels() {
        assertEquals(20f, clampSplGraphLevel(5f))
        assertEquals(85f, clampSplGraphLevel(85f))
        assertEquals(120f, clampSplGraphLevel(150f))
        assertEquals(40f, clampSplGraphLevel(30f, minDb = 40f, maxDb = 120f))
        assertEquals(120f, clampSplGraphLevel(130f, minDb = 40f, maxDb = 120f))
        assertEquals(80f, NoiseMeterSettings.MIN_CALIBRATION_OFFSET_DB)
    }

    @Test
    fun graphLevelTicksEndAtTheFloor() {
        assertEquals(listOf(120f, 100f, 80f, 60f, 40f, 20f), graphLevelTicks(20f))
        assertEquals(listOf(120f, 100f, 80f, 60f, 40f, 25f), graphLevelTicks(25f))
        assertEquals(listOf(120f, 100f), graphLevelTicks(100f))
        assertEquals(listOf(120f, 100f, 80f, 60f, 40f, 20f), graphLevelTicks(5f))
    }
}
