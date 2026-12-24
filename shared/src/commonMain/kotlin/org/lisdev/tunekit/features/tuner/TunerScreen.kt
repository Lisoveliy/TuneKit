package org.lisdev.tunekit.features.tuner

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import org.jetbrains.compose.resources.stringResource
import org.lisdev.tunekit.core.audio.MicrophonePermissionBridge
import org.lisdev.tunekit.core.audio.MicrophonePermissionStatus
import org.lisdev.tunekit.core.music.Note
import org.lisdev.tunekit.core.music.NoteName
import org.lisdev.tunekit.core.music.Tuning
import org.lisdev.tunekit.core.music.TuningNote
import org.lisdev.tunekit.core.settings.TunerMode
import org.lisdev.tunekit.ui.components.MicrophonePermissionDialog
import org.lisdev.tunekit.ui.components.ScreenActivityEffect
import org.lisdev.tunekit.ui.notes.rememberNoteLabeler
import org.lisdev.tunekit.ui.theme.AccentGreen
import org.lisdev.tunekit.ui.theme.DarkGray
import org.lisdev.tunekit.ui.theme.Gray
import org.lisdev.tunekit.ui.theme.TuneKitTheme
import org.lisdev.tunekit.ui.theme.White
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.current_frequency
import tunekit.shared.generated.resources.current_offset
import tunekit.shared.generated.resources.swap_values
import tunekit.shared.generated.resources.target_note
import tunekit.shared.generated.resources.tuner_scale
import tunekit.shared.generated.resources.unit_cents
import tunekit.shared.generated.resources.unit_hz
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

/** Width of the horizontal scale range in cents (±50 cents). */
private const val SCALE_RANGE_CENTS = 50f

/**
 * Interpolation duration of the marker and the current values between two
 * measurement frames (~23 ms apart): longer than the frame gap so the
 * motion is seamless, short enough to follow the pitch without feeling lag.
 */
private const val MARKER_MOVE_MS = 40

/** Exponential decay time constant of the marker trail alpha. */
private val TRAIL_DECAY_TAU = 450.milliseconds

/** Canvas height of the scale section; tight bounds of the scale visuals. */
private val ScaleCanvasHeight = 200.dp

/** Half height of the large ticks at the ±50 cent scale boundaries. */
private val ScaleTickMajorHalfHeight = 64.dp

/** Half height of the small ticks between the boundaries. */
private val ScaleTickMinorHalfHeight = 34.dp

/** Half height of the moving marker pointer. */
private val ScaleMarkerHalfHeight = 82.dp

/** Half height of the marker glow shown while inside the threshold. */
private val ScaleGlowHalfHeight = 84.dp

/** Half height of the fading trail dashes; matches the boundary ticks. */
private val ScaleTrailHalfHeight = 64.dp

/** Half height of the fixed target line at the vertical center of the scale. */
private val ScaleCenterLineHalfHeight = 76.dp

/**
 * Sample tuner state rendered inside Compose previews.
 *
 * The preview renderer (layoutlib) has no functional `Dispatchers.Main`, so a
 * live [TunerViewModel] with its measurement pipeline cannot run there.
 */
private val PreviewTunerUiState = TunerUiState(
    tunings = Tuning.presets() + Tuning(
        id = "custom-preview",
        customName = "My Custom",
        notes = listOf(
            TuningNote.ByNote(Note(NoteName.A, 2)),
            TuningNote.ByFrequency(329.6f),
        ),
    ),
)

/**
 * Sample measurement state rendered inside Compose previews; complements
 * [PreviewTunerUiState], which holds the slowly changing part only.
 */
private val PreviewTunerMeasurementState = TunerMeasurementState(
    centsOffset = 7f,
    currentFrequency = 441.17f,
    targetNote = Note(NoteName.A, 4),
    targetFrequency = 440f,
    status = TunerStatus.Tracking,
)

