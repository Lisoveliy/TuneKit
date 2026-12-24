package org.lisdev.tunekit.features.tuner

import org.lisdev.tunekit.core.audio.MicrophonePermissionStatus
import org.lisdev.tunekit.core.music.Note
import org.lisdev.tunekit.core.music.NoteName
import org.lisdev.tunekit.core.music.Tuning
import org.lisdev.tunekit.core.music.TuningNote
import org.lisdev.tunekit.core.music.TuningPreset
import org.lisdev.tunekit.core.settings.TunerMode
import org.lisdev.tunekit.core.settings.TunerSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Tests for the pure editor and library mutations used by the tuner state
 * holder.
 */
class TunerStateMutationsTest {

    private val draftNotes = listOf(
        TuningNote.ByNote(Note(NoteName.D, 2)),
        TuningNote.ByNote(Note(NoteName.A, 2)),
    )

    @Test
    fun saveTrimsTheNameAndKeepsTheEditedIdentifier() {
        val draft = TuningEditorState(
            visible = true,
            tuningId = "custom-existing",
            name = "  Drop D  ",
            notes = draftNotes,
        )

        var idRequests = 0
        val saved = assertNotNull(
            draft.toTuning {
                idRequests += 1
                "custom-new"
            },
        )
        assertEquals("custom-existing", saved.id)
        assertEquals("Drop D", saved.customName)
        assertEquals(draftNotes, saved.notes)
        assertNull(saved.preset)
        assertEquals(0, idRequests)
    }

    @Test
    fun newDraftUsesTheGeneratedIdentifier() {
        val draft = TuningEditorState(visible = true, name = "Open D", notes = draftNotes)

        assertEquals("custom-new", assertNotNull(draft.toTuning { "custom-new" }).id)
    }

    @Test
    fun invalidDraftsAreDiscardedWithoutGeneratingAnIdentifier() {
        var idRequests = 0
        val newId = {
            idRequests += 1
            "id"
        }

        assertNull(TuningEditorState(visible = false, name = "Name", notes = draftNotes).toTuning(newId))
        assertNull(TuningEditorState(visible = true, name = "   ", notes = draftNotes).toTuning(newId))
        assertNull(TuningEditorState(visible = true, name = "Name", notes = emptyList()).toTuning(newId))
        assertEquals(0, idRequests)
    }

    @Test
    fun presetDraftIsDiscarded() {
        val draft = TuningEditorState(
            visible = true,
            tuningId = TuningPreset.GUITAR_STANDARD.id,
            name = "Override",
            notes = draftNotes,
        )
        var idRequests = 0

        assertNull(
            draft.toTuning {
                idRequests += 1
                "custom-new"
            },
        )
        assertEquals(0, idRequests)
    }

    @Test
    fun noteMutationsIgnoreOutOfRangeIndexes() {
        val draft = TuningEditorState(visible = true, notes = draftNotes)
        val replacement = TuningNote.ByFrequency(123f)

        assertEquals(draft, draft.withReplacedNote(-1, replacement))
        assertEquals(draft, draft.withReplacedNote(2, replacement))
        assertEquals(draft, draft.withRemovedNote(2))

        val replaced = draft.withReplacedNote(1, replacement)
        assertEquals(replacement, replaced.notes[1])
        assertEquals(listOf(draftNotes[0]), draft.withRemovedNote(1).notes)

        val appended = draft.withAddedNote(replacement)
        assertEquals(3, appended.notes.size)
        assertEquals(replacement, appended.notes.last())
    }

    @Test
    fun savedTuningIsSelectedAndClosesTheEditor() {
        val state = TunerUiState(
            tuningPickerVisible = true,
            editor = TuningEditorState(visible = true, name = "Draft"),
        )
        val saved = Tuning(id = "custom-1", customName = "Custom", notes = draftNotes)

        val updated = state.withSavedTuning(saved)

        assertEquals(state.tunings + saved, updated.tunings)
        assertEquals("custom-1", updated.settings.selectedTuningId)
        assertEquals(TuningEditorState(), updated.editor)
    }

