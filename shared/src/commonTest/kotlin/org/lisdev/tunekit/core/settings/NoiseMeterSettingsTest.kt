package org.lisdev.tunekit.core.settings

import org.lisdev.tunekit.core.audio.AudioSourcePreference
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
        assertEquals(AudioSourcePreference.Auto, settings.audioSource)
        assertEquals(60, settings.graphWindowSeconds)
        assertEquals(20f, settings.graphFloorDb)
        assertEquals(120f, settings.calibrationOffsetDb)
        assertFalse(settings.calibrated)
        assertEquals(94f, settings.lastCalibrationReferenceDb)
    }

    @Test
    fun graphWindowIsClampedToSliderRange() {
        val settings = NoiseMeterSettings()
        assertEquals(30, settings.withGraphWindowSeconds(30).graphWindowSeconds)
        assertEquals(42, settings.withGraphWindowSeconds(42).graphWindowSeconds)
        assertEquals(120, settings.withGraphWindowSeconds(120).graphWindowSeconds)
        assertEquals(5, settings.withGraphWindowSeconds(-10).graphWindowSeconds)
        assertEquals(120, settings.withGraphWindowSeconds(500).graphWindowSeconds)
        assertFailsWith<IllegalArgumentException> { NoiseMeterSettings(graphWindowSeconds = 4) }
        assertFailsWith<IllegalArgumentException> { NoiseMeterSettings(graphWindowSeconds = 121) }
    }

    @Test
    fun graphFloorIsClampedSnappedAndValidated() {
        val settings = NoiseMeterSettings()
        assertEquals(35.0f, settings.withGraphFloorDb(37.3f).graphFloorDb)
        assertEquals(25.0f, settings.withGraphFloorDb(22.6f).graphFloorDb)
        assertEquals(20.0f, settings.withGraphFloorDb(-5f).graphFloorDb)
        assertEquals(100.0f, settings.withGraphFloorDb(999f).graphFloorDb)
        assertEquals(20.0f, settings.withGraphFloorDb(Float.NaN).graphFloorDb)
        assertFailsWith<IllegalArgumentException> { NoiseMeterSettings(graphFloorDb = 10f) }
        assertFailsWith<IllegalArgumentException> { NoiseMeterSettings(graphFloorDb = 105f) }
        assertFailsWith<IllegalArgumentException> { NoiseMeterSettings(graphFloorDb = Float.NaN) }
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
