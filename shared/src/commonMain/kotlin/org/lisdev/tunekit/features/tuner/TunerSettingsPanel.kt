package org.lisdev.tunekit.features.tuner

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.lisdev.tunekit.core.music.Tuning
import org.lisdev.tunekit.core.music.TuningNote
import org.lisdev.tunekit.core.music.TuningPreset
import org.lisdev.tunekit.core.settings.TunerMode
import org.lisdev.tunekit.core.settings.TunerSettings
import org.lisdev.tunekit.ui.theme.AccentGreen
import org.lisdev.tunekit.ui.theme.DarkGray
import org.lisdev.tunekit.ui.theme.Gray
import org.lisdev.tunekit.ui.theme.White
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.tuner_a4
import tunekit.shared.generated.resources.tuner_a4_reference
import tunekit.shared.generated.resources.tuner_decrease
import tunekit.shared.generated.resources.tuner_increase
import tunekit.shared.generated.resources.tuner_mode_auto
import tunekit.shared.generated.resources.tuner_mode_chromatic
import tunekit.shared.generated.resources.tuner_sound
import tunekit.shared.generated.resources.tuner_status_in_tune
import tunekit.shared.generated.resources.tuner_status_silence
import tunekit.shared.generated.resources.tuner_status_tracking
import tunekit.shared.generated.resources.tuner_threshold
import tunekit.shared.generated.resources.tuner_threshold_max
import tunekit.shared.generated.resources.tuner_threshold_min
import tunekit.shared.generated.resources.tuner_threshold_value
import tunekit.shared.generated.resources.tuner_tuning
import tunekit.shared.generated.resources.tuner_tuning_bass_standard
import tunekit.shared.generated.resources.tuner_tuning_c_sharp_standard
import tunekit.shared.generated.resources.tuner_tuning_drop_d
import tunekit.shared.generated.resources.tuner_tuning_guitar_standard
import tunekit.shared.generated.resources.tuner_tuning_open_g
import tunekit.shared.generated.resources.tuner_tuning_ukulele
import tunekit.shared.generated.resources.unit_cents
import tunekit.shared.generated.resources.unit_hz
import kotlin.math.roundToInt

/**
 * Scrollable settings panel of the tuner shown below the target values
 * block: the mode selector comes first, then the sound toggle and the A4
 * calibration, then the tuning selector and finally the threshold
 * steppers. The panel scrolls vertically when the available space on a
 * particular screen or orientation is not enough.
 *
 * The panel is keyed by the slowly changing [TunerUiState] and the
 * [TunerTargetState] slice: the per-frame cents/frequency updates of the
 * measurement never re-execute it, they only refresh the scale above.
 *
 * @param state Current settings state (settings, tunings, overlays).
 * @param target Current target slice (status, target, tuning note index).
 * @param viewModel Tuner ViewModel receiving the actions; `null` in previews.
 * @param modifier Modifier for the panel root.
 */
@Composable
internal fun TunerSettingsPanel(
    state: TunerUiState,
    target: TunerTargetState,
    viewModel: TunerViewModel?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        ModeSelector(
            mode = state.settings.mode,
            onModeSelected = { mode -> viewModel?.setMode(mode) },
        )

        Spacer(Modifier.height(12.dp))

        SoundToggle(
            enabled = state.settings.soundOnHit,
            onToggle = { viewModel?.setSoundOnHit(it) },
        )

        A4Calibration(
            settings = state.settings,
            viewModel = viewModel,
        )

        Spacer(Modifier.height(16.dp))

        TuningSelector(
            state = state,
            target = target,
            viewModel = viewModel,
        )

        Spacer(Modifier.height(16.dp))

        ThresholdBlock(
            settings = state.settings,
            viewModel = viewModel,
        )

        Spacer(Modifier.height(12.dp))
    }
}

/**
 * Two-option selector of the target resolution mode with an underline on
 * the active option, matching the bottom navigation style.
 *
 * @param mode Currently selected mode.
 * @param onModeSelected Callback invoked when an option is tapped.
 */
