package org.lisdev.tunekit.core.settings

import org.lisdev.tunekit.core.dsp.Waveform
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Tests for the generator settings domain model: defaults, clamping,
 * rounding and range validation.
 */
class GeneratorSettingsTest {

    @Test
    fun defaultsMatchTheSpecification() {
        val settings = GeneratorSettings()

        assertEquals(440f, settings.frequencyHz)
        assertEquals(Waveform.Sine, settings.waveform)
        assertEquals(1f, settings.stepHz)
        assertEquals(listOf(0.1f, 1f, 10f, 100f, 1_000f), GeneratorSettings.STEP_OPTIONS)
        assertEquals(0.1f, GeneratorSettings(stepHz = 0.1f).stepHz)
    }

    @Test
    fun withFrequencyHzClampsToRangeAndRoundsToTenth() {
        assertEquals(20f, GeneratorSettings().withFrequencyHz(5f).frequencyHz)
        assertEquals(20_000f, GeneratorSettings().withFrequencyHz(50_000f).frequencyHz)
        assertEquals(440.1f, GeneratorSettings().withFrequencyHz(440.06f).frequencyHz)
        assertEquals(440f, GeneratorSettings().withFrequencyHz(440.04f).frequencyHz)
        assertEquals(440f, GeneratorSettings().withFrequencyHz(Float.NaN).frequencyHz)
    }

    @Test
    fun frequencyOutsideSupportedRangeIsRejectedAtConstruction() {
        assertFailsWith<IllegalArgumentException> { GeneratorSettings(frequencyHz = 19.9f) }
        assertFailsWith<IllegalArgumentException> { GeneratorSettings(frequencyHz = 20_000.1f) }
        assertFailsWith<IllegalArgumentException> { GeneratorSettings(frequencyHz = Float.NaN) }
        assertFailsWith<IllegalArgumentException> { GeneratorSettings(frequencyHz = Float.POSITIVE_INFINITY) }
    }

    @Test
    fun stepOutsideSupportedOptionsIsRejectedAtConstruction() {
        assertFailsWith<IllegalArgumentException> { GeneratorSettings(stepHz = 5f) }
        assertFailsWith<IllegalArgumentException> { GeneratorSettings(stepHz = 0f) }
        assertFailsWith<IllegalArgumentException> { GeneratorSettings(stepHz = 0.2f) }
        assertFailsWith<IllegalArgumentException> { GeneratorSettings(stepHz = 2_000f) }
        assertFailsWith<IllegalArgumentException> { GeneratorSettings(stepHz = Float.NaN) }
    }
}
