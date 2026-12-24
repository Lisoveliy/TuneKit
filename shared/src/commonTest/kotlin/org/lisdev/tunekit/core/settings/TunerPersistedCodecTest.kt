package org.lisdev.tunekit.core.settings

import org.lisdev.tunekit.core.dsp.PitchAlgorithm
import org.lisdev.tunekit.core.music.Note
import org.lisdev.tunekit.core.music.NoteName
import org.lisdev.tunekit.core.music.Tuning
import org.lisdev.tunekit.core.music.TuningNote
import org.lisdev.tunekit.core.music.TuningPreset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests of the persisted tuner state codec: domain models must survive an
 * encode/decode round trip, while corrupted or unknown content must decode
 * to defaults or to `null` instead of crashing the tool.
 */
class TunerPersistedCodecTest {

    @Test
    fun settingsSurviveRoundTrip() {
        val settings = TunerSettings(
            mode = TunerMode.AutoByTuning,
            soundOnHit = true,
            thresholdMinCents = -8f,
            thresholdMaxCents = 12f,
            selectedTuningId = "custom-abc",
            pitchAlgorithm = PitchAlgorithm.Fft,
        )
        val customTunings = listOf(tuning("custom-abc", "My tuning"))

        val decoded = TunerPersistedCodec.decode(TunerPersistedCodec.encode(settings, customTunings))

        assertEquals(PersistedTunerState(settings, customTunings), decoded)
    }

    @Test
    fun customTuningsSurviveRoundTrip() {
        val customTuning = tuning(
            id = "custom-xyz",
            name = "Drop C-ish",
            notes = listOf(
                TuningNote.ByNote(Note(NoteName.C, 2)),
                TuningNote.ByFrequency(110.5f),
            ),
        )

        val decoded = tuningsOf(customTuning)

        assertEquals(listOf(customTuning), decoded)
    }

    @Test
    fun corruptedDocumentDecodesToNull() {
        assertNull(TunerPersistedCodec.decode("{not a json"))
        assertNull(TunerPersistedCodec.decode("[]"))
    }

    @Test
    fun emptyDocumentUsesDefaults() {
        val decoded = TunerPersistedCodec.decode("{}")

        assertEquals(PersistedTunerState(TunerSettings(), emptyList()), decoded)
    }

    @Test
    fun unknownModeFallsBackToChromatic() {
        val decoded = TunerPersistedCodec.decode("""{"settings":{"mode":"Bogus"}}""")

        assertEquals(TunerMode.Chromatic, decoded?.settings?.mode)
    }

    @Test
    fun unknownAlgorithmFallsBackToYin() {
        val decoded = TunerPersistedCodec.decode("""{"settings":{"pitchAlgorithm":"Bogus"}}""")

        assertEquals(PitchAlgorithm.Yin, decoded?.settings?.pitchAlgorithm)
    }

    @Test
    fun unknownSelectedTuningFallsBackToGuitarStandard() {
        val decoded = TunerPersistedCodec.decode(
            """{"settings":{"selectedTuningId":"custom-gone"}}""",
        )

        assertEquals(TuningPreset.GUITAR_STANDARD.id, decoded?.settings?.selectedTuningId)
    }

    @Test
    fun outOfRangeThresholdsAreClampedAndLegacyA4IsIgnored() {
        val decoded = TunerPersistedCodec.decode(
            """{"settings":{"a4Reference":777.0,"thresholdMinCents":-100.0,"thresholdMaxCents":200.0}}""",
        )?.settings

        assertEquals(-50f, decoded?.thresholdMinCents)
        assertEquals(50f, decoded?.thresholdMaxCents)
    }

    @Test
    fun invalidTuningEntriesAreDropped() {
        val customTuning = tuning(
            id = "custom-bad",
            name = "Broken",
            notes = listOf(
                TuningNote.ByFrequency(-4f),
                TuningNote.ByNote(Note(NoteName.C, 12)),
            ),
        )

        val decoded = tuningsOf(customTuning)

        assertTrue(decoded.single().notes.isEmpty())
    }

    @Test
    fun selectedTuningIdMayReferenceCustomTuning() {
        val customTuning = tuning("custom-keep", "Kept")
        val settings = TunerSettings(selectedTuningId = "custom-keep")

        val decoded = TunerPersistedCodec.decode(TunerPersistedCodec.encode(settings, listOf(customTuning)))

        assertEquals("custom-keep", decoded?.settings?.selectedTuningId)
    }

