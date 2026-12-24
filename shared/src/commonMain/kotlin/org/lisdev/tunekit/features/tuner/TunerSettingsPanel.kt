package org.lisdev.tunekit.features.tuner

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource
import org.lisdev.tunekit.core.music.Note
import org.lisdev.tunekit.core.music.NoteName
import org.lisdev.tunekit.core.music.Tuning
import org.lisdev.tunekit.core.music.TuningNote
import org.lisdev.tunekit.core.music.TuningPreset
import org.lisdev.tunekit.core.settings.TunerMode
import org.lisdev.tunekit.core.settings.TunerSettings
import org.lisdev.tunekit.ui.components.UnderlinedTab
import org.lisdev.tunekit.ui.notes.NoteLabeler
import org.lisdev.tunekit.ui.notes.rememberNoteLabeler
import org.lisdev.tunekit.ui.theme.AccentGreen
import org.lisdev.tunekit.ui.theme.DarkGray
import org.lisdev.tunekit.ui.theme.Gray
import org.lisdev.tunekit.ui.theme.White
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.ic_tuning_fork
import tunekit.shared.generated.resources.symbol_minus
import tunekit.shared.generated.resources.symbol_plus
import tunekit.shared.generated.resources.tuner_a4_reference
import tunekit.shared.generated.resources.tuner_decrease
import tunekit.shared.generated.resources.tuner_increase
import tunekit.shared.generated.resources.tuner_mode_auto
import tunekit.shared.generated.resources.tuner_mode_chromatic
import tunekit.shared.generated.resources.tuner_sound
import tunekit.shared.generated.resources.tuner_status_in_tune
import tunekit.shared.generated.resources.tuner_status_line
import tunekit.shared.generated.resources.tuner_status_silence
import tunekit.shared.generated.resources.tuner_status_tracking
import tunekit.shared.generated.resources.tuner_threshold
import tunekit.shared.generated.resources.tuner_threshold_max
import tunekit.shared.generated.resources.tuner_threshold_min
import tunekit.shared.generated.resources.tuner_threshold_value
import tunekit.shared.generated.resources.tuner_tuning
import tunekit.shared.generated.resources.tuner_tuning_bass_standard
import tunekit.shared.generated.resources.tuner_tuning_c_sharp_standard
import tunekit.shared.generated.resources.tuner_tuning_drop_a
import tunekit.shared.generated.resources.tuner_tuning_drop_b
import tunekit.shared.generated.resources.tuner_tuning_drop_d
import tunekit.shared.generated.resources.tuner_tuning_guitar_standard
import tunekit.shared.generated.resources.tuner_tuning_open_g
import tunekit.shared.generated.resources.tuner_tuning_seven_string_standard
import tunekit.shared.generated.resources.tuner_tuning_ukulele
import tunekit.shared.generated.resources.unit_cents
import tunekit.shared.generated.resources.unit_hz
import kotlin.math.roundToInt

/**
 * Bounds of the hit threshold whose steppers are shown in the settings
 * panel.
 */
internal enum class ThresholdBound {
    /** Lower (minimum) bound of the in-tune range. */
    Min,

    /** Upper (maximum) bound of the in-tune range. */
    Max,
}

/** Shared fixed width of the stepper value field, keeping +/- buttons aligned with the A4 row. */
private val StepperValueWidth = 72.dp

/**
 * Scrollable settings panel of the tuner shown below the target values
 * block: the mode selector comes first, then the sound toggle and the A4
 * calibration, then the tuning selector and finally the threshold
 * steppers. The pitch detection algorithm lives in the global settings
 * screen. The panel scrolls vertically when the available space on a
 * particular screen or orientation is not enough.
 *
 * The panel is keyed by the slowly changing [TunerUiState] and the
 * [TunerTargetState] slice: the per-frame cents/frequency updates of the
 * measurement never re-execute it, they only refresh the scale above.
 *
 * @param state Current settings state (settings, tunings, overlays).
 * @param target Current target slice (status, target, tuning note index).
 * @param onModeSelected Callback invoked with the selected resolution mode.
 * @param onSoundChanged Callback invoked with the new beep-on-hit state.
 * @param onA4Step Callback invoked with the A4 reference step: `+1` to
 * increase, `-1` to decrease.
 * @param onThresholdStep Callback invoked with a threshold bound and its
 * step: `+1` to increase, `-1` to decrease.
 * @param onOpenPicker Callback invoked when the tuning selector is tapped.
 * @param modifier Modifier for the panel root.
 * @param onContentHeightChanged Callback reporting the full natural height of
 * the settings content in pixels, including the part clipped by the scroll
 * viewport; used by the tuner screen to decide whether all settings fit on
 * a portrait screen.
 */