@Composable
private fun ModeSelector(
    mode: TunerMode,
    onModeSelected: (TunerMode) -> Unit,
) {
    val chromaticLabel = stringResource(Res.string.tuner_mode_chromatic)
    val autoLabel = stringResource(Res.string.tuner_mode_auto)
    Row(Modifier.fillMaxWidth()) {
        ModeOption(
            label = chromaticLabel,
            selected = mode == TunerMode.Chromatic,
            modifier = Modifier.weight(1f),
            onClick = { onModeSelected(TunerMode.Chromatic) },
        )
        ModeOption(
            label = autoLabel,
            selected = mode == TunerMode.AutoByTuning,
            modifier = Modifier.weight(1f),
            onClick = { onModeSelected(TunerMode.AutoByTuning) },
        )
    }
}

/**
 * A single option of the mode selector.
 *
 * @param label Display label of the option.
 * @param selected Whether the option is active.
 * @param modifier Modifier for the option root.
 * @param onClick Callback invoked on tap.
 */
@Composable
private fun ModeOption(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = label,
            color = if (selected) White else Gray,
            style = MaterialTheme.typography.titleSmall,
        )
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier
                .width(36.dp)
                .height(2.dp)
                .background(if (selected) White else Color.Transparent),
        )
    }
}

/**
 * Sound-on-hit toggle row.
 *
 * @param enabled Whether the beep on hit is on.
 * @param onToggle Callback invoked when the switch changes.
 */
@Composable
private fun SoundToggle(
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val soundLabel = stringResource(Res.string.tuner_sound)
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = soundLabel,
            color = White,
            style = MaterialTheme.typography.titleSmall,
        )
        Spacer(Modifier.weight(1f))
        Switch(
            checked = enabled,
            onCheckedChange = onToggle,
        )
    }
}

/**
 * A4 reference calibration row: a label, the current value in hertz and
 * minus/plus step buttons.
 *
 * @param settings Current tuner settings.
 * @param viewModel Tuner ViewModel receiving the actions.
 */
@Composable
private fun A4Calibration(
    settings: TunerSettings,
    viewModel: TunerViewModel?,
) {
    val a4Label = stringResource(Res.string.tuner_a4)
    val a4Description = stringResource(Res.string.tuner_a4_reference)
    val decreaseLabel = stringResource(Res.string.tuner_decrease)
    val increaseLabel = stringResource(Res.string.tuner_increase)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = a4Label,
            color = White,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.semantics { contentDescription = a4Description },
        )
        Spacer(Modifier.weight(1f))
        StepButton(
            symbol = "−",
            description = decreaseLabel,
            enabled = settings.a4Reference > TunerSettings.A4_MIN,
            onClick = { viewModel?.decreaseA4() },
        )
        Text(
            text = "${settings.a4Reference.roundToInt()} " +
                stringResource(Res.string.unit_hz),
            color = White,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 72.dp),
        )
        StepButton(
            symbol = "+",
            description = increaseLabel,
            enabled = settings.a4Reference < TunerSettings.A4_MAX,
            onClick = { viewModel?.increaseA4() },
        )
    }
}

/**
 * Tuning selector row: shows the selected tuning and, when the automatic
 * mode is active, all notes of the tuning with the current target
 * highlighted, followed by the current note and status below. In the
 * chromatic mode the row is grayed out. Tapping the row opens the tuning
 * list overlay.
 *
 * @param state Current settings state.
 * @param target Current target slice of the measurement state.
 * @param viewModel Tuner ViewModel receiving the actions.
 */