/**
 * Returns the tuner UI state for the current composition.
 *
 * In a regular app environment this instantiates [TunerViewModel] and reads
 * its `StateFlow`. Inside a Compose preview (`LocalInspectionMode` is true)
 * it returns [PreviewTunerUiState] without touching the ViewModel, because
 * layoutlib cannot initialize `Dispatchers.Main` and the render would crash.
 *
 * @return Current tuner UI state.
 */
@Composable
internal fun rememberTunerUiState(): TunerUiState {
    if (LocalInspectionMode.current) {
        return PreviewTunerUiState
    }
    val viewModel: TunerViewModel = viewModel()
    return viewModel.uiState.collectAsState().value
}

/**
 * Returns the measurement state of the tuner for the current composition.
 *
 * Inside a Compose preview it returns [PreviewTunerMeasurementState]; in a
 * regular app environment it reads the dedicated measurement flow of the
 * [TunerViewModel], which updates on every pitch frame without touching
 * the slowly changing settings state.
 *
 * @return Current measurement state of the tuner.
 */
@Composable
internal fun rememberTunerMeasurementState(): TunerMeasurementState {
    if (LocalInspectionMode.current) {
        return PreviewTunerMeasurementState
    }
    val viewModel: TunerViewModel = viewModel()
    return viewModel.measurement.collectAsState().value
}

/**
 * Returns the tuner ViewModel for the current composition, or `null` inside
 * a Compose preview where no ViewModel can be created. UI actions invoked
 * through the returned instance become no-ops in previews.
 *
 * @return ViewModel of the tuner screen or `null` in previews.
 */
@Composable
internal fun rememberTunerViewModelOrNull(): TunerViewModel? {
    if (LocalInspectionMode.current) {
        return null
    }
    return viewModel()
}

/**
 * Screen of the tuner tool rendered from [TunerUiState].
 *
 * Layout: at the top a full-width scale with vertical ticks and a fixed
 * center line that joins the target note, the current values row that
 * follows the marker and the target values block centered by its first
 * text (tap to swap note and frequency); below them a scrollable settings
 * panel (mode, sound, A4 calibration, tuning, thresholds) fills the rest
 * of the screen. In portrait the settings panel always stays available and
 * scrollable, even on short screens. In landscape, when the full natural
 * height of all settings does not fit the available height, the settings
 * panel is hidden and the scale expands or shrinks to fill the remaining
 * space while keeping the scale, current values and target note/frequency
 * fully on screen. The tuning list and tuning editor are full-screen
 * overlays covering the whole application.
 *
 * @param modifier Modifier for the screen root.
 */
