package org.lisdev.tunekit.features.generator

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource
import org.lisdev.tunekit.core.dsp.Waveform
import org.lisdev.tunekit.core.music.Note
import org.lisdev.tunekit.core.music.NoteName
import org.lisdev.tunekit.core.music.noteFrequency
import org.lisdev.tunekit.core.music.noteFromSemitone
import org.lisdev.tunekit.core.settings.GeneratorSettings
import org.lisdev.tunekit.ui.components.ScreenActivityEffect
import org.lisdev.tunekit.ui.components.UnderlinedTab
import org.lisdev.tunekit.ui.notes.rememberNoteLabeler
import org.lisdev.tunekit.ui.theme.AccentGreen
import org.lisdev.tunekit.ui.theme.Black
import org.lisdev.tunekit.ui.theme.DarkGray
import org.lisdev.tunekit.ui.theme.Gray
import org.lisdev.tunekit.ui.theme.TuneKitTheme
import org.lisdev.tunekit.ui.theme.White
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.ic_arrow_left
import tunekit.shared.generated.resources.ic_arrow_right
import tunekit.shared.generated.resources.ic_wave_saw
import tunekit.shared.generated.resources.ic_wave_sine
import tunekit.shared.generated.resources.ic_wave_square
import tunekit.shared.generated.resources.ic_wave_triangle
import tunekit.shared.generated.resources.generator_decrease_frequency
import tunekit.shared.generated.resources.generator_frequency_description
import tunekit.shared.generated.resources.generator_frequency_range_error
import tunekit.shared.generated.resources.generator_frequency_title
import tunekit.shared.generated.resources.generator_increase_frequency
import tunekit.shared.generated.resources.generator_keyboard_description
import tunekit.shared.generated.resources.generator_mode_oscillator
import tunekit.shared.generated.resources.generator_mode_synth
import tunekit.shared.generated.resources.generator_octave
import tunekit.shared.generated.resources.generator_octave_down
import tunekit.shared.generated.resources.generator_octave_up
import tunekit.shared.generated.resources.generator_play
import tunekit.shared.generated.resources.generator_scale_description
import tunekit.shared.generated.resources.generator_step
import tunekit.shared.generated.resources.generator_step_value
import tunekit.shared.generated.resources.generator_stop
import tunekit.shared.generated.resources.generator_waveform
import tunekit.shared.generated.resources.generator_waveform_saw
import tunekit.shared.generated.resources.generator_waveform_sine
import tunekit.shared.generated.resources.generator_waveform_square
import tunekit.shared.generated.resources.generator_waveform_triangle
import tunekit.shared.generated.resources.symbol_minus
import tunekit.shared.generated.resources.symbol_plus
import tunekit.shared.generated.resources.tuner_cancel
import tunekit.shared.generated.resources.tuner_ok
import tunekit.shared.generated.resources.unit_hz

/** Sample slow UI state rendered inside Compose previews. */
private val PreviewGeneratorUiState = GeneratorUiState(
    mode = GeneratorMode.Oscillator,
    isPlaying = true,
    a4ReferenceHz = 440f,
    keyboardOctave = DEFAULT_KEYBOARD_OCTAVE,
)

/** Sample settings rendered inside Compose previews. */
private val PreviewGeneratorSettings = GeneratorSettings()

/** Height of the logarithmic frequency scale in portrait, matching the tuner scale canvas. */
private val ScaleHeight = 200.dp

/** Height of the logarithmic frequency scale in landscape (kept compact for the keyboard). */
private val CompactScaleHeight = 48.dp

/** Gap between the frequency scale board and the frequency values block. */
private val ScaleToValuesGap = 20.dp

/** Compact gap between the scale and values in landscape. */
private val CompactScaleToValuesGap = 8.dp

/** Interval of the repeated frequency step while an arrow button is held. */
private const val STEP_REPEAT_INTERVAL_MS = 200L

/**
 * Returns the slow generator UI state for the current composition: a sample
 * state inside Compose previews and the ViewModel state otherwise.
 */
@Composable
internal fun rememberGeneratorUiState(): GeneratorUiState {
    if (LocalInspectionMode.current) return PreviewGeneratorUiState
    val viewModel: GeneratorViewModel = viewModel()
    return viewModel.uiState.collectAsState().value
}

/**
 * Returns the shared generator settings for the current composition:
 * defaults inside Compose previews and the repository state otherwise.
 */
@Composable
internal fun rememberGeneratorSettingsState(): GeneratorSettings {
    if (LocalInspectionMode.current) return PreviewGeneratorSettings
    val viewModel: GeneratorViewModel = viewModel()
    return viewModel.settings.collectAsState().value
}

/**
 * Returns the generator ViewModel of the composition, or `null` inside a
 * Compose preview where no ViewModel can be created.
 */