@Composable
private fun TuningSelector(
    state: TunerUiState,
    target: TunerTargetState,
    viewModel: TunerViewModel?,
) {
    val settings = state.settings
    val active = settings.mode == TunerMode.AutoByTuning
    val tuningLabel = stringResource(Res.string.tuner_tuning)
    val labelColor = if (active) White else Gray
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { viewModel?.setTuningPickerVisible(true) }
            .padding(vertical = 8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = tuningLabel,
                color = labelColor,
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = state.selectedTuning?.let { tuningDisplayName(it) }.orEmpty(),
                color = labelColor,
                style = MaterialTheme.typography.titleSmall,
            )
        }
        if (active) {
            TuningNotesRow(
                tuning = state.selectedTuning,
                selectedIndex = target.tuningNoteIndex,
                inTune = target.status == TunerStatus.InTune,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
            )
            Text(
                text = tuningStatusText(target),
                color = if (target.status == TunerStatus.InTune) AccentGreen else Gray,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.End,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
            )
        }
    }
}

/**
 * Builds the "current tuning note · status" line shown under the tuning
 * name in the automatic mode.
 *
 * @param target Current target slice of the measurement state.
 * @return Formatted status text.
 */
@Composable
private fun tuningStatusText(target: TunerTargetState): String {
    val statusWord = stringResource(
        when (target.status) {
            TunerStatus.InTune -> Res.string.tuner_status_in_tune
            TunerStatus.Tracking -> Res.string.tuner_status_tracking
            TunerStatus.Silence -> Res.string.tuner_status_silence
        },
    )
    val targetText = target.targetNote
        ?: formatHertz(target.targetFrequency) + " " + stringResource(Res.string.unit_hz)
    return "$targetText · $statusWord"
}

/**
 * All notes of the selected tuning shown as a wrapping row of labels; the
 * entry the tuner is currently resolving against is highlighted in white,
 * and in green while the pitch is inside the hit threshold, while the
 * remaining notes stay gray. `null` tunings (none selected) render nothing.
 *
 * @param tuning Tuning whose notes are listed; `null` renders nothing.
 * @param selectedIndex Index of the current target within [tuning.notes].
 * @param inTune Whether the current pitch is inside the hit threshold.
 * @param modifier Modifier for the row root.
 */
@Composable
private fun TuningNotesRow(
    tuning: Tuning?,
    selectedIndex: Int?,
    inTune: Boolean,
    modifier: Modifier = Modifier,
) {
    if (tuning == null || tuning.notes.isEmpty()) return
    val unitHz = stringResource(Res.string.unit_hz)
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        tuning.notes.forEachIndexed { index, entry ->
            val selected = index == selectedIndex
            val color = when {
                selected && inTune -> AccentGreen
                selected -> White
                else -> Gray
            }
            Text(
                text = tuningNoteLabel(entry, unitHz),
                color = color,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/**
 * Hit threshold block: separate steppers for the lower (min) and upper
 * (max) bounds of the in-tune range in cents.
 *
 * @param settings Current tuner settings.
 * @param viewModel Tuner ViewModel receiving the actions.
 */
@Composable
private fun ThresholdBlock(
    settings: TunerSettings,
    viewModel: TunerViewModel?,
) {
    val thresholdLabel = stringResource(Res.string.tuner_threshold)
    val minLabel = stringResource(Res.string.tuner_threshold_min)
    val maxLabel = stringResource(Res.string.tuner_threshold_max)
    Column {
        Text(
            text = thresholdLabel,
            color = White,
            style = MaterialTheme.typography.titleSmall,
        )
        ThresholdRow(
            label = minLabel,
            value = settings.thresholdMinCents,
            onDecrease = { viewModel?.decreaseMinThreshold() },
            decreaseEnabled = settings.thresholdMinCents > -TunerSettings.THRESHOLD_LIMIT,
            onIncrease = { viewModel?.increaseMinThreshold() },
            increaseEnabled = settings.thresholdMinCents < settings.thresholdMaxCents,
            modifier = Modifier.padding(top = 8.dp),
        )
        ThresholdRow(
            label = maxLabel,
            value = settings.thresholdMaxCents,
            onDecrease = { viewModel?.decreaseMaxThreshold() },
            decreaseEnabled = settings.thresholdMaxCents > settings.thresholdMinCents,
            onIncrease = { viewModel?.increaseMaxThreshold() },
            increaseEnabled = settings.thresholdMaxCents < TunerSettings.THRESHOLD_LIMIT,
        )
    }
}

/**
 * A single threshold bound row: label, minus button, value and plus button.
 *
 * @param label Bound label (`Min` or `Max`).
 * @param value Current bound value in cents.
 * @param onDecrease Callback of the minus button.
 * @param decreaseEnabled Whether the bound can be decreased further.
 * @param onIncrease Callback of the plus button.
 * @param increaseEnabled Whether the bound can be increased further.
 * @param modifier Modifier for the row root.
 */
@Composable
private fun ThresholdRow(
    label: String,
    value: Float,
    onDecrease: () -> Unit,
    decreaseEnabled: Boolean,
    onIncrease: () -> Unit,
    increaseEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val decreaseLabel = stringResource(Res.string.tuner_decrease)
    val increaseLabel = stringResource(Res.string.tuner_increase)
    val unit = stringResource(Res.string.unit_cents)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = Gray,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.width(48.dp),
        )
        Spacer(Modifier.weight(1f))
        StepButton(
            symbol = "−",
            description = decreaseLabel,
            enabled = decreaseEnabled,
            onClick = onDecrease,
        )
        Text(
            text = stringResource(Res.string.tuner_threshold_value, formatCents(value), unit),
            color = White,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 64.dp),
        )
        StepButton(
            symbol = "+",
            description = increaseLabel,
            enabled = increaseEnabled,
            onClick = onIncrease,
        )
    }
}

