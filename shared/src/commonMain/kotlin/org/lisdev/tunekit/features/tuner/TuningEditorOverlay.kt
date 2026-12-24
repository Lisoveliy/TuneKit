package org.lisdev.tunekit.features.tuner

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.jetbrains.compose.resources.stringResource
import org.lisdev.tunekit.core.music.Note
import org.lisdev.tunekit.core.music.NoteName
import org.lisdev.tunekit.core.music.TUNING_NOTE_FREQUENCY_RANGE_HZ
import org.lisdev.tunekit.core.music.TUNING_NOTE_OCTAVE_RANGE
import org.lisdev.tunekit.core.music.TuningNote
import org.lisdev.tunekit.ui.components.TuneKitSquareButton
import org.lisdev.tunekit.ui.components.UnderlinedTab
import org.lisdev.tunekit.ui.notes.NoteLabeler
import org.lisdev.tunekit.ui.notes.rememberNoteLabeler
import org.lisdev.tunekit.ui.theme.DarkGray
import org.lisdev.tunekit.ui.theme.Gray
import org.lisdev.tunekit.ui.theme.White
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.symbol_close
import tunekit.shared.generated.resources.symbol_minus
import tunekit.shared.generated.resources.symbol_plus
import tunekit.shared.generated.resources.tuner_add_note
import tunekit.shared.generated.resources.tuner_cancel
import tunekit.shared.generated.resources.tuner_close
import tunekit.shared.generated.resources.tuner_delete_note
import tunekit.shared.generated.resources.tuner_delete_tuning
import tunekit.shared.generated.resources.tuner_edit_note
import tunekit.shared.generated.resources.tuner_edit_tuning
import tunekit.shared.generated.resources.tuner_frequency
import tunekit.shared.generated.resources.tuner_frequency_range_error
import tunekit.shared.generated.resources.tuner_new_tuning
import tunekit.shared.generated.resources.tuner_no_notes
import tunekit.shared.generated.resources.tuner_note
import tunekit.shared.generated.resources.tuner_octave
import tunekit.shared.generated.resources.tuner_ok
import tunekit.shared.generated.resources.tuner_save
import tunekit.shared.generated.resources.tuner_tuning_name
import tunekit.shared.generated.resources.unit_hz

/**
 * Full-screen overlay of the tuning editor: header with save/cancel, the
 * tuning name field, the list of notes with edit and delete actions, an
 * "Add note" button and, for existing tunings, a "Delete tuning" action.
 * Editing a note opens the entry picker overlay that allows specifying the
 * note either by pitch class or by an explicit frequency. The overlay is
 * rendered in a full-screen dialog window covering the whole application.
 *
 * @param editor Draft state of the tuning being edited.
 * @param onDismiss Callback invoked when the editor is closed.
 * @param onNameChange Callback invoked when the name field changes.
 * @param onAddNote Callback invoked with a new tuning note.
 * @param onReplaceNote Callback invoked with the index of a replaced note
 * and the new tuning note.
 * @param onRemoveNote Callback invoked with the index of a removed note.
 * @param onSave Callback invoked when the draft is saved.
 * @param onDeleteTuning Callback invoked with the identifier of the tuning
 * when the whole tuning is deleted.
 */
@Composable
internal fun TuningEditorOverlay(
    editor: TuningEditorState,
    onDismiss: () -> Unit,
    onNameChange: (String) -> Unit,
    onAddNote: (TuningNote) -> Unit,
    onReplaceNote: (Int, TuningNote) -> Unit,
    onRemoveNote: (Int) -> Unit,
    onSave: () -> Unit,
    onDeleteTuning: (String) -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        TuningEditorContent(
            editor = editor,
            onDismiss = onDismiss,
            onNameChange = onNameChange,
            onAddNote = onAddNote,
            onReplaceNote = onReplaceNote,
            onRemoveNote = onRemoveNote,
            onSave = onSave,
            onDeleteTuning = onDeleteTuning,
        )
    }
}

/**
 * The entry picker is opened in two situations: adding a new note and
 * editing an existing note.
 */
private sealed interface EntryPickerTarget {
    /** A new note is being added. */
    data object Add : EntryPickerTarget

    /** The note at the given index is being edited. */
    data class Edit(val index: Int, val current: TuningNote) : EntryPickerTarget
}

/** Saved picker key meaning that the picker is closed. */
private const val PICKER_NONE = -2

/** Saved picker key meaning that a new note is being added. */
private const val PICKER_ADD = -1