@Composable
internal fun rememberGeneratorViewModelOrNull(): GeneratorViewModel? {
    if (LocalInspectionMode.current) {
        return null
    }
    return viewModel()
}

/**
 * Screen of the frequency generator tool.
 *
 * Layout from top to bottom: the logarithmic frequency scale, the current
 * values block (frequency and nearest note in the middle, arrow step buttons
 * on the left and right), the oscillator/synth mode selector and, depending on
 * the mode, either the wide Play/Stop button with the scrollable settings
 * panel (waveform and step) or the synthesizer keyboard with octave controls
 * that fills the remaining height. The keyboard shows one octave in portrait
 * and two octaves in landscape. Tapping the frequency opens the keyboard input
 * dialog.
 *
 * @param modifier Modifier for the screen root.
 */
@Composable
fun GeneratorScreen(
    modifier: Modifier = Modifier,
) {
    val state = rememberGeneratorUiState()
    val settings = rememberGeneratorSettingsState()
    val viewModel = rememberGeneratorViewModelOrNull()
    val noteLabels = rememberNoteLabeler()
    ScreenActivityEffect(viewModel)
    var inputDialogVisible by rememberSaveable { mutableStateOf(false) }

    val onFrequencyChange: (Float) -> Unit = remember(viewModel) {
        { frequency -> viewModel?.setFrequencyFromScale(frequency) }
    }
    val onDecrease: () -> Unit = remember(viewModel) { { viewModel?.decreaseFrequency() } }
    val onIncrease: () -> Unit = remember(viewModel) { { viewModel?.increaseFrequency() } }
    val onModeSelected: (GeneratorMode) -> Unit = remember(viewModel) {
        { mode -> viewModel?.setMode(mode) }
    }
    val onTogglePlayback: () -> Unit = remember(viewModel) { { viewModel?.togglePlayback() } }
    val onWaveformSelected: (Waveform) -> Unit = remember(viewModel) {
        { waveform -> viewModel?.setWaveform(waveform) }
    }
    val onStepSelected: (Float) -> Unit = remember(viewModel) {
        { step -> viewModel?.setStepHz(step) }
    }
    val onKeyboardOctaveChange: (Int) -> Unit = remember(viewModel) {
        { octave -> viewModel?.setKeyboardOctave(octave) }
    }
    val onNoteDown: (Note) -> Unit = remember(viewModel) { { note -> viewModel?.pressNote(note) } }
    val onNoteUp: () -> Unit = remember(viewModel) { { viewModel?.releaseNote() } }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Black),
    ) {
        val landscape = maxWidth > maxHeight
        Column(modifier = Modifier.fillMaxSize()) {
            FrequencyScale(
                frequencyHz = settings.frequencyHz,
                playing = state.isPlaying,
                onFrequencyChange = onFrequencyChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (landscape) CompactScaleHeight else ScaleHeight),
            )
            Spacer(
                Modifier.height(if (landscape) CompactScaleToValuesGap else ScaleToValuesGap),
            )
            GeneratorValuesBlock(
                frequencyHz = settings.frequencyHz,
                noteLabel = generatorNoteLabel(
                    frequencyHz = settings.frequencyHz,
                    a4ReferenceHz = state.a4ReferenceHz,
                    naming = noteLabels.naming,
                    languageTag = noteLabels.languageTag,
                ).orEmpty(),
                isPlaying = state.isPlaying,
                canDecrease = settings.frequencyHz > GeneratorSettings.MIN_FREQUENCY_HZ,
                canIncrease = settings.frequencyHz < GeneratorSettings.MAX_FREQUENCY_HZ,
                onFrequencyClick = { inputDialogVisible = true },
                onDecrease = onDecrease,
                onIncrease = onIncrease,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            )
            GeneratorModeSelector(
                mode = state.mode,
                onModeSelected = onModeSelected,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            )
            when (state.mode) {
                GeneratorMode.Oscillator -> {
                    PlayStopButton(
                        isPlaying = state.isPlaying,
                        onClick = onTogglePlayback,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .padding(top = 8.dp, bottom = 4.dp),
                    )
                    GeneratorSettingsPanel(
                        settings = settings,
                        onWaveformSelected = onWaveformSelected,
                        onStepSelected = onStepSelected,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    )
                }

                GeneratorMode.Synth -> {
                    SynthKeyboardPanel(
                        octave = state.keyboardOctave,
                        a4ReferenceHz = state.a4ReferenceHz,
                        pressedNote = state.pressedNote,
                        twoOctaves = landscape,
                        onOctaveChange = onKeyboardOctaveChange,
                        onNoteDown = onNoteDown,
                        onNoteUp = onNoteUp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    )
                }
            }
        }
    }

    if (inputDialogVisible) {
        GeneratorFrequencyDialog(
            initialFrequencyHz = settings.frequencyHz,
            onDismiss = { inputDialogVisible = false },
            onConfirm = { frequency ->
                inputDialogVisible = false
                viewModel?.setFrequencyInput(frequency)
            },
        )
    }
}