/**
 * Squared step button used by the calibration and threshold steppers.
 *
 * @param symbol Symbol drawn inside the button, e.g. `+` or `−`.
 * @param description Accessibility description of the action.
 * @param enabled Whether the button reacts to taps.
 * @param modifier Modifier for the button root.
 * @param onClick Callback invoked on tap.
 */
@Composable
internal fun StepButton(
    symbol: String,
    description: String? = null,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val semantic = if (description != null) {
        Modifier.semantics { contentDescription = description }
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .size(32.dp)
            .then(semantic)
            .clip(RoundedCornerShape(4.dp))
            .background(DarkGray)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = symbol,
            color = if (enabled) White else Gray.copy(alpha = 0.5f),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

/**
 * Display name of a tuning: preset names come from string resources,
 * custom tunings use the user-defined name.
 *
 * @param tuning Tuning whose name is requested.
 * @return Localized display name.
 */
@Composable
internal fun tuningDisplayName(tuning: Tuning): String = tuning.preset?.let { stringResource(tuningPresetNameRes(it)) } ?: tuning.customName

/**
 * String resource of the display name of a tuning preset.
 *
 * @param preset Preset whose name is requested.
 * @return String resource reference.
 */
@Composable
internal fun tuningPresetNameRes(preset: TuningPreset): StringResource = when (preset) {
    TuningPreset.GUITAR_STANDARD -> Res.string.tuner_tuning_guitar_standard
    TuningPreset.C_SHARP_STANDARD -> Res.string.tuner_tuning_c_sharp_standard
    TuningPreset.DROP_D -> Res.string.tuner_tuning_drop_d
    TuningPreset.OPEN_G -> Res.string.tuner_tuning_open_g
    TuningPreset.BASS_STANDARD -> Res.string.tuner_tuning_bass_standard
    TuningPreset.UKULELE -> Res.string.tuner_tuning_ukulele
}

/**
 * Display label of a single tuning note: the note name for note-based
 * entries or the frequency for explicit-frequency entries.
 *
 * @param entry Tuning note whose label is requested.
 * @param unitHz Localized hertz unit suffix.
 * @return Display label of the entry.
 */
internal fun tuningNoteLabel(entry: TuningNote, unitHz: String): String = when (entry) {
    is TuningNote.ByNote -> entry.note.label
    is TuningNote.ByFrequency -> formatHertz(entry.frequency) + " " + unitHz
}
