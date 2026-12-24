package org.lisdev.tunekit.features.tuner

import org.lisdev.tunekit.core.music.Tuning
import org.lisdev.tunekit.core.music.TuningNote
import org.lisdev.tunekit.core.music.TuningPreset
import org.lisdev.tunekit.core.settings.TunerSettings

/**
 * Returns a draft with the name field replaced.
 *
 * @param name New value of the name field.
 */
internal fun TuningEditorState.withName(name: String): TuningEditorState = copy(name = name)

/**
 * Returns a draft with [entry] appended to the notes.
 *
 * @param entry Tuning note to append.
 */
internal fun TuningEditorState.withAddedNote(entry: TuningNote): TuningEditorState = copy(notes = notes + entry)

/**
 * Returns a draft without the note at [index]; out-of-range indexes are
 * ignored.
 *
 * @param index Position of the note to remove.
 */
internal fun TuningEditorState.withRemovedNote(index: Int): TuningEditorState {
    if (index !in notes.indices) return this
    return copy(notes = notes.filterIndexed { position, _ -> position != index })
}

/**
 * Returns a draft with the note at [index] replaced; out-of-range indexes
 * are ignored.
 *
 * @param index Position of the note to replace.
 * @param entry New tuning note.
 */
internal fun TuningEditorState.withReplacedNote(index: Int, entry: TuningNote): TuningEditorState {
    if (index !in notes.indices) return this
    return copy(notes = notes.mapIndexed { position, note -> if (position == index) entry else note })
}

/**
 * Validates the draft and converts it into a saved tuning.
 *
 * The draft is discarded (returns `null`) when the editor is hidden, the
 * trimmed name is empty, the note list is empty or the draft tries to
 * overwrite a built-in preset identifier.
 *
 * @param newId Generates the identifier assigned to a newly created
 * tuning; an existing draft keeps its identifier and never calls it.
 * @return Saved tuning or `null` when the draft is not saveable.
 */
internal fun TuningEditorState.toTuning(newId: () -> String): Tuning? {
    if (!visible) return null
    val trimmedName = name.trim()
    if (trimmedName.isEmpty() || notes.isEmpty()) return null
    val id = tuningId ?: newId()
    if (TuningPreset.fromId(id) != null) return null
    return Tuning(
        id = id,
        customName = trimmedName,
        notes = notes,
    )
}

/**
 * Stores a saved custom tuning: replaces the existing entry or appends a
 * new one, selects it and closes the editor. Built-in presets cannot be
 * overwritten: a preset identifier leaves the state unchanged.
 *
 * @param saved Tuning produced from the editor draft.
 */
internal fun TunerUiState.withSavedTuning(saved: Tuning): TunerUiState {
    if (hasPresetId(saved.id)) return this
    val tunings = if (tunings.any { it.id == saved.id }) {
        tunings.map { if (it.id == saved.id) saved else it }
    } else {
        tunings + saved
    }
    return copy(
        tunings = tunings,
        settings = settings.copy(selectedTuningId = saved.id),
        editor = TuningEditorState(),
    )
}

/**
 * Removes a custom tuning and closes the editor. When the deleted tuning
 * was selected, the selection falls back to the guitar standard preset.
 * Built-in presets cannot be deleted: a preset identifier leaves the state
 * unchanged.
 *
 * @param tuningId Identifier of the tuning to delete.
 */
internal fun TunerUiState.withDeletedTuning(tuningId: String): TunerUiState {
    if (hasPresetId(tuningId)) return this
    val settings = if (settings.selectedTuningId == tuningId) {
        settings.copy(selectedTuningId = TuningPreset.GUITAR_STANDARD.id)
    } else {
        settings
    }
    return copy(
        tunings = tunings.filterNot { it.id == tuningId },
        settings = settings,
        editor = TuningEditorState(),
    )
}

/**
 * Whether [tuningId] identifies a built-in preset, either by its stable
 * preset identifier or by an entry marked as a preset in the current list.
 */
private fun TunerUiState.hasPresetId(tuningId: String): Boolean =
    TuningPreset.fromId(tuningId) != null || tunings.any { it.id == tuningId && it.isPreset }

/**
 * Restores the factory state of the tool: default settings, preset tunings
 * only (custom tunings are deleted) and closed overlays. The microphone
 * permission status is not a setting and is kept as is.
 */
internal fun TunerUiState.withResetToDefaults(): TunerUiState = copy(
    settings = TunerSettings(),
    tunings = Tuning.presets(),
    tuningPickerVisible = false,
    editor = TuningEditorState(),
)