/**
 * Logarithmic 20 Hz – 20 kHz frequency scale with vertical ticks and a
 * draggable current-frequency marker. Touching or dragging anywhere on the
 * scale sets the frequency smoothly, rounded to 0.1 Hz. The marker turns
 * [AccentGreen] while playing and stays white when idle.
 */
@Composable
private fun FrequencyScale(
    frequencyHz: Float,
    playing: Boolean,
    onFrequencyChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val description = stringResource(Res.string.generator_scale_description)
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = Gray)
    val majorStrokePx = with(density) { 2.dp.toPx() }
    val minorStrokePx = with(density) { 1.dp.toPx() }
    val markerStrokePx = with(density) { 2.dp.toPx() }
    val labelGapPx = with(density) { 4.dp.toPx() }
    val labelLayouts = remember(textMeasurer, labelStyle) {
        GENERATOR_SCALE_TICKS
            .mapNotNull { tick -> tick.label?.let { label -> label to textMeasurer.measure(label, labelStyle) } }
            .toMap()
    }
    val currentOnFrequencyChange by rememberUpdatedState(onFrequencyChange)

    Box(
        modifier = modifier
            .semantics { contentDescription = description }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val width = size.width.toFloat()
                    if (width <= 0f) return@awaitEachGesture
                    currentOnFrequencyChange(
                        frequencyFromScaleFraction((down.position.x / width).coerceIn(0f, 1f)),
                    )
                    var lastX = down.position.x
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.position.x != lastX) {
                            lastX = change.position.x
                            currentOnFrequencyChange(
                                frequencyFromScaleFraction((change.position.x / width).coerceIn(0f, 1f)),
                            )
                        }
                        change.consume()
                        if (!change.pressed) break
                    }
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val width = size.width
            val height = size.height
            val majorTickHeight = height * 0.68f
            val minorTickHeight = height * 0.36f
            val maxLabelHeight = labelLayouts.values.maxOfOrNull { it.size.height } ?: 0
            val labelTop = (majorTickHeight + labelGapPx)
                .coerceAtMost((height - maxLabelHeight).coerceAtLeast(0f))
            for (tick in GENERATOR_SCALE_TICKS) {
                val strokeWidth = if (tick.major) majorStrokePx else minorStrokePx
                val x = (tick.fraction * width)
                    .coerceIn(strokeWidth / 2f, (width - strokeWidth / 2f).coerceAtLeast(strokeWidth / 2f))
                drawLine(
                    color = if (tick.major) Gray else DarkGray,
                    start = Offset(x, 0f),
                    end = Offset(x, if (tick.major) majorTickHeight else minorTickHeight),
                    strokeWidth = strokeWidth,
                )
                val label = tick.label ?: continue
                val layout: TextLayoutResult = labelLayouts[label] ?: continue
                val textX = (x - layout.size.width / 2f)
                    .coerceIn(0f, (width - layout.size.width).coerceAtLeast(0f))
                drawText(layout, topLeft = Offset(textX, labelTop))
            }
            val markerX = (scaleFractionForFrequency(frequencyHz) * width)
                .coerceIn(markerStrokePx / 2f, (width - markerStrokePx / 2f).coerceAtLeast(markerStrokePx / 2f))
            drawLine(
                color = if (playing) AccentGreen else White,
                start = Offset(markerX, 0f),
                end = Offset(markerX, height),
                strokeWidth = markerStrokePx,
            )
        }
    }
}

/** Gap between the frequency value and the nearest note label in the values block. */
private val GeneratorReadoutGap = 8.dp

/** Horizontal touch padding around the tappable frequency value. */
private val GeneratorFrequencyTouchPadding = 4.dp

/**
 * Current values block: large tappable frequency with the nearest note label
 * in the middle, and arrow step buttons to the left and right of it. Tapping
 * an arrow changes the frequency by the selected step; holding it repeats
 * the step every [STEP_REPEAT_INTERVAL_MS]. The frequency and note text scale
 * down together when the middle area is too narrow, so long values like
 * `20000.0 Hz` with a four-character note never clip on narrow screens.
 */
