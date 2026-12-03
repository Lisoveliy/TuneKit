package org.lisdev.tunekit.features.tuner

import org.lisdev.tunekit.core.music.Tuning
import org.lisdev.tunekit.core.music.TuningNote
import org.lisdev.tunekit.core.music.TuningPreset
import org.lisdev.tunekit.core.music.nearestInTuning
import org.lisdev.tunekit.core.music.noteFrequency
import org.lisdev.tunekit.core.settings.TunerMode
import org.lisdev.tunekit.core.settings.TunerSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Tests for the pure target resolution: mode selection, tuning fallback,
 * status and the tuning index used by the UI.
 */
class TunerTargetResolverTest {

    private val guitar = Tuning.ofPreset(TuningPreset.GUITAR_STANDARD)

    @Test
    fun chromaticModeTargetsTheNearestNote() {
        val resolved = resolveTunerTarget(
            frequencyHz = 440f,
            settings = TunerSettings(mode = TunerMode.Chromatic),
            tuning = guitar,
        )

        assertEquals("A4", resolved.target.note?.label)
        assertNull(resolved.tuningNoteIndex)
        assertEquals(TunerStatus.InTune, resolved.status)
    }

    @Test
    fun automaticModeTargetsTheTuningEntry() {
        val resolved = resolveTunerTarget(
            frequencyHz = 110f,
            settings = TunerSettings(mode = TunerMode.AutoByTuning),
            tuning = guitar,
        )

        assertEquals("A2", resolved.target.note?.label)
        assertEquals(1, resolved.tuningNoteIndex)
        assertEquals(TunerStatus.InTune, resolved.status)
    }

    @Test
    fun missingTuningFallsBackToChromatic() {
        val resolved = resolveTunerTarget(
            frequencyHz = 440f,
            settings = TunerSettings(mode = TunerMode.AutoByTuning),
            tuning = null,
        )

        assertEquals("A4", resolved.target.note?.label)
        assertNull(resolved.tuningNoteIndex)
    }

    @Test
    fun emptyTuningFallsBackToChromatic() {
        val empty = Tuning(id = "empty", notes = emptyList())
        val resolved = resolveTunerTarget(
            frequencyHz = 440f,
            settings = TunerSettings(mode = TunerMode.AutoByTuning),
            tuning = empty,
        )

        assertEquals("A4", resolved.target.note?.label)
        assertNull(resolved.tuningNoteIndex)
    }

    @Test
    fun statusFollowsTheAsymmetricThreshold() {
        val settings = TunerSettings(
            mode = TunerMode.Chromatic,
            thresholdMinCents = -5f,
            thresholdMaxCents = 5f,
        )

        assertEquals(TunerStatus.InTune, resolveTunerTarget(440f, settings, null).status)
        assertEquals(TunerStatus.InTune, resolveTunerTarget(441.27f, settings, null).status)
        assertEquals(TunerStatus.Tracking, resolveTunerTarget(442f, settings, null).status)
    }

    @Test
    fun tuningIndexMatchesTheResolvedTarget() {
        val tunings = Tuning.presets() + Tuning(
            id = "frequencies",
            notes = listOf(
                TuningNote.ByFrequency(100f),
                TuningNote.ByFrequency(200f),
            ),
        )
        val frequencies = listOf(61.74f, 82.41f, 110f, 146.83f, 196f, 246.94f, 329.63f, 440f, 1000f)

        for (tuning in tunings) {
            for (frequency in frequencies) {
                val resolved = resolveTunerTarget(
                    frequencyHz = frequency,
                    settings = TunerSettings(mode = TunerMode.AutoByTuning),
                    tuning = tuning,
                )
                val index = assertNotNull(resolved.tuningNoteIndex)
                val nearest = assertNotNull(nearestInTuning(frequency, TunerSettings.DEFAULT_A4, tuning))
                val entryFrequency = when (val entry = tuning.notes[index]) {
                    is TuningNote.ByNote -> noteFrequency(entry.note, TunerSettings.DEFAULT_A4)
                    is TuningNote.ByFrequency -> entry.frequency
                }

                assertEquals(entryFrequency, resolved.target.frequency)
                assertEquals(nearest.frequency, resolved.target.frequency)
            }
        }
    }

    @Test
    fun explicitFrequencyEntryResolvesToItsIndex() {
        val tuning = Tuning(
            id = "frequencies",
            notes = listOf(
                TuningNote.ByFrequency(100f),
                TuningNote.ByFrequency(200f),
            ),
        )
        val resolved = resolveTunerTarget(
            frequencyHz = 190f,
            settings = TunerSettings(mode = TunerMode.AutoByTuning),
            tuning = tuning,
        )

        assertEquals(1, resolved.tuningNoteIndex)
        assertEquals(200f, resolved.target.frequency)
        assertNull(resolved.target.note)
    }
}