/**
 * Builds stable and unique LazyColumn keys for the editor notes.
 *
 * Notes are value objects without identifiers, so duplicate entries are
 * disambiguated by their occurrence index while the value part keeps the
 * surviving rows matched across insertions and removals.
 *
 * @param notes Current draft notes.
 * @return One key per note, in the same order.
 */
private fun tuningNoteKeys(notes: List<TuningNote>): List<String> {
    val occurrences = mutableMapOf<TuningNote, Int>()
    return notes.map { note ->
        val occurrence = occurrences.getOrDefault(note, 0)
        occurrences[note] = occurrence + 1
        "$note#$occurrence"
    }
}

/**
 * Content of the tuning editor overlay.
 *
 * @param editor Draft state of the tuning being edited.
 * @param onDismiss Callback invoked when the editor is closed.
 * @param onNameChange Callback invoked when the name field changes.
 * @param onAddNote Callback invoked with a new tuning note.
 * @param onReplaceNote Callback invoked with the index of a replaced note
 * and the new tuning note.
 * @param onRemoveNote Callback invoked with the index of a removed note.
 * @param onSave Callback invoked when the draft is saved.
 * @param onDeleteTuning Callback invoked with the identifier of the tuning
 * when the whole tuning is deleted.
 */
@Composable
internal fun TuningEditorContent(
    editor: TuningEditorState,
    onDismiss: () -> Unit,
    onNameChange: (String) -> Unit,
    onAddNote: (TuningNote) -> Unit,
    onReplaceNote: (Int, TuningNote) -> Unit,
    onRemoveNote: (Int) -> Unit,
    onSave: () -> Unit,
    onDeleteTuning: (String) -> Unit,
) {
    var pickerKey by rememberSaveable { mutableStateOf(PICKER_NONE) }

    val title = stringResource(
        if (editor.tuningId == null) Res.string.tuner_new_tuning else Res.string.tuner_edit_tuning,
    )
    val cancelLabel = stringResource(Res.string.tuner_cancel)
    val saveLabel = stringResource(Res.string.tuner_save)
    val nameLabel = stringResource(Res.string.tuner_tuning_name)
    val addNoteLabel = stringResource(Res.string.tuner_add_note)
    val deleteTuningLabel = stringResource(Res.string.tuner_delete_tuning)
    val noNotesLabel = stringResource(Res.string.tuner_no_notes)
    val unitHz = stringResource(Res.string.unit_hz)
    val noteLabels = rememberNoteLabeler()
    val canSave = editor.name.isNotBlank() && editor.notes.isNotEmpty()
    val noteKeys = remember(editor.notes) { tuningNoteKeys(editor.notes) }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .systemBarsPadding(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = cancelLabel,
                color = Gray,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier
                    .clickable(onClick = onDismiss)
                    .padding(8.dp),
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = saveLabel,
                color = if (canSave) White else Gray,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier
                    .clickable(enabled = canSave, onClick = onSave)
                    .padding(8.dp),
            )
        }
        Text(
            text = title,
            color = White,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = editor.name,
            onValueChange = onNameChange,
            label = { Text(nameLabel) },
            singleLine = true,
            colors = TextFieldDefaults.colors(
                focusedContainerColor = DarkGray,
                unfocusedContainerColor = DarkGray,
                focusedLabelColor = Gray,
                unfocusedLabelColor = Gray,
                focusedTextColor = White,
                unfocusedTextColor = White,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )

        LazyColumn(
            Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            if (editor.notes.isEmpty()) {
                item {
                    Text(
                        text = noNotesLabel,
                        color = Gray,
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp),
                    )
                }
            }
            itemsIndexed(editor.notes, key = { index, _ -> noteKeys[index] }) { index, entry ->
                EditorNoteRow(
                    label = tuningNoteLabel(entry, unitHz, noteLabels),
                    editDescription = stringResource(Res.string.tuner_edit_note),
                    deleteDescription = stringResource(Res.string.tuner_delete_note),
                    onEdit = { pickerKey = index },
                    onRemove = { onRemoveNote(index) },
                )
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (editor.tuningId != null) {
                Text(
                    text = deleteTuningLabel,
                    color = Gray,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .clickable(onClick = { onDeleteTuning(editor.tuningId) })
                        .padding(8.dp),
                )
                Spacer(Modifier.weight(1f))
            }
            Text(
                text = addNoteLabel,
                color = White,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier
                    .clickable(onClick = { pickerKey = PICKER_ADD })
                    .padding(8.dp),
            )
        }
    }

    val picker = when (pickerKey) {
        PICKER_NONE -> null

        PICKER_ADD -> EntryPickerTarget.Add

        else -> editor.notes.getOrNull(pickerKey)?.let { note ->
            EntryPickerTarget.Edit(pickerKey, note)
        }
    }
    picker?.let { target ->
        EntryPickerOverlay(
            target = target,
            onDismiss = { pickerKey = PICKER_NONE },
            onConfirm = { entry ->
                when (target) {
                    EntryPickerTarget.Add -> onAddNote(entry)
                    is EntryPickerTarget.Edit -> onReplaceNote(target.index, entry)
                }
                pickerKey = PICKER_NONE
            },
        )
    }
}