@Composable
private fun GeneratorValuesBlock(
    frequencyHz: Float,
    noteLabel: String,
    isPlaying: Boolean,
    canDecrease: Boolean,
    canIncrease: Boolean,
    onFrequencyClick: () -> Unit,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hzUnit = stringResource(Res.string.unit_hz)
    val frequencyDescription = stringResource(Res.string.generator_frequency_description)
    val decreaseLabel = stringResource(Res.string.generator_decrease_frequency)
    val increaseLabel = stringResource(Res.string.generator_increase_frequency)
    val activeColor = if (isPlaying) AccentGreen else White
    val frequencyText = formatGeneratorFrequency(frequencyHz) + " " + hzUnit
    val frequencyModifier = Modifier
        .clickable(
            onClickLabel = frequencyDescription,
            role = Role.Button,
            onClick = onFrequencyClick,
        )
        .padding(horizontal = GeneratorFrequencyTouchPadding, vertical = 2.dp)

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GeneratorStepButton(
            icon = vectorResource(Res.drawable.ic_arrow_left),
            description = decreaseLabel,
            enabled = canDecrease,
            repeatOnHold = true,
            onClick = onDecrease,
        )
        GeneratorFrequencyReadout(
            frequencyText = frequencyText,
            noteLabel = noteLabel,
            frequencyColor = activeColor,
            frequencyModifier = frequencyModifier,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 8.dp),
        )
        GeneratorStepButton(
            icon = vectorResource(Res.drawable.ic_arrow_right),
            description = increaseLabel,
            enabled = canIncrease,
            repeatOnHold = true,
            onClick = onIncrease,
        )
    }
}

/**
 * Frequency value and nearest note label of the values block. Both texts are
 * scaled down together when the width available between the arrow buttons is
 * smaller than their measured width, keeping the full value and note visible
 * on narrow portrait screens and with large system font scales.
 */
