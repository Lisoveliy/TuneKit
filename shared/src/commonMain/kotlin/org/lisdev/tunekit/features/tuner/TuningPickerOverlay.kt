package org.lisdev.tunekit.features.tuner

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.jetbrains.compose.resources.stringResource
import org.lisdev.tunekit.core.music.Tuning
import org.lisdev.tunekit.ui.notes.rememberNoteLabeler
import org.lisdev.tunekit.ui.theme.DarkGray
import org.lisdev.tunekit.ui.theme.Gray
import org.lisdev.tunekit.ui.theme.White
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.symbol_separator
import tunekit.shared.generated.resources.tuner_add_tuning
import tunekit.shared.generated.resources.tuner_close
import tunekit.shared.generated.resources.tuner_edit
import tunekit.shared.generated.resources.tuner_tunings
import tunekit.shared.generated.resources.unit_hz

/**
 * Full-screen overlay listing all available tunings: presets followed by
 * custom ones. Tapping a row selects the tuning, custom rows additionally
 * expose an edit action, and the "Add tuning" button sits at the bottom of
 * the list. The overlay is rendered in a full-screen dialog window, so it
 * covers the whole application including the bottom navigation.
 *
 * @param state Current tuner state.
 * @param onDismiss Callback invoked when the overlay is dismissed.
 * @param onSelect Callback invoked with the identifier of a tapped tuning.
 * @param onEdit Callback invoked with the identifier of a custom tuning to edit.
 * @param onAdd Callback invoked when adding a new tuning is requested.
 */
@Composable
internal fun TuningPickerOverlay(
    state: TunerUiState,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
    onEdit: (String) -> Unit,
    onAdd: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        TuningPickerContent(
            state = state,
            onDismiss = onDismiss,
            onSelect = onSelect,
            onEdit = onEdit,
            onAdd = onAdd,
        )
    }
}

/**
 * Builds stable and unique LazyColumn keys for the tuning list.
 *
 * Custom tuning identifiers are normally unique, but a restored document
 * may contain duplicates or collide with a preset. Compose rejects repeated
 * lazy keys, so duplicates are disambiguated by their occurrence index while
 * keeping the identifier part for normal rows.
 *
 * @param tunings Tunings in display order.
 * @return One key per tuning, in the same order.
 */
private fun tuningKeys(tunings: List<Tuning>): List<String> {
    val occurrences = mutableMapOf<String, Int>()
    return tunings.map { tuning ->
        val occurrence = occurrences.getOrDefault(tuning.id, 0)
        occurrences[tuning.id] = occurrence + 1
        "${tuning.id}#$occurrence"
    }
}

/**
 * Content of the tuning list overlay.
 *
 * @param state Current tuner state.
 * @param onDismiss Callback invoked when the overlay is dismissed.
 * @param onSelect Callback invoked with the identifier of a tapped tuning.
 * @param onEdit Callback invoked with the identifier of a custom tuning to edit.
 * @param onAdd Callback invoked when adding a new tuning is requested.
 */
@Composable
internal fun TuningPickerContent(
    state: TunerUiState,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
    onEdit: (String) -> Unit,
    onAdd: () -> Unit,
) {
    val title = stringResource(Res.string.tuner_tunings)
    val closeLabel = stringResource(Res.string.tuner_close)
    val addLabel = stringResource(Res.string.tuner_add_tuning)
    val editLabel = stringResource(Res.string.tuner_edit)
    val unitHz = stringResource(Res.string.unit_hz)
    val keys = remember(state.tunings) { tuningKeys(state.tunings) }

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

        LazyColumn(
            Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            itemsIndexed(state.tunings, key = { index, _ -> keys[index] }) { _, tuning ->
                TuningRow(
                    tuning = tuning,
                    selected = tuning.id == state.settings.selectedTuningId,
                    editLabel = editLabel,
                    unitHz = unitHz,
                    onSelect = { onSelect(tuning.id) },
                    onEdit = if (tuning.isPreset) {
                        null
                    } else {
                        { onEdit(tuning.id) }
                    },
                )
            }
        }

        Box(
            Modifier
                .fillMaxWidth()
                .padding(16.dp),
        ) {
            Text(
                text = addLabel,
                color = White,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier
                    .align(Alignment.Center)
                    .clickable(onClick = onAdd)
                    .padding(8.dp),
            )
        }
    }
}

/**
 * A single row of the tuning list: the tuning name with a summary of its
 * notes below; selected tuning is highlighted white.
 *
 * @param tuning Tuning represented by this row.
 * @param selected Whether the tuning is the currently selected one.
 * @param editLabel Localized edit label for custom tunings.
 * @param unitHz Localized hertz unit suffix.
 * @param onSelect Callback invoked when the row is tapped.
 * @param onEdit Edit callback; `null` hides the edit action (presets).
 */
@Composable
private fun TuningRow(
    tuning: Tuning,
    selected: Boolean,
    editLabel: String,
    unitHz: String,
    onSelect: () -> Unit,
    onEdit: (() -> Unit)?,
) {
    val separator = stringResource(Res.string.symbol_separator)
    val noteLabels = rememberNoteLabeler()
    val summary = tuning.notes.joinToString(" $separator ") { tuningNoteLabel(it, unitHz, noteLabels) }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = tuningDisplayName(tuning),
                color = if (selected) White else Gray,
                style = MaterialTheme.typography.titleSmall,
            )
            if (summary.isNotEmpty()) {
                Text(
                    text = summary,
                    color = DarkGray,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (onEdit != null) {
            Text(
                text = editLabel,
                color = Gray,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier
                    .clickable(onClick = onEdit)
                    .padding(8.dp),
            )
        }
    }
}