@Composable
fun TunerScreen(
    modifier: Modifier = Modifier,
) {
    val state = rememberTunerUiState()
    val measurement = rememberTunerMeasurementState()
    val viewModel = rememberTunerViewModelOrNull()
    ScreenActivityEffect(viewModel)
    val textMeasurer = rememberTextMeasurer()
    var noteFirst by rememberSaveable { mutableStateOf(true) }
    var permissionDialogDismissed by rememberSaveable { mutableStateOf(false) }
    val permissionStatus = state.microphonePermission
    // Natural heights of the tuner block and of the full settings content;
    // used to hide the settings when they do not fit on screen.
    var naturalTunerHeightPx by remember { mutableIntStateOf(0) }
    var settingsContentHeightPx by remember { mutableIntStateOf(0) }

    // Bound once per ViewModel instance so the settings panel keeps its
    // arguments stable and skips recomposition on the per-frame measurement
    // updates.
    val onModeSelected: (TunerMode) -> Unit = remember(viewModel) {
        { mode -> viewModel?.setMode(mode) }
    }
    val onSoundChanged: (Boolean) -> Unit = remember(viewModel) {
        { enabled -> viewModel?.setSoundOnHit(enabled) }
    }
    val onA4Step: (Int) -> Unit = remember(viewModel) {
        { step ->
            when (step) {
                1 -> viewModel?.increaseA4()
                -1 -> viewModel?.decreaseA4()
            }
        }
    }
    val onThresholdStep: (ThresholdBound, Int) -> Unit = remember(viewModel) {
        { bound, step ->
            when (step) {
                1 -> when (bound) {
                    ThresholdBound.Min -> viewModel?.increaseMinThreshold()
                    ThresholdBound.Max -> viewModel?.increaseMaxThreshold()
                }

                -1 -> when (bound) {
                    ThresholdBound.Min -> viewModel?.decreaseMinThreshold()
                    ThresholdBound.Max -> viewModel?.decreaseMaxThreshold()
                }
            }
        }
    }
    val onOpenPicker: () -> Unit = remember(viewModel) {
        { viewModel?.setTuningPickerVisible(true) }
    }

    // A new platform decision about the permission re-shows the pop-up
    // (e.g. after flipping between a plain and a permanent denial).
    LaunchedEffect(permissionStatus) {
        permissionDialogDismissed = false
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val portrait = maxWidth < maxHeight
        val availableHeightPx = with(LocalDensity.current) { maxHeight.roundToPx() }
        val measurementsKnown = naturalTunerHeightPx > 0 && settingsContentHeightPx > 0
        // Portrait always keeps the settings panel accessible (scrollable)
        // so even low-resolution phones can reach every tuner setting.
        // Compact layout is only used in landscape when all settings do not
        // fit vertically.
        val settingsHidden = !portrait &&
            availableHeightPx > 0 &&
            measurementsKnown &&
            naturalTunerHeightPx + settingsContentHeightPx > availableHeightPx
        // In landscape the panel still has to perform one layout pass to
        // report its natural height; keep it invisible until that measurement
        // is known so the settings never flash before the compact layout wins.
        val settingsMeasuring = !portrait && !measurementsKnown
        Column(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = if (settingsHidden) {
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                } else {
                    Modifier
                        .fillMaxWidth()
                        .onSizeChanged { naturalTunerHeightPx = it.height }
                },
            ) {
                ScaleSection(
                    state = measurement,
                    paused = state.tuningPickerVisible || state.editor.visible,
                    textMeasurer = textMeasurer,
                    adaptiveHeight = settingsHidden,
                    modifier = if (settingsHidden) {
                        Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    } else {
                        Modifier.fillMaxWidth()
                    },
                )

                TargetValuesBlock(
                    target = measurement.target,
                    noteFirst = noteFirst,
                    textMeasurer = textMeasurer,
                    onSwap = { noteFirst = !noteFirst },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                )
            }

            if (!settingsHidden) {
                TunerSettingsPanel(
                    state = state,
                    target = measurement.target,
                    onModeSelected = onModeSelected,
                    onSoundChanged = onSoundChanged,
                    onA4Step = onA4Step,
                    onThresholdStep = onThresholdStep,
                    onOpenPicker = onOpenPicker,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .then(if (settingsMeasuring) Modifier.alpha(0f) else Modifier),
                    onContentHeightChanged = { height -> settingsContentHeightPx = height },
                )
            }
        }

        if (state.tuningPickerVisible) {
            TuningPickerOverlay(
                state = state,
                onDismiss = { viewModel?.setTuningPickerVisible(false) },
                onSelect = { id -> viewModel?.selectTuning(id) },
                onEdit = { id -> viewModel?.editTuning(id) },
                onAdd = { viewModel?.startNewTuning() },
            )
        }

        if (state.editor.visible) {
            TuningEditorOverlay(
                editor = state.editor,
                onDismiss = { viewModel?.closeTuningEditor() },
                onNameChange = { name -> viewModel?.updateEditorName(name) },
                onAddNote = { entry -> viewModel?.addTuningNote(entry) },
                onReplaceNote = { index, entry -> viewModel?.replaceTuningNote(index, entry) },
                onRemoveNote = { index -> viewModel?.removeTuningNote(index) },
                onSave = { viewModel?.saveTuningEditor() },
                onDeleteTuning = { id -> viewModel?.deleteTuning(id) },
            )
        }

        if (permissionStatus != MicrophonePermissionStatus.Granted &&
            permissionStatus != MicrophonePermissionStatus.NotRequested &&
            !permissionDialogDismissed
        ) {
            MicrophonePermissionDialog(
                permanentlyDenied =
                permissionStatus == MicrophonePermissionStatus.PermanentlyDenied,
                onRequest = { MicrophonePermissionBridge.onRequestPermission?.invoke() },
                onOpenSettings = {
                    permissionDialogDismissed = true
                    MicrophonePermissionBridge.onOpenAppSettings?.invoke()
                },
                onDismiss = { permissionDialogDismissed = true },
            )
        }
    }
}

