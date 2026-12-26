package org.lisdev.tunekit.core.settings

import org.lisdev.tunekit.core.dsp.FrequencyWeighting
import org.lisdev.tunekit.core.dsp.TimeWeighting
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

/**
 * Tests of [NoiseMeterSettings] defaults, validation and sanitizing helpers.
 */
class NoiseMeterSettingsTest {

    @Test
    fun defaultsMatchSpecification() {
        val settings = NoiseMeterSettings()
        assertEquals(FrequencyWeighting.A, settings.weighting)
        assertEquals(TimeWeighting.Fast, settings.timeWeighting)
        assertEquals(60, settings.graphWindowSeconds)
        assertEquals(120f, settings.calibrationOffsetDb)
        assertFalse(settings.calibrated)
        assertEquals(94f, settings.lastCalibrationReferenceDb)
    }

    @Test
    fun graphWindowAcceptsOnlySupportedOptions() {
        val settings = NoiseMeterSettings()
        assertEquals(30, settings.withGraphWindowSeconds(30).graphWindowSeconds)
        assertEquals(120, settings.withGraphWindowSeconds(120).graphWindowSeconds)
        assertEquals(60, settings.withGraphWindowSeconds(42).graphWindowSeconds)
        assertFailsWith<IllegalArgumentException> { NoiseMeterSettings(graphWindowSeconds = 10) }
    }

    @Test
    fun calibrationOffsetIsClampedAndRounded() {
        val settings = NoiseMeterSettings()
        assertEquals(124.0f, settings.withCalibrationOffsetDb(124.03f).calibrationOffsetDb)
        assertEquals(80.0f, settings.withCalibrationOffsetDb(-5f).calibrationOffsetDb)
        assertEquals(160.0f, settings.withCalibrationOffsetDb(999f).calibrationOffsetDb)
        assertEquals(120.0f, settings.withCalibrationOffsetDb(Float.NaN).calibrationOffsetDb)
        assertFailsWith<IllegalArgumentException> { NoiseMeterSettings(calibrationOffsetDb = 10f) }
    }

    @Test
    fun calibrationReferenceIsClampedAndRounded() {
        val settings = NoiseMeterSettings()
        assertEquals(40.0f, settings.withLastCalibrationReferenceDb(-10f).lastCalibrationReferenceDb)
        assertEquals(140.0f, settings.withLastCalibrationReferenceDb(200f).lastCalibrationReferenceDb)
        assertEquals(114.0f, settings.withLastCalibrationReferenceDb(113.96f).lastCalibrationReferenceDb)
        assertEquals(94.0f, settings.withLastCalibrationReferenceDb(Float.NaN).lastCalibrationReferenceDb)
        assertFailsWith<IllegalArgumentException> { NoiseMeterSettings(lastCalibrationReferenceDb = 10f) }
    }
}