    @Test
    fun nonFiniteNumbersFallBackToDefaults() {
        val decoded = TunerPersistedCodec.decode(
            """
            {"settings":{
              "mode":"AutoByTuning","soundOnHit":true,
              "thresholdMinCents":-1e999,"thresholdMaxCents":1e999
            }}
            """.trimIndent(),
        )?.settings

        // Only the broken fields fall back; the intact neighbours survive.
        assertEquals(TunerMode.AutoByTuning, decoded?.mode)
        assertEquals(true, decoded?.soundOnHit)
        assertEquals(TunerSettings.DEFAULT_THRESHOLD_MIN, decoded?.thresholdMinCents)
        assertEquals(TunerSettings.DEFAULT_THRESHOLD_MAX, decoded?.thresholdMaxCents)
    }

    @Test
    fun legacyA4ReferenceIsExtractedFromTunerDocument() {
        val raw = """{"settings":{"a4Reference":432.0,"thresholdMinCents":-8.0}}"""

        assertEquals(432f, TunerPersistedCodec.decodeLegacyA4Reference(raw))
    }

    @Test
    fun legacyA4ReferenceExtractionClampsAndHandlesMissingField() {
        assertEquals(
            466f,
            TunerPersistedCodec.decodeLegacyA4Reference("""{"settings":{"a4Reference":777.0}}"""),
        )
        assertEquals(
            A4Reference.DEFAULT_HZ,
            TunerPersistedCodec.decodeLegacyA4Reference("""{"settings":{"a4Reference":1e999}}"""),
        )
        assertNull(TunerPersistedCodec.decodeLegacyA4Reference("""{"settings":{"mode":"Chromatic"}}"""))
        assertNull(TunerPersistedCodec.decodeLegacyA4Reference("{not a json"))
    }

    @Test
    fun invertedThresholdsAreNormalizedOnDecode() {
        val decoded = TunerPersistedCodec.decode(
            """{"settings":{"thresholdMinCents":10.0,"thresholdMaxCents":-10.0}}""",
        )?.settings

        assertEquals(-10f, decoded?.thresholdMinCents)
        assertEquals(10f, decoded?.thresholdMaxCents)
    }

    @Test
    fun explicitNullSectionsKeepDefaults() {
        val decoded = TunerPersistedCodec.decode("""{"settings":null,"customTunings":null}""")

        assertEquals(PersistedTunerState(TunerSettings(), emptyList()), decoded)
    }

    @Test
    fun wrongTypeFieldCoercesToDefault() {
        val decoded = TunerPersistedCodec.decode("""{"settings":{"soundOnHit":"yes"}}""")

        assertEquals(false, decoded?.settings?.soundOnHit)
    }

    @Test
    fun brokenTuningArrayFailsDecode() {
        val decoded = TunerPersistedCodec.decode(
            """{"settings":{"a4Reference":432.0},"customTunings":"not-an-array"}""",
        )

        assertNull(decoded)
    }

    @Test
    fun brokenSettingsElementFailsDecode() {
        val decoded = TunerPersistedCodec.decode("""{"settings":"not-an-object"}""")

        assertNull(decoded)
    }

    @Test
    fun frequencyOutsideDetectionRangeIsDropped() {
        val raw = """{"customTunings":[{"id":"custom-x","name":"X","notes":[{"frequencyHz":21000.0}]}]}"""

        val decoded = TunerPersistedCodec.decode(raw)

        assertTrue(decoded?.customTunings!!.single().notes.isEmpty())
    }

    @Test
    fun customTuningWithPresetIdentifierIsDropped() {
        val raw = """{"customTunings":[{"id":"guitar_standard","name":"Hijack","notes":[{"semitone":40}]}]}"""

        val decoded = TunerPersistedCodec.decode(raw)

        assertTrue(decoded?.customTunings?.isEmpty() == true)
    }

    /** Encodes and decodes the given custom tuning alone. */
    private fun tuningsOf(vararg customTunings: Tuning): List<Tuning> {
        val decoded = TunerPersistedCodec.decode(
            TunerPersistedCodec.encode(TunerSettings(), customTunings.toList()),
        )
        return decoded?.customTunings ?: emptyList()
    }

    /** Builds a custom tuning with the given id, name and notes. */
    private fun tuning(
        id: String,
        name: String,
        notes: List<TuningNote> = listOf(TuningNote.ByNote(Note(NoteName.E, 2))),
    ): Tuning = Tuning(id = id, customName = name, notes = notes)
}
