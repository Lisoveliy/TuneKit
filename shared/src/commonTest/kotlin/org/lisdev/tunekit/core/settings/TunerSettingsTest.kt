package org.lisdev.tunekit.core.settings

import org.lisdev.tunekit.core.dsp.PitchAlgorithm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Tests for the tuner settings model and its stepping logic.
 */
class TunerSettingsTest {

    @Test
    fun defaults() {
        val settings = TunerSettings()
        assertEquals(TunerMode.Chromatic, settings.mode)
        assertEquals(440f, settings.a4Reference)
        assertEquals(-5f, settings.thresholdMinCents)
        assertEquals(5f, settings.thresholdMaxCents)
        assertEquals("guitar_standard", settings.selectedTuningId)
        assertFalse(settings.soundOnHit)
        assertEquals(PitchAlgorithm.Yin, settings.pitchAlgorithm)
    }

    @Test
    fun inTuneUsesAsymmetricThreshold() {
        val settings = TunerSettings(thresholdMinCents = -3f, thresholdMaxCents = 5f)
        assertTrue(settings.isInTune(-3f))
        assertTrue(settings.isInTune(5f))
        assertFalse(settings.isInTune(-3.01f))
        assertFalse(settings.isInTune(5.01f))
    }

    @Test
    fun a4StepperIsClamped() {
        var settings = TunerSettings(a4Reference = 440f)
        repeat(30) { settings = settings.increaseA4() }
        assertEquals(TunerSettings.A4_MAX, settings.a4Reference)
        repeat(100) { settings = settings.decreaseA4() }
        assertEquals(TunerSettings.A4_MIN, settings.a4Reference)
    }

    @Test
    fun minThresholdCannotCrossMax() {
        var settings = TunerSettings(thresholdMinCents = -1f, thresholdMaxCents = 1f)
        repeat(30) { settings = settings.increaseMinThreshold() }
        assertEquals(1f, settings.thresholdMinCents)
        repeat(5) { settings = settings.decreaseMaxThreshold() }
        assertEquals(1f, settings.thresholdMaxCents)
    }

    @Test
    fun maxThresholdCannotCrossMin() {
        var settings = TunerSettings(thresholdMinCents = -1f, thresholdMaxCents = 1f)
        repeat(30) { settings = settings.decreaseMaxThreshold() }
        assertEquals(-1f, settings.thresholdMaxCents)
        repeat(5) { settings = settings.increaseMinThreshold() }
        assertEquals(-1f, settings.thresholdMinCents)
    }

    @Test
    fun thresholdsRespectAbsoluteLimit() {
        var settings = TunerSettings(thresholdMinCents = -50f)
        settings = settings.decreaseMinThreshold()
        assertEquals(-TunerSettings.THRESHOLD_LIMIT, settings.thresholdMinCents)
        settings = TunerSettings(thresholdMaxCents = 50f)
        settings = settings.increaseMaxThreshold()
        assertEquals(TunerSettings.THRESHOLD_LIMIT, settings.thresholdMaxCents)
    }

    @Test
    fun invertedThresholdsAreRejected() {
        assertFailsWith<IllegalArgumentException> {
            TunerSettings(thresholdMinCents = 10f, thresholdMaxCents = -10f)
        }
    }

    @Test
    fun equalThresholdsAreAllowed() {
        val settings = TunerSettings(thresholdMinCents = 5f, thresholdMaxCents = 5f)

        assertTrue(settings.isInTune(5f))
        assertFalse(settings.isInTune(5.01f))
    }
}