    @Test
    fun savingAnExistingTuningReplacesIt() {
        val existing = Tuning(id = "custom-1", customName = "Old", notes = draftNotes)
        val state = TunerUiState(tunings = Tuning.presets() + existing)
        val replacement = existing.copy(customName = "New")

        val updated = state.withSavedTuning(replacement)

        assertEquals(state.tunings.size, updated.tunings.size)
        assertSame(replacement, updated.tunings.first { it.id == existing.id })
    }

    @Test
    fun savingAPresetIsIgnored() {
        val state = TunerUiState(
            editor = TuningEditorState(
                visible = true,
                tuningId = TuningPreset.GUITAR_STANDARD.id,
                name = "Override",
                notes = draftNotes,
            ),
        )
        val replacement = Tuning(
            id = TuningPreset.GUITAR_STANDARD.id,
            customName = "Override",
            notes = draftNotes,
        )

        val updated = state.withSavedTuning(replacement)

        assertEquals(state, updated)
        assertEquals(Tuning.presets(), updated.tunings)
    }

    @Test
    fun deletingAPresetIsIgnored() {
        val state = TunerUiState(
            settings = TunerSettings(selectedTuningId = TuningPreset.GUITAR_STANDARD.id),
            tunings = Tuning.presets(),
            editor = TuningEditorState(visible = true),
        )

        val updated = state.withDeletedTuning(TuningPreset.GUITAR_STANDARD.id)

        assertEquals(state, updated)
        assertTrue(updated.tunings.any { it.id == TuningPreset.GUITAR_STANDARD.id && it.isPreset })
    }

    @Test
    fun deletingTheSelectedTuningFallsBackToGuitarStandard() {
        val custom = Tuning(id = "custom-1", customName = "Custom", notes = draftNotes)
        val state = TunerUiState(
            settings = TunerSettings(selectedTuningId = custom.id),
            tunings = Tuning.presets() + custom,
            editor = TuningEditorState(visible = true),
        )

        val updated = state.withDeletedTuning(custom.id)

        assertEquals(TuningPreset.GUITAR_STANDARD.id, updated.settings.selectedTuningId)
        assertTrue(updated.tunings.none { it.id == custom.id })
        assertEquals(TuningEditorState(), updated.editor)
    }

    @Test
    fun deletingAnotherTuningKeepsTheSelection() {
        val custom = Tuning(id = "custom-1", customName = "Custom", notes = draftNotes)
        val missing = Tuning(id = "custom-2", customName = "Missing", notes = draftNotes)
        val state = TunerUiState(
            settings = TunerSettings(selectedTuningId = custom.id),
            tunings = Tuning.presets() + custom + missing,
        )

        val updated = state.withDeletedTuning(missing.id)

        assertEquals(custom.id, updated.settings.selectedTuningId)
        assertTrue(updated.tunings.none { it.id == missing.id })
    }

    @Test
    fun resetRestoresDefaultsButKeepsThePermissionStatus() {
        val custom = Tuning(id = "custom-1", customName = "Custom", notes = draftNotes)
        val state = TunerUiState(
            settings = TunerSettings(mode = TunerMode.AutoByTuning, selectedTuningId = custom.id),
            tunings = Tuning.presets() + custom,
            tuningPickerVisible = true,
            editor = TuningEditorState(visible = true),
            microphonePermission = MicrophonePermissionStatus.Denied,
        )

        val reset = state.withResetToDefaults()

        assertEquals(TunerSettings(), reset.settings)
        assertEquals(Tuning.presets(), reset.tunings)
        assertEquals(false, reset.tuningPickerVisible)
        assertEquals(TuningEditorState(), reset.editor)
        assertEquals(MicrophonePermissionStatus.Denied, reset.microphonePermission)
    }
}