@Composable
private fun GeneratorFrequencyReadout(
    frequencyText: String,
    noteLabel: String,
    frequencyColor: Color,
    frequencyModifier: Modifier,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val frequencyStyle = MaterialTheme.typography.displayMedium
    val noteStyle = MaterialTheme.typography.titleSmall
    val frequencyLayout = remember(textMeasurer, frequencyText, frequencyStyle, density) {
        textMeasurer.measure(
            text = frequencyText,
            style = frequencyStyle,
            maxLines = 1,
            softWrap = false,
        )
    }
    val noteLayout = remember(textMeasurer, noteLabel, noteStyle, density) {
        textMeasurer.measure(
            text = noteLabel,
            style = noteStyle,
            maxLines = 1,
            softWrap = false,
        )
    }
    val gapPx = with(density) { GeneratorReadoutGap.toPx() }
    val touchPaddingPx = with(density) { GeneratorFrequencyTouchPadding.toPx() * 2f }
    val showNote = noteLabel.isNotEmpty()

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        val availablePx = constraints.maxWidth.toFloat() - touchPaddingPx
        val textWidthPx = frequencyLayout.size.width +
            if (showNote) gapPx + noteLayout.size.width else 0f
        val scale = if (availablePx > 0f && textWidthPx > availablePx) {
            // Small headroom for pixel rounding of the scaled text layouts.
            (availablePx / textWidthPx * 0.995f).coerceAtLeast(0.1f)
        } else {
            1f
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(
                text = frequencyText,
                color = frequencyColor,
                style = frequencyStyle.copy(
                    fontSize = (frequencyStyle.fontSize.value * scale).sp,
                ),
                maxLines = 1,
                softWrap = false,
                modifier = frequencyModifier,
            )
            if (showNote) {
                Spacer(Modifier.width(GeneratorReadoutGap * scale))
                Text(
                    text = noteLabel,
                    color = Gray,
                    style = noteStyle.copy(
                        fontSize = (noteStyle.fontSize.value * scale).sp,
                    ),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/**
 * Oscillator/synth mode selector placed between the values block and the
 * Play/Stop button or keyboard.
 */
@Composable
private fun GeneratorModeSelector(
    mode: GeneratorMode,
    onModeSelected: (GeneratorMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val oscillatorLabel = stringResource(Res.string.generator_mode_oscillator)
    val synthLabel = stringResource(Res.string.generator_mode_synth)
    Row(
        modifier = modifier.selectableGroup(),
    ) {
        UnderlinedTab(
            label = oscillatorLabel,
            selected = mode == GeneratorMode.Oscillator,
            onClick = { onModeSelected(GeneratorMode.Oscillator) },
            modifier = Modifier.weight(1f),
        )
        UnderlinedTab(
            label = synthLabel,
            selected = mode == GeneratorMode.Synth,
            onClick = { onModeSelected(GeneratorMode.Synth) },
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * Wide text plate button of the oscillator mode; the label and color turn
 * [AccentGreen] while playing.
 */
@Composable
private fun PlayStopButton(
    isPlaying: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(if (isPlaying) Res.string.generator_stop else Res.string.generator_play)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(DarkGray)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (isPlaying) AccentGreen else White,
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

/**
 * Scrollable settings panel of the oscillator mode: waveform segments and
 * minus/plus step segments, both with white underline on the active option.
 */
@Composable
private fun GeneratorSettingsPanel(
    settings: GeneratorSettings,
    onWaveformSelected: (Waveform) -> Unit,
    onStepSelected: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val waveformTitle = stringResource(Res.string.generator_waveform)
    val stepTitle = stringResource(Res.string.generator_step)
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(
            text = waveformTitle,
            color = White,
            style = MaterialTheme.typography.titleSmall,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
        ) {
            Waveform.entries.forEach { waveform ->
                UnderlinedTab(
                    label = waveformLabel(waveform),
                    selected = settings.waveform == waveform,
                    onClick = { onWaveformSelected(waveform) },
                    modifier = Modifier.weight(1f),
                    icon = waveformIcon(waveform),
                    iconSize = 11.dp,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = stepTitle,
            color = White,
            style = MaterialTheme.typography.titleSmall,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
        ) {
            GeneratorSettings.STEP_OPTIONS.forEach { step ->
                UnderlinedTab(
                    label = stringResource(
                        Res.string.generator_step_value,
                        formatGeneratorStep(step),
                    ),
                    selected = settings.stepHz == step,
                    onClick = { onStepSelected(step) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

/** Localized waveform segment label. */
@Composable
private fun waveformLabel(waveform: Waveform): String = when (waveform) {
    Waveform.Sine -> stringResource(Res.string.generator_waveform_sine)
    Waveform.Square -> stringResource(Res.string.generator_waveform_square)
    Waveform.Saw -> stringResource(Res.string.generator_waveform_saw)
    Waveform.Triangle -> stringResource(Res.string.generator_waveform_triangle)
}

/** Vector symbol of a waveform drawn to the right of its segment label. */
@Composable
private fun waveformIcon(waveform: Waveform): ImageVector = when (waveform) {
    Waveform.Sine -> vectorResource(Res.drawable.ic_wave_sine)
    Waveform.Square -> vectorResource(Res.drawable.ic_wave_square)
    Waveform.Saw -> vectorResource(Res.drawable.ic_wave_saw)
    Waveform.Triangle -> vectorResource(Res.drawable.ic_wave_triangle)
}

/**
 * Synthesizer mode panel: octave controls on top and the note keyboard
 * filling the rest of the available height.
 */
@Composable
private fun SynthKeyboardPanel(
    octave: Int,
    a4ReferenceHz: Float,
    pressedNote: Note?,
    twoOctaves: Boolean,
    onOctaveChange: (Int) -> Unit,
    onNoteDown: (Note) -> Unit,
    onNoteUp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val octaveTitle = stringResource(Res.string.generator_octave)
    val octaveDownLabel = stringResource(Res.string.generator_octave_down)
    val octaveUpLabel = stringResource(Res.string.generator_octave_up)
    val minusSymbol = stringResource(Res.string.symbol_minus)
    val plusSymbol = stringResource(Res.string.symbol_plus)
    val noteLabels = rememberNoteLabeler()
    val octaveCount = if (twoOctaves) 2 else 1
    // Two octaves starting at C9 would climb past the 20 kHz generator
    // limit, so the two-octave layout caps the starting octave at 8 while
    // the one-octave layout allows 9.
    val maxOctave = if (twoOctaves) MAX_KEYBOARD_OCTAVE_TWO_OCTAVES else MAX_KEYBOARD_OCTAVE
    val displayedOctave = octave.coerceAtMost(maxOctave)
    Column(
        modifier = modifier.padding(top = 4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = octaveTitle,
                color = White,
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.weight(1f))
            GeneratorStepButton(
                symbol = minusSymbol,
                description = octaveDownLabel,
                enabled = displayedOctave > MIN_KEYBOARD_OCTAVE,
                onClick = { onOctaveChange(displayedOctave - 1) },
            )
            Text(
                text = noteLabels.label(Note(NoteName.C, displayedOctave)),
                color = White,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .widthIn(min = 48.dp)
                    .padding(horizontal = 8.dp),
            )
            GeneratorStepButton(
                symbol = plusSymbol,
                description = octaveUpLabel,
                enabled = displayedOctave < maxOctave,
                onClick = { onOctaveChange(displayedOctave + 1) },
            )
        }
        SynthKeyboard(
            startOctave = displayedOctave,
            octaveCount = octaveCount,
            a4ReferenceHz = a4ReferenceHz,
            pressedNote = pressedNote,
            onNoteDown = onNoteDown,
            onNoteUp = onNoteUp,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 8.dp)
                .padding(bottom = 8.dp),
        )
    }
}

/**
 * Piano-style synthesizer keyboard. White keys are labeled with the note
 * name and its frequency in hertz; gray black keys are labeled with the note
 * name and frequency as well, shrinking the frequency label when the upper
 * octaves do not fit the key width. Pressing a key plays its note; sliding
 * across keys glides the monophonic synthesizer to the new note; lifting the
 * finger stops the sound. The pressed key is highlighted in [AccentGreen].
 */
@Composable
private fun SynthKeyboard(
    startOctave: Int,
    octaveCount: Int,
    a4ReferenceHz: Float,
    pressedNote: Note?,
    onNoteDown: (Note) -> Unit,
    onNoteUp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val textMeasurer = rememberTextMeasurer()
    val description = stringResource(Res.string.generator_keyboard_description)
    val noteLabels = rememberNoteLabeler()
    val currentOnNoteDown by rememberUpdatedState(onNoteDown)
    val currentOnNoteUp by rememberUpdatedState(onNoteUp)
    val whiteNoteStyle = MaterialTheme.typography.labelMedium.copy(color = Black)
    val whiteFreqStyle = MaterialTheme.typography.labelSmall.copy(color = DarkGray)
    val blackNoteStyle = MaterialTheme.typography.labelSmall.copy(color = White)
    val blackFreqStyle = MaterialTheme.typography.labelSmall.copy(color = Gray)
    val whiteCount = WHITE_KEY_SEMITONES.size * octaveCount

    val whiteKeys = remember(
        startOctave,
        octaveCount,
        a4ReferenceHz,
        textMeasurer,
        noteLabels,
        whiteNoteStyle,
        whiteFreqStyle,
    ) {
        buildList {
            for (octaveOffset in 0 until octaveCount) {
                for (semitoneOffset in WHITE_KEY_SEMITONES) {
                    val note = noteFromSemitone(
                        (startOctave + octaveOffset) * 12 + semitoneOffset,
                    )
                    val frequencyHz = noteFrequency(note, a4ReferenceHz)
                    add(
                        KeyboardKeyLabel(
                            note = note,
                            noteLayout = textMeasurer.measure(noteLabels.label(note), whiteNoteStyle),
                            frequencyLayout = textMeasurer.measure(
                                formatGeneratorFrequency(frequencyHz),
                                whiteFreqStyle,
                            ),
                        ),
                    )
                }
            }
        }
    }
    BoxWithConstraints(
        modifier = modifier
            .semantics { contentDescription = description }
            .pointerInput(startOctave, octaveCount) {
                awaitEachGesture {
                    val tracker = KeyboardTouchTracker()
                    var soundingNote: Note? = null
                    fun publishTarget() {
                        val target = tracker.currentNote
                        if (target != soundingNote) {
                            if (target != null) {
                                currentOnNoteDown(target)
                            } else {
                                currentOnNoteUp()
                            }
                            soundingNote = target
                        }
                    }
                    try {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val width = size.width.toFloat()
                        val height = size.height.toFloat()
                        tracker.press(
                            down.id.value,
                            keyboardNoteAt(
                                down.position.x,
                                down.position.y,
                                width,
                                height,
                                startOctave,
                                octaveCount,
                            ),
                        )
                        publishTarget()
                        down.consume()
                        while (true) {
                            val event = awaitPointerEvent()
                            for (change in event.changes) {
                                val pointerId = change.id.value
                                when {
                                    change.pressed && !change.previousPressed -> {
                                        // A new finger pressed while older ones may
                                        // still be held: it becomes the newest note.
                                        tracker.press(
                                            pointerId,
                                            keyboardNoteAt(
                                                change.position.x,
                                                change.position.y,
                                                width,
                                                height,
                                                startOctave,
                                                octaveCount,
                                            ),
                                        )
                                        change.consume()
                                    }

                                    !change.pressed && change.previousPressed -> {
                                        tracker.release(pointerId)
                                        change.consume()
                                    }

                                    change.pressed && change.position != change.previousPosition -> {
                                        tracker.move(
                                            pointerId,
                                            keyboardNoteAt(
                                                change.position.x,
                                                change.position.y,
                                                width,
                                                height,
                                                startOctave,
                                                octaveCount,
                                            ),
                                        )
                                        change.consume()
                                    }
                                }
                            }
                            publishTarget()
                            if (event.changes.none { it.pressed }) break
                        }
                    } finally {
                        // A cancelled gesture (e.g. the octave changed while a
                        // key was held, restarting this pointerInput) never
                        // sees the pointer-up event; release the sounding note
                        // so it cannot stick after the finger is lifted.
                        if (soundingNote != null) {
                            currentOnNoteUp()
                            soundingNote = null
                        }
                    }
                }
            },
    ) {
        val density = LocalDensity.current
        val keyboardWidthPx = constraints.maxWidth.toFloat()
        val blackKeyWidthPx = if (keyboardWidthPx > 0f) {
            keyboardWidthPx / whiteCount * BLACK_KEY_WIDTH_FRACTION
        } else {
            0f
        }
        val maxBlackFreqWidthPx = (blackKeyWidthPx - with(density) { 2.dp.toPx() })
            .coerceAtLeast(1f)
        val blackKeys = remember(
            startOctave,
            octaveCount,
            a4ReferenceHz,
            textMeasurer,
            noteLabels,
            blackNoteStyle,
            blackFreqStyle,
            maxBlackFreqWidthPx,
        ) {
            buildList {
                for (octaveOffset in 0 until octaveCount) {
                    for (placement in BLACK_KEY_PLACEMENTS) {
                        val note = noteFromSemitone(
                            (startOctave + octaveOffset) * 12 + placement.semitoneOffset,
                        )
                        val frequencyHz = noteFrequency(note, a4ReferenceHz)
                        val frequencyText = formatGeneratorFrequency(frequencyHz)
                        val baseFrequencyLayout = textMeasurer.measure(frequencyText, blackFreqStyle)
                        val frequencyLayout = if (baseFrequencyLayout.size.width > maxBlackFreqWidthPx) {
                            val fittedStyle = blackFreqStyle.copy(
                                fontSize = (
                                    blackFreqStyle.fontSize.value *
                                        (maxBlackFreqWidthPx / baseFrequencyLayout.size.width)
                                    ).sp,
                            )
                            textMeasurer.measure(frequencyText, fittedStyle)
                        } else {
                            baseFrequencyLayout
                        }
                        add(
                            PositionedBlackKey(
                                octaveOffset = octaveOffset,
                                boundaryWhiteIndex = placement.boundaryWhiteIndex,
                                label = KeyboardKeyLabel(
                                    note = note,
                                    noteLayout = textMeasurer.measure(noteLabels.label(note), blackNoteStyle),
                                    frequencyLayout = frequencyLayout,
                                ),
                            ),
                        )
                    }
                }
            }
        }

        Canvas(modifier = Modifier.fillMaxSize()) {
            val width = size.width
            val height = size.height
            if (width <= 0f || height <= 0f) return@Canvas
            val whiteWidth = width / whiteCount
            val keyPadding = 2f.dp.toPx()
            val labelGap = 2f.dp.toPx()
            val noteLayouts = whiteKeys.map { it.noteLayout }
            val freqLayouts = whiteKeys.map { it.frequencyLayout }
            val whiteLabelBlockHeight = (noteLayouts.maxOfOrNull { it.size.height } ?: 0) +
                (freqLayouts.maxOfOrNull { it.size.height } ?: 0) + labelGap
            val whiteLabelTop = (height - whiteLabelBlockHeight - keyPadding * 2f).coerceAtLeast(keyPadding)

            whiteKeys.forEachIndexed { index, key ->
                val x = index * whiteWidth
                val active = pressedNote == key.note
                drawRect(
                    color = if (active) AccentGreen else White,
                    topLeft = Offset(x, 0f),
                    size = Size(whiteWidth, height),
                )
                drawLine(
                    color = DarkGray,
                    start = Offset(x + whiteWidth, 0f),
                    end = Offset(x + whiteWidth, height),
                    strokeWidth = 1f,
                )
                val noteX = centeredLabelX(x, whiteWidth, key.noteLayout.size.width)
                val noteY = whiteLabelTop
                drawText(key.noteLayout, topLeft = Offset(noteX, noteY))
                val freqX = centeredLabelX(x, whiteWidth, key.frequencyLayout.size.width)
                drawText(
                    key.frequencyLayout,
                    topLeft = Offset(freqX, noteY + key.noteLayout.size.height + labelGap),
                )
            }

            val blackWidth = whiteWidth * BLACK_KEY_WIDTH_FRACTION
            val blackHeight = height * BLACK_KEY_HEIGHT_FRACTION
            val blackNoteHeight = blackKeys.maxOfOrNull { it.label.noteLayout.size.height } ?: 0
            val blackFreqHeight = blackKeys.maxOfOrNull { it.label.frequencyLayout.size.height } ?: 0
            val blackLabelBlockHeight = blackNoteHeight + blackFreqHeight + labelGap
            val blackLabelTop = (blackHeight - blackLabelBlockHeight - keyPadding).coerceAtLeast(keyPadding)
            for (key in blackKeys) {
                val centerX = (key.octaveOffset * WHITE_KEY_SEMITONES.size + key.boundaryWhiteIndex) * whiteWidth
                val x = centerX - blackWidth / 2f
                val active = pressedNote == key.label.note
                drawRect(
                    color = if (active) AccentGreen else DarkGray,
                    topLeft = Offset(x, 0f),
                    size = Size(blackWidth, blackHeight),
                )
                val noteX = centeredLabelX(x, blackWidth, key.label.noteLayout.size.width)
                drawText(
                    key.label.noteLayout,
                    color = if (active) Black else Color.Unspecified,
                    topLeft = Offset(noteX, blackLabelTop),
                )
                val freqX = centeredLabelX(x, blackWidth, key.label.frequencyLayout.size.width)
                drawText(
                    key.label.frequencyLayout,
                    color = if (active) Black else Color.Unspecified,
                    topLeft = Offset(freqX, blackLabelTop + key.label.noteLayout.size.height + labelGap),
                )
            }
        }
    }
}

/**
 * Centers a label of [labelWidth] pixels inside a key starting at
 * [keyLeft] with [keyWidth], keeping it inside the key when it fits and
 * pinning it to the left padding when the label is wider than the key.
 */
private fun centeredLabelX(keyLeft: Float, keyWidth: Float, labelWidth: Int): Float {
    val minX = keyLeft + 1f
    val maxX = keyLeft + keyWidth - labelWidth - 1f
    val centered = keyLeft + (keyWidth - labelWidth) / 2f
    return if (maxX >= minX) centered.coerceIn(minX, maxX) else minX
}

/** Pre-measured label of a synthesizer key. */
private data class KeyboardKeyLabel(
    val note: Note,
    val noteLayout: TextLayoutResult,
    val frequencyLayout: TextLayoutResult,
)

/** Pre-measured label of a black key with its position inside the keyboard. */
private data class PositionedBlackKey(
    val octaveOffset: Int,
    val boundaryWhiteIndex: Int,
    val label: KeyboardKeyLabel,
)

/**
 * Squared step button of the generator values block and octave controls.
 * Content is either a vector [icon] (arrow buttons) or a text [symbol]
 * (octave minus/plus). When [repeatOnHold] is set, holding the button fires
 * [onClick] immediately and then again every [STEP_REPEAT_INTERVAL_MS] until
 * the finger is lifted.
 */
@Composable
private fun GeneratorStepButton(
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    symbol: String? = null,
    icon: ImageVector? = null,
    repeatOnHold: Boolean = false,
) {
    val contentColor = if (enabled) White else Gray.copy(alpha = 0.5f)
    Box(
        modifier = modifier
            .size(40.dp)
            .semantics {
                contentDescription = description
                role = Role.Button
                if (enabled) {
                    onClick {
                        onClick()
                        true
                    }
                } else {
                    disabled()
                }
            }
            .clip(RoundedCornerShape(4.dp))
            .background(DarkGray)
            .pointerInput(enabled, repeatOnHold, onClick) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = {
                        onClick()
                        if (repeatOnHold) {
                            coroutineScope {
                                val release = async { tryAwaitRelease() }
                                while (!release.isCompleted) {
                                    delay(STEP_REPEAT_INTERVAL_MS)
                                    if (release.isCompleted) break
                                    onClick()
                                }
                            }
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(22.dp),
            )
        } else {
            Text(
                text = symbol.orEmpty(),
                color = contentColor,
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
}

/**
 * Frequency input dialog opened by tapping the large frequency value:
 * accepts 20.0 – 20000.0 Hz with a dot or comma decimal separator, shows a
 * range error for invalid text and confirms only valid input.
 */
@Composable
private fun GeneratorFrequencyDialog(
    initialFrequencyHz: Float,
    onDismiss: () -> Unit,
    onConfirm: (Float) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(generatorFrequencyInputText(initialFrequencyHz)) }
    val title = stringResource(Res.string.generator_frequency_title)
    val hzUnit = stringResource(Res.string.unit_hz)
    val cancelLabel = stringResource(Res.string.tuner_cancel)
    val okLabel = stringResource(Res.string.tuner_ok)
    val rangeError = stringResource(
        Res.string.generator_frequency_range_error,
        formatGeneratorFrequency(GeneratorSettings.MIN_FREQUENCY_HZ),
        formatGeneratorFrequency(GeneratorSettings.MAX_FREQUENCY_HZ),
    )
    val parsed = parseGeneratorFrequencyInput(text)
    val showError = text.isNotBlank() && parsed == null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { raw ->
                    filterGeneratorFrequencyInput(raw)?.let { filtered -> text = filtered }
                },
                label = { Text(hzUnit) },
                isError = showError,
                supportingText = if (showError) {
                    { Text(rangeError) }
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
            )
        },
        confirmButton = {
            TextButton(
                onClick = { parsed?.let(onConfirm) },
                enabled = parsed != null,
            ) {
                Text(okLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(cancelLabel)
            }
        },
    )
}

/** Preview of the generator screen in oscillator mode. */
@Preview
@Composable
private fun GeneratorScreenPreview() {
    TuneKitTheme {
        GeneratorScreen()
    }
}