/**
 * A single note row of the editor: label on the left (tap to edit), delete
 * cross on the right.
 *
 * @param label Display label of the note.
 * @param editDescription Accessibility description of the edit action.
 * @param deleteDescription Accessibility description of the delete action.
 * @param onEdit Callback invoked when the row is tapped.
 * @param onRemove Callback invoked when the delete cross is tapped.
 */
@Composable
private fun EditorNoteRow(
    label: String,
    editDescription: String,
    deleteDescription: String,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
) {
    val closeSymbol = stringResource(Res.string.symbol_close)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onEdit)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = White,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = closeSymbol,
            color = Gray,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .semantics { contentDescription = deleteDescription }
                .clickable(onClick = onRemove)
                .padding(8.dp),
        )
    }
}

/**
 * Overlay picking a single tuning note: either a pitch class with an
 * octave or an explicit frequency in hertz. Confirming passes the built
 * entry to the editor.
 *
 * @param target Whether a note is added or an existing one edited.
 * @param onDismiss Callback invoked when the picker is closed.
 * @param onConfirm Callback invoked with the built tuning note.
 */
@Composable
private fun EntryPickerOverlay(
    target: EntryPickerTarget,
    onDismiss: () -> Unit,
    onConfirm: (TuningNote) -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        EntryPickerContent(
            target = target,
            onDismiss = onDismiss,
            onConfirm = onConfirm,
        )
    }
}

/**
 * Draft state of the entry picker.
 *
 * @property byFrequency Whether the entry is specified by frequency.
 * @property noteName Selected pitch class for note-based entry.
 * @property octave Selected octave for note-based entry.
 * @property frequencyText Current text of the frequency field.
 */
private data class EntryPickerState(
    val byFrequency: Boolean = false,
    val noteName: NoteName = NoteName.A,
    val octave: Int = 4,
    val frequencyText: String = "440",
) {

    /**
     * Parsed frequency of [frequencyText] within the detection range of the
     * tuner (see [TUNING_NOTE_FREQUENCY_RANGE_HZ]); `null` when invalid.
     */
    val frequency: Float?
        get() = parseFrequencyInput(frequencyText)
}

/** Saves the entry picker draft across configuration changes. */
private val EntryPickerStateSaver = listSaver<EntryPickerState, Any>(
    save = { state ->
        listOf(
            state.byFrequency,
            state.noteName.name,
            state.octave,
            state.frequencyText,
        )
    },
    restore = { values ->
        EntryPickerState(
            byFrequency = values[0] as Boolean,
            noteName = NoteName.entries.firstOrNull { it.name == values[1] } ?: NoteName.A,
            octave = values[2] as Int,
            frequencyText = values[3] as String,
        )
    },
)

/**
 * Initials the picker state from the edited target entry.
 *
 * @param target Target of the picker.
 * @return Initial picker draft.
 */
private fun initialPickerState(target: EntryPickerTarget): EntryPickerState = when (target) {
    EntryPickerTarget.Add -> EntryPickerState()

    is EntryPickerTarget.Edit -> when (val current = target.current) {
        is TuningNote.ByNote -> EntryPickerState(
            noteName = current.note.name,
            octave = current.note.octave,
        )

        is TuningNote.ByFrequency -> EntryPickerState(
            byFrequency = true,
            frequencyText = frequencyInputText(current.frequency),
        )
    }
}

/**
 * Content of the entry picker overlay.
 *
 * @param target Whether a note is added or an existing one edited.
 * @param onDismiss Callback invoked when the picker is closed.
 * @param onConfirm Callback invoked with the built tuning note.
 */