@Composable
internal fun TunerSettingsPanel(
    state: TunerUiState,
    target: TunerTargetState,
    onModeSelected: (TunerMode) -> Unit,
    onSoundChanged: (Boolean) -> Unit,
    onA4Step: (Int) -> Unit,
    onThresholdStep: (ThresholdBound, Int) -> Unit,
    onOpenPicker: () -> Unit,
    modifier: Modifier = Modifier,
    onContentHeightChanged: (Int) -> Unit = {},
) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { onContentHeightChanged(it.height) }
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            ModeSelector(
                mode = state.settings.mode,
                onModeSelected = onModeSelected,
            )

            Spacer(Modifier.height(12.dp))

            SoundToggle(
                enabled = state.settings.soundOnHit,
                onToggle = onSoundChanged,
            )

            A4Calibration(
                settings = state.settings,
                onStep = onA4Step,
            )

            Spacer(Modifier.height(16.dp))

            TuningSelector(
                state = state,
                target = target,
                onOpenPicker = onOpenPicker,
            )

            Spacer(Modifier.height(16.dp))

            ThresholdBlock(
                settings = state.settings,
                onStep = onThresholdStep,
            )

            Spacer(Modifier.height(12.dp))
        }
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
    Row(
        Modifier
            .fillMaxWidth()
            .selectableGroup(),
    ) {
        UnderlinedTab(
            label = chromaticLabel,
            selected = mode == TunerMode.Chromatic,
            onClick = { onModeSelected(TunerMode.Chromatic) },
            modifier = Modifier.weight(1f),
        )
        UnderlinedTab(
            label = autoLabel,
            selected = mode == TunerMode.AutoByTuning,
            onClick = { onModeSelected(TunerMode.AutoByTuning) },
            modifier = Modifier.weight(1f),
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
        Modifier
            .fillMaxWidth()
            .toggleable(
                value = enabled,
                role = Role.Switch,
                onValueChange = onToggle,
            ),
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
            onCheckedChange = null,
        )
    }
}

/**
 * A4 reference calibration row: a label, the current value in hertz and
 * minus/plus step buttons.
 *
 * @param settings Current tuner settings.
 * @param onStep Callback invoked with the A4 reference step: `+1` to
 * increase, `-1` to decrease.
 */
