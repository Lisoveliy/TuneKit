package org.lisdev.tunekit.core.settings

import org.lisdev.tunekit.core.dsp.Waveform
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Tests of the persisted generator settings codec: round trip, defaults for
 * missing/broken content, unknown waveform fallbacks and sanitizing.
 */
class GeneratorPersistedCodecTest {

    @Test
    fun settingsSurviveRoundTrip() {
        val settings = GeneratorSettings(
            frequencyHz = 1234.5f,
            waveform = Waveform.Triangle,
            stepHz = 100f,
        )

        val decoded = GeneratorPersistedCodec.decode(GeneratorPersistedCodec.encode(settings))

        assertEquals(settings, decoded)
    }

    @Test
    fun corruptedDocumentDecodesToNull() {
        assertNull(GeneratorPersistedCodec.decode("{not a json"))
        assertNull(GeneratorPersistedCodec.decode("[]"))
        assertNull(GeneratorPersistedCodec.decode("""{"settings": 42}"""))
    }

    @Test
    fun emptyDocumentUsesDefaults() {
        assertEquals(GeneratorSettings(), GeneratorPersistedCodec.decode("{}"))
        assertEquals(GeneratorSettings(), GeneratorPersistedCodec.decode("""{"settings":null}"""))
    }

    @Test
    fun unknownWaveformAndInvalidStepFallBackToDefaults() {
        val decoded = GeneratorPersistedCodec.decode(
            """{"settings":{"waveform":"Bogus","stepHz":5}}""",
        )

        assertEquals(Waveform.Sine, decoded?.waveform)
        assertEquals(1f, decoded?.stepHz)
    }

    @Test
    fun frequencyIsClampedOnDecode() {
        assertEquals(20f, GeneratorPersistedCodec.decode("""{"settings":{"frequencyHz":-999.0}}""")?.frequencyHz)
        assertEquals(20_000f, GeneratorPersistedCodec.decode("""{"settings":{"frequencyHz":999999.0}}""")?.frequencyHz)
        assertEquals(440f, GeneratorPersistedCodec.decode("""{"settings":{"frequencyHz":1e999}}""")?.frequencyHz)
    }

    @Test
    fun malformedFieldFallsBackWithoutInvalidatingNeighbours() {
        val decoded = GeneratorPersistedCodec.decode(
            """{"settings":{"frequencyHz":"oops","waveform":"Saw","stepHz":100}}""",
        )

        assertEquals(440f, decoded?.frequencyHz)
        assertEquals(Waveform.Saw, decoded?.waveform)
        assertEquals(100f, decoded?.stepHz)
    }

    @Test
    fun allStepsSurviveRoundTrip() {
        for (stepHz in GeneratorSettings.STEP_OPTIONS) {
            val settings = GeneratorSettings(stepHz = stepHz)
            assertEquals(
                stepHz,
                GeneratorPersistedCodec.decode(GeneratorPersistedCodec.encode(settings))?.stepHz,
            )
        }
    }

    @Test
    fun legacyIntegerStepDecodesToFloatStep() {
        assertEquals(1f, GeneratorPersistedCodec.decode("""{"settings":{"stepHz":1}}""")?.stepHz)
        assertEquals(10f, GeneratorPersistedCodec.decode("""{"settings":{"stepHz":10}}""")?.stepHz)
        assertEquals(1_000f, GeneratorPersistedCodec.decode("""{"settings":{"stepHz":1000}}""")?.stepHz)
    }

    @Test
    fun allWaveformsSurviveRoundTrip() {
        for (waveform in Waveform.entries) {
            val settings = GeneratorSettings(waveform = waveform)
            assertEquals(
                waveform,
                GeneratorPersistedCodec.decode(GeneratorPersistedCodec.encode(settings))?.waveform,
            )
        }
    }
}