/**
 * Scale area: vertical ticks spanning the full width of the screen, a fixed
 * target line at the center that joins the target values below, the moving
 * marker with its fading trail, and the current values row that follows the
 * marker horizontally.
 *
 * @param state Current measurement state.
 * @param paused Whether the scale is fully covered by an overlay and the
 * fade ticker can rest.
 * @param textMeasurer Shared measurer of the screen's text layouts.
 * @param modifier Modifier for the section root.
 * @param adaptiveHeight Whether the scale canvas should expand or shrink to
 * fill the height given to the section (compact layout with hidden settings);
 * tick sizes scale with the canvas height so everything stays on screen.
 */
@Composable
private fun ScaleSection(
    state: TunerMeasurementState,
    paused: Boolean,
    textMeasurer: TextMeasurer,
    modifier: Modifier = Modifier,
    adaptiveHeight: Boolean = false,
) {
    val inTune = state.isInTuneLit
    val trail = state.trail

    // Frame ticker that invalidates the draw phase so the trail can fade.
    // It only runs while there are live points to animate: with an empty
    // (or fully expired) trail or under a full-screen overlay the scale
    // would otherwise redraw ~60 times per second doing nothing. The
    // points themselves are produced and pruned by the ViewModel.
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(trail, paused) {
        while (true) {
            if (paused || trail.isEmpty() || trail.all { it.mark.elapsedNow() > TunerTrail.MAX_AGE }) break
            withFrameNanos { frame = it }
        }
    }

    // The measurement updates arrive at ~43 Hz; the marker, the cents and
    // the frequency are interpolated to the running targets at the display
    // frame rate so the motion stays smooth at 60+ fps.
    val markerPosition by animateFloatAsState(
        targetValue = markerFraction(state),
        animationSpec = tween(durationMillis = MARKER_MOVE_MS, easing = LinearEasing),
        label = "tuner-marker",
    )
    val displayCents by animateFloatAsState(
        targetValue = state.centsOffset,
        animationSpec = tween(durationMillis = MARKER_MOVE_MS, easing = LinearEasing),
        label = "tuner-cents",
    )
    val displayFrequency by animateFloatAsState(
        targetValue = state.currentFrequency,
        animationSpec = tween(durationMillis = MARKER_MOVE_MS, easing = LinearEasing),
        label = "tuner-frequency",
    )

    val offsetText =
        formatCents(displayCents) + " " + stringResource(Res.string.unit_cents)
    val frequencyText =
        formatHertz(displayFrequency) + " " + stringResource(Res.string.unit_hz)
    val currentColor = if (inTune) AccentGreen else White
    val offsetLabel = stringResource(Res.string.current_offset)
    val frequencyLabel = stringResource(Res.string.current_frequency)
    val scaleLabel = stringResource(Res.string.tuner_scale)

    var widthPx by remember { mutableIntStateOf(0) }

    Box(
        modifier = modifier.onSizeChanged { widthPx = it.width },
    ) {
        Column(if (adaptiveHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth()) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (adaptiveHeight) {
                            Modifier.weight(1f)
                        } else {
                            Modifier.height(ScaleCanvasHeight)
                        },
                    )
                    .semantics { contentDescription = scaleLabel },
            ) {
                // Read the frame counter so the canvas redraws every frame.
                @Suppress("UNUSED_EXPRESSION")
                frame
                drawTunerScale(
                    state = state,
                    trail = trail,
                    markerFraction = markerPosition,
                )
            }

            // The displayed strings change on every interpolated frame; their
            // measured widths are remembered per (text, style) so unrelated
            // recompositions reuse the last layout instead of re-measuring.
            val offsetStyle = MaterialTheme.typography.titleMedium
            val frequencyStyle = MaterialTheme.typography.bodySmall
            val offsetTextWidth = remember(offsetText, offsetStyle, textMeasurer) {
                textMeasurer.measure(text = offsetText, style = offsetStyle).size.width.toFloat()
            }
            val frequencyTextWidth = remember(frequencyText, frequencyStyle, textMeasurer) {
                textMeasurer.measure(text = frequencyText, style = frequencyStyle).size.width.toFloat()
            }

            // Half of the widest line plus an edge padding: the block is
            // clamped so it always stays fully inside the screen even when
            // the marker sits at the very edge of the scale. Before the first
            // layout pass the width is unknown, so the block stays centered.
            val halfBlockWidth = maxOf(offsetTextWidth, frequencyTextWidth) / 2f +
                with(LocalDensity.current) { 8.dp.toPx() }
            val width = widthPx.toFloat()
            val blockCenterX = if (width > 0f) {
                val maxCenterX = (width - halfBlockWidth).coerceAtLeast(halfBlockWidth)
                (markerPosition * width).coerceIn(halfBlockWidth, maxCenterX)
            } else {
                0f
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 4.dp),
            ) {
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .offset {
                            IntOffset(
                                x = (blockCenterX - width / 2f).roundToInt(),
                                y = 0,
                            )
                        }
                        .semantics {
                            contentDescription =
                                "$offsetLabel $offsetText, $frequencyLabel $frequencyText"
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = offsetText,
                        color = currentColor,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = frequencyText,
                        color = currentColor.copy(alpha = 0.8f),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

/**
 * Target values block: target note and target frequency. The block is
 * centered by its first text, so the note aligns with the target line of
 * the scale above, and glows green together with the marker while the
 * pitch is inside the hit threshold. Tapping the block swaps the order of
 * the two values. When the target has no note (an explicit frequency from
 * the tuning), only the frequency is shown. The block consumes the
 * slow-changing [TunerTargetState] slice, so the per-frame cents and
 * frequency updates of the scale never re-execute it.
 *
 * @param target Current target slice of the measurement state.
 * @param noteFirst Whether the note is displayed before the frequency.
 * @param textMeasurer Shared measurer of the screen's text layouts.
 * @param onSwap Callback invoked on tap.
 * @param modifier Modifier for the block root.
 */
@Composable
private fun TargetValuesBlock(
    target: TunerTargetState,
    noteFirst: Boolean,
    textMeasurer: TextMeasurer,
    onSwap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val swapLabel = stringResource(Res.string.swap_values)
    val targetLabel = stringResource(Res.string.target_note)
    val unitHz = stringResource(Res.string.unit_hz)
    val noteLabels = rememberNoteLabeler()
    val frequencyText = formatHertz(target.targetFrequency) + " " + unitHz
    val noteText = target.targetNote?.let { noteLabels.label(it) }
    val hasNote = noteText != null
    val primaryText = if (hasNote && noteFirst) noteText else frequencyText
    val secondaryText = when {
        !hasNote -> null
        noteFirst -> frequencyText
        else -> noteText
    }
    val inTune = target.isInTuneLit
    val primaryColor = if (inTune) AccentGreen else White
    val secondaryColor = if (inTune) AccentGreen.copy(alpha = 0.8f) else Gray

    val density = LocalDensity.current
    val secondaryStyle = MaterialTheme.typography.titleSmall
    val secondaryWidth = remember(secondaryText, secondaryStyle, textMeasurer) {
        secondaryText?.let {
            textMeasurer.measure(text = it, style = secondaryStyle).size.width
        } ?: 0
    }
    val description = if (hasNote) {
        "$swapLabel: $targetLabel $noteText $frequencyText"
    } else {
        "$swapLabel: $frequencyText"
    }

    // Shift the row right so the center of the first text lands exactly on
    // the center of the block; the second text offsets the row weight.
    val rowShift = (12.dp + with(density) { secondaryWidth.toDp() }) / 2

    Box(
        modifier = modifier
            .clickable(onClick = onSwap)
            .semantics {
                contentDescription = description
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.offset(x = rowShift),
        ) {
            Text(
                text = primaryText,
                color = primaryColor,
                style = MaterialTheme.typography.displayMedium,
            )
            if (secondaryText != null) {
                Spacer(Modifier.width(12.dp))
                Text(
                    text = secondaryText,
                    color = secondaryColor,
                    style = MaterialTheme.typography.titleSmall,
                )
            }
        }
    }
}

/**
 * Computes the horizontal position of the marker as a fraction of the scale
 * width. The marker snaps to the center while the pitch is inside the
 * threshold, whereas the trail points keep their actual cents position (see
 * [TunerTrailPoint]), so the trail may sit off-center under a snapped
 * marker.
 *
 * @param state Current measurement state.
 * @return Marker position in the `0f..1f` range.
 */
private fun markerFraction(state: TunerMeasurementState): Float {
    if (state.isInTuneLit) return 0.5f
    return ((state.centsOffset + SCALE_RANGE_CENTS) / (2f * SCALE_RANGE_CENTS))
        .coerceIn(0f, 1f)
}

/**
 * Draws the scale: vertical ticks without a reference line, the fixed
 * target line at the center that joins the target values below, the trail
 * that fades and shrinks with age, and the marker with a green glow while
 * inside the threshold.
 *
 * @param state Current measurement state.
 * @param trail Immutable list of historical marker samples for the fading trail.
 * @param markerFraction Horizontal marker position in `0f..1f`.
 */
private fun DrawScope.drawTunerScale(
    state: TunerMeasurementState,
    trail: List<TunerTrailPoint>,
    markerFraction: Float,
) {
    val midY = size.height / 2f
    val inTune = state.isInTuneLit
    val markerColor = if (inTune) AccentGreen else White
    // Tick and marker lengths are authored for the default 200 dp canvas and
    // scale proportionally when the adaptive layout gives the scale more or
    // less height.
    val heightScale = (size.height / ScaleCanvasHeight.toPx().coerceAtLeast(1f))
        .coerceAtLeast(0f)
    val majorHalfHeight = ScaleTickMajorHalfHeight.toPx() * heightScale
    val minorHalfHeight = ScaleTickMinorHalfHeight.toPx() * heightScale
    val centerLineHalfHeight = ScaleCenterLineHalfHeight.toPx() * heightScale
    val trailHalfHeight = ScaleTrailHalfHeight.toPx() * heightScale
    val glowHalfHeight = ScaleGlowHalfHeight.toPx() * heightScale
    val markerHalfHeight = ScaleMarkerHalfHeight.toPx() * heightScale

    // Thin ticks every 10 cents; zero is occupied by the target line.
    for (cents in -SCALE_RANGE_CENTS.toInt()..SCALE_RANGE_CENTS.toInt() step 10) {
        if (cents == 0) continue
        val x = centsToX(cents.toFloat())
        val halfHeight = if (cents % 50 == 0) majorHalfHeight else minorHalfHeight
        drawLine(
            color = DarkGray,
            start = Offset(x, midY - halfHeight),
            end = Offset(x, midY + halfHeight),
            strokeWidth = if (cents % 50 == 0) 1.5.dp.toPx() else 1.dp.toPx(),
        )
    }

    // Fixed target line at the scale center: vertically centered inside the
    // tick field, it visually joins the target values shown right below.
    drawLine(
        color = White.copy(alpha = 0.85f),
        start = Offset(size.width / 2f, midY - centerLineHalfHeight),
        end = Offset(size.width / 2f, midY + centerLineHalfHeight),
        strokeWidth = 2.dp.toPx(),
        cap = StrokeCap.Round,
    )

    // Fading trail: short vertical dashes with exponentially decaying
    // alpha; the dash height shrinks with the same factor (staying
    // vertically centered), so older points are both dimmer and shorter.
    for (point in trail) {
        val age = point.mark.elapsedNow()
        if (age > TunerTrail.MAX_AGE) continue
        val alpha = exp(-age.inWholeMilliseconds / TRAIL_DECAY_TAU.inWholeMilliseconds.toFloat())
            .coerceIn(0f, 1f)
        if (alpha < 0.02f) continue
        val x = centsToX(point.cents)
        val dashHalf = trailHalfHeight * alpha
        drawLine(
            color = (if (point.inTune) AccentGreen else White).copy(alpha = alpha),
            start = Offset(x, midY - dashHalf),
            end = Offset(x, midY + dashHalf),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }

    // Marker: vertical pointer that glows green while inside the threshold.
    val markerX = fractionToX(markerFraction)
    if (inTune) {
        drawLine(
            color = AccentGreen.copy(alpha = 0.30f),
            start = Offset(markerX, midY - glowHalfHeight),
            end = Offset(markerX, midY + glowHalfHeight),
            strokeWidth = 12.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
    drawLine(
        color = markerColor,
        start = Offset(markerX, midY - markerHalfHeight),
        end = Offset(markerX, midY + markerHalfHeight),
        strokeWidth = 3.dp.toPx(),
        cap = StrokeCap.Round,
    )
}

/** Maps a horizontal fraction (`0f..1f`) to pixels inside the scale area. */
private fun DrawScope.fractionToX(fraction: Float): Float {
    val pad = 4.dp.toPx()
    return pad + fraction.coerceIn(0f, 1f) * (size.width - 2f * pad)
}

/** Maps a cents value to the horizontal pixel position on the scale. */
private fun DrawScope.centsToX(cents: Float): Float {
    val fraction = ((cents + SCALE_RANGE_CENTS) / (2f * SCALE_RANGE_CENTS))
    return fractionToX(fraction)
}

/**
 * Preview of the full tuner screen rendered from [PreviewTunerUiState].
 */
@Preview
@Composable
private fun TunerScreenPreview() {
    TuneKitTheme {
        TunerScreen()
    }
}

/**
 * Preview of the tuner settings panel part rendered on its own.
 */
@Preview
@Composable
private fun TunerSettingsPanelPreview() {
    TuneKitTheme {
        TunerSettingsPanel(
            state = PreviewTunerUiState,
            target = PreviewTunerMeasurementState.target,
            onModeSelected = {},
            onSoundChanged = {},
            onA4Step = {},
            onThresholdStep = { _, _ -> },
            onOpenPicker = {},
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/**
 * Preview of the tuning editor overlay content.
 */
@Preview
@Composable
private fun TuningEditorOverlayPreview() {
    TuneKitTheme {
        TuningEditorContent(
            editor = TuningEditorState(
                visible = true,
                tuningId = "custom-preview",
                name = "My Custom",
                notes = listOf(
                    TuningNote.ByNote(Note(NoteName.A, 2)),
                    TuningNote.ByFrequency(329.6f),
                ),
            ),
            onDismiss = {},
            onNameChange = {},
            onAddNote = {},
            onReplaceNote = { _, _ -> },
            onRemoveNote = {},
            onSave = {},
            onDeleteTuning = {},
        )
    }
}