@Composable
private fun A4Calibration(
    settings: TunerSettings,
    onStep: (Int) -> Unit,
) {
    val noteLabels = rememberNoteLabeler()
    val a4Label = noteLabels.label(Note(NoteName.A, 4))
    val a4Description = stringResource(Res.string.tuner_a4_reference)
    val decreaseLabel = stringResource(Res.string.tuner_decrease)
    val increaseLabel = stringResource(Res.string.tuner_increase)
    val minusSymbol = stringResource(Res.string.symbol_minus)
    val plusSymbol = stringResource(Res.string.symbol_plus)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.semantics { contentDescription = a4Description },
        ) {
            Icon(
                imageVector = vectorResource(Res.drawable.ic_tuning_fork),
                contentDescription = null,
                tint = White,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = a4Label,
                color = White,
                style = MaterialTheme.typography.titleSmall,
            )
        }
        Spacer(Modifier.weight(1f))
        StepButton(
            symbol = minusSymbol,
            description = decreaseLabel,
            enabled = settings.a4Reference > TunerSettings.A4_MIN,
            onClick = { onStep(-1) },
        )
        Text(
            text = "${settings.a4Reference.roundToInt()} " +
                stringResource(Res.string.unit_hz),
            color = White,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(StepperValueWidth),
        )
        StepButton(
            symbol = plusSymbol,
            description = increaseLabel,
            enabled = settings.a4Reference < TunerSettings.A4_MAX,
            onClick = { onStep(1) },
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
 * @param onOpenPicker Callback invoked when the row is tapped.
 */
@Composable
private fun TuningSelector(
    state: TunerUiState,
    target: TunerTargetState,
    onOpenPicker: () -> Unit,
) {
    val settings = state.settings
    val active = settings.mode == TunerMode.AutoByTuning
    val tuningLabel = stringResource(Res.string.tuner_tuning)
    val labelColor = if (active) White else Gray
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenPicker)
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
            val inTune = target.isInTuneLit
            TuningNotesRow(
                tuning = state.selectedTuning,
                selectedIndex = target.tuningNoteIndex,
                inTune = inTune,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
            )
            Text(
                text = tuningStatusText(target),
                color = if (inTune) AccentGreen else Gray,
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
    val noteLabels = rememberNoteLabeler()
    val targetText = target.targetNote?.let { noteLabels.label(it) }
        ?: formatHertz(target.targetFrequency) + " " + stringResource(Res.string.unit_hz)
    return stringResource(Res.string.tuner_status_line, targetText, statusWord)
}

/**
 * All notes of the selected tuning shown as a wrapping row of labels; the
 * entry the tuner is currently resolving against is highlighted in white,
 * and in green while the In-Tune highlight is lit (including the latched
 * state), while the remaining notes stay gray. `null` tunings render
 * nothing.
 *
 * @param tuning Tuning whose notes are listed; `null` renders nothing.
 * @param selectedIndex Index of the current target within [tuning.notes].
 * @param inTune Whether the selected note should be lit as In-Tune,
 * including the latched highlight after the signal stops.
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
    val noteLabels = rememberNoteLabeler()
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
                text = tuningNoteLabel(entry, unitHz, noteLabels),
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
 * @param onStep Callback invoked with a threshold bound and its step: `+1`
 * to increase, `-1` to decrease.
 */
@Composable
private fun ThresholdBlock(
    settings: TunerSettings,
    onStep: (ThresholdBound, Int) -> Unit,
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
            onDecrease = { onStep(ThresholdBound.Min, -1) },
            decreaseEnabled = settings.thresholdMinCents > -TunerSettings.THRESHOLD_LIMIT,
            onIncrease = { onStep(ThresholdBound.Min, 1) },
            increaseEnabled = settings.thresholdMinCents < settings.thresholdMaxCents,
            modifier = Modifier.padding(top = 8.dp),
        )
        ThresholdRow(
            label = maxLabel,
            value = settings.thresholdMaxCents,
            onDecrease = { onStep(ThresholdBound.Max, -1) },
            decreaseEnabled = settings.thresholdMaxCents > settings.thresholdMinCents,
            onIncrease = { onStep(ThresholdBound.Max, 1) },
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
    val minusSymbol = stringResource(Res.string.symbol_minus)
    val plusSymbol = stringResource(Res.string.symbol_plus)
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
            symbol = minusSymbol,
            description = decreaseLabel,
            enabled = decreaseEnabled,
            onClick = onDecrease,
        )
        Text(
            text = stringResource(Res.string.tuner_threshold_value, formatCents(value), unit),
            color = White,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(StepperValueWidth),
        )
        StepButton(
            symbol = plusSymbol,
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
            .size(40.dp)
            .then(semantic)
            .clip(CircleShape)
            .background(DarkGray)
            .border(2.dp, if (enabled) Gray else DarkGray, CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = symbol,
            color = if (enabled) White else Gray.copy(alpha = 0.5f),
            style = MaterialTheme.typography.titleMedium,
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
    TuningPreset.DROP_A -> Res.string.tuner_tuning_drop_a
    TuningPreset.DROP_B -> Res.string.tuner_tuning_drop_b
    TuningPreset.SEVEN_STRING_STANDARD -> Res.string.tuner_tuning_seven_string_standard
    TuningPreset.BASS_STANDARD -> Res.string.tuner_tuning_bass_standard
    TuningPreset.UKULELE -> Res.string.tuner_tuning_ukulele
}

/**
 * Display label of a single tuning note: the note name in the active naming
 * convention for note-based entries or the frequency for explicit-frequency
 * entries.
 *
 * @param entry Tuning note whose label is requested.
 * @param unitHz Localized hertz unit suffix.
 * @param noteLabels Formatter configured with the current note naming
 * convention and interface language.
 * @return Display label of the entry.
 */
internal fun tuningNoteLabel(
    entry: TuningNote,
    unitHz: String,
    noteLabels: NoteLabeler,
): String = when (entry) {
    is TuningNote.ByNote -> noteLabels.label(entry.note)
    is TuningNote.ByFrequency -> formatHertz(entry.frequency) + " " + unitHz
}