@Composable
private fun EntryPickerContent(
    target: EntryPickerTarget,
    onDismiss: () -> Unit,
    onConfirm: (TuningNote) -> Unit,
) {
    var state by rememberSaveable(target, stateSaver = EntryPickerStateSaver) {
        mutableStateOf(initialPickerState(target))
    }
    val noteLabels = rememberNoteLabeler()

    val title = stringResource(
        if (target is EntryPickerTarget.Edit) Res.string.tuner_edit_note else Res.string.tuner_add_note,
    )
    val closeLabel = stringResource(Res.string.tuner_close)
    val noteLabel = stringResource(Res.string.tuner_note)
    val frequencyLabel = stringResource(Res.string.tuner_frequency)
    val octaveLabel = stringResource(Res.string.tuner_octave)
    val okLabel = stringResource(Res.string.tuner_ok)
    val minusSymbol = stringResource(Res.string.symbol_minus)
    val plusSymbol = stringResource(Res.string.symbol_plus)
    val unitHz = stringResource(Res.string.unit_hz)
    val frequencyRangeError = stringResource(
        Res.string.tuner_frequency_range_error,
        formatHertz(TUNING_NOTE_FREQUENCY_RANGE_HZ.start),
        formatHertz(TUNING_NOTE_FREQUENCY_RANGE_HZ.endInclusive),
    )
    val showFrequencyError = state.byFrequency && state.frequencyText.isNotBlank() && state.frequency == null
    val confirmEnabled = !state.byFrequency || state.frequency != null

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .systemBarsPadding(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                color = White,
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = closeLabel,
                color = Gray,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier
                    .clickable(onClick = onDismiss)
                    .padding(8.dp),
            )
        }

        Row(
            Modifier
                .fillMaxWidth()
                .selectableGroup(),
        ) {
            UnderlinedTab(
                label = noteLabel,
                selected = !state.byFrequency,
                onClick = { state = state.copy(byFrequency = false) },
                modifier = Modifier.weight(1f),
            )
            UnderlinedTab(
                label = frequencyLabel,
                selected = state.byFrequency,
                onClick = { state = state.copy(byFrequency = true) },
                modifier = Modifier.weight(1f),
            )
        }

        if (state.byFrequency) {
            OutlinedTextField(
                value = state.frequencyText,
                onValueChange = { raw ->
                    val filtered = filterFrequencyInput(raw)
                    if (filtered != null) {
                        state = state.copy(frequencyText = filtered)
                    }
                },
                label = { Text(unitHz) },
                isError = showFrequencyError,
                supportingText = if (showFrequencyError) {
                    { Text(frequencyRangeError) }
                } else {
                    null
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = DarkGray,
                    unfocusedContainerColor = DarkGray,
                    focusedLabelColor = Gray,
                    unfocusedLabelColor = Gray,
                    focusedTextColor = White,
                    unfocusedTextColor = White,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        } else {
            NoteNameGrid(
                selected = state.noteName,
                onSelected = { name -> state = state.copy(noteName = name) },
                noteLabels = noteLabels,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )

            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = octaveLabel,
                    color = Gray,
                    style = MaterialTheme.typography.titleSmall,
                )
                Spacer(Modifier.weight(1f))
                TuneKitSquareButton(
                    symbol = minusSymbol,
                    enabled = state.octave > TUNING_NOTE_OCTAVE_RANGE.first,
                    onClick = { state = state.copy(octave = state.octave - 1) },
                )
                Text(
                    text = state.octave.toString(),
                    color = White,
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                TuneKitSquareButton(
                    symbol = plusSymbol,
                    enabled = state.octave < TUNING_NOTE_OCTAVE_RANGE.last,
                    onClick = { state = state.copy(octave = state.octave + 1) },
                )
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(Res.string.tuner_cancel),
                color = Gray,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier
                    .clickable(onClick = onDismiss)
                    .padding(8.dp),
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = okLabel,
                color = if (confirmEnabled) White else Gray,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier
                    .clickable(enabled = confirmEnabled) {
                        val entry = if (state.byFrequency) {
                            TuningNote.ByFrequency(state.frequency ?: return@clickable)
                        } else {
                            TuningNote.ByNote(Note(state.noteName, state.octave))
                        }
                        onConfirm(entry)
                    }
                    .padding(8.dp),
            )
        }
    }
}

/**
 * Grid of the twelve pitch classes in rows of four.
 *
 * @param selected Currently selected pitch class.
 * @param onSelected Callback invoked with a tapped pitch class.
 * @param noteLabels Formatter configured with the current note naming
 * convention and interface language.
 * @param modifier Modifier for the grid root.
 */
@Composable
private fun NoteNameGrid(
    selected: NoteName,
    onSelected: (NoteName) -> Unit,
    noteLabels: NoteLabeler,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        NoteName.entries.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { name ->
                    val highlight = name == selected
                    Box(
                        Modifier
                            .weight(1f)
                            .padding(2.dp),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(40.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(if (highlight) DarkGray else Color.Transparent)
                                .clickable(onClick = { onSelected(name) }),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = noteLabels.label(name),
                                color = if (highlight) White else Gray,
                                style = MaterialTheme.typography.titleSmall,
                            )
                        }
                    }
                }
            }
        }
    }
}
