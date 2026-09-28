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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf
import org.jetbrains.compose.resources.stringResource
import org.lisdev.tunekit.core.audio.MicrophonePermissionBridge
import org.lisdev.tunekit.core.audio.MicrophonePermissionStatus
import org.lisdev.tunekit.core.music.Note
import org.lisdev.tunekit.core.music.NoteName
import org.lisdev.tunekit.core.music.Tuning
import org.lisdev.tunekit.core.music.TuningNote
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
import tunekit.shared.generated.resources.tuner_cancel
import tunekit.shared.generated.resources.tuner_mic_permission_message
import tunekit.shared.generated.resources.tuner_mic_permission_open_settings
import tunekit.shared.generated.resources.tuner_mic_permission_request
import tunekit.shared.generated.resources.tuner_mic_permission_title
import tunekit.shared.generated.resources.tuner_scale
import tunekit.shared.generated.resources.unit_cents
import tunekit.shared.generated.resources.unit_hz
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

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

/** Maximum age of a trail point before it is removed from the list. */
private val TRAIL_MAX_AGE = 1.5.seconds

/**
 * Maximum number of trail points kept in memory: about 2.3 s of frames at
 * the ~43 Hz frame rate, well above the [TRAIL_MAX_AGE] retention
 * window but far below the draw budget of a full trail per frame.
 */
private const val TRAIL_MAX_POINTS = 100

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
    targetNote = "A4",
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
 * A single historical sample of the marker position used to draw the fading trail.
 *
 * @property cents Deviation in cents at the moment of the sample.
 * @property inTune Whether the sample was taken while inside the hit threshold.
 * @property mark Monotonic timestamp of the sample.
 */
private data class TrailPoint(
    val cents: Float,
    val inTune: Boolean,
    val mark: TimeMark,
)

/**
 * Screen of the tuner tool rendered from [TunerUiState].
 *
 * Layout: at the top a full-width scale with vertical ticks and a fixed
 * center line that joins the target note, the current values row that
 * follows the marker and the target values block centered by its first
 * text (tap to swap note and frequency); below them a scrollable settings
 * panel (mode, sound, A4 calibration, tuning, thresholds) fills the rest
 * of the screen. The tuning list and tuning editor are full-screen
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
    var noteFirst by rememberSaveable { mutableStateOf(true) }
    var permissionDialogDismissed by rememberSaveable { mutableStateOf(false) }
    val permissionStatus = state.microphonePermission

    // A new platform decision about the permission re-shows the pop-up
    // (e.g. after flipping between a plain and a permanent denial).
    LaunchedEffect(permissionStatus) {
        permissionDialogDismissed = false
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column {
            ScaleSection(
                state = measurement,
                paused = state.tuningPickerVisible || state.editor.visible,
                modifier = Modifier.fillMaxWidth(),
            )

            TargetValuesBlock(
                target = measurement.target,
                noteFirst = noteFirst,
                onSwap = { noteFirst = !noteFirst },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
            )

            TunerSettingsPanel(
                state = state,
                target = measurement.target,
                viewModel = viewModel,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            )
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
 * Pop-up informing the user that the tuner needs the microphone permission
 * to measure real audio. The confirm action launches the system permission
 * dialog unless the permission was denied permanently, in which case it
 * opens the application system settings instead.
 *
 * @param permanentlyDenied Whether the permission can only be changed in
 * system settings.
 * @param onRequest Invoked when the user asks to grant the permission.
 * @param onOpenSettings Invoked when the user opens the app system settings.
 * @param onDismiss Invoked when the pop-up is dismissed.
 */
@Composable
private fun MicrophonePermissionDialog(
    permanentlyDenied: Boolean,
    onRequest: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val title = stringResource(Res.string.tuner_mic_permission_title)
    val message = stringResource(Res.string.tuner_mic_permission_message)
    val requestLabel = stringResource(Res.string.tuner_mic_permission_request)
    val settingsLabel = stringResource(Res.string.tuner_mic_permission_open_settings)
    val cancelLabel = stringResource(Res.string.tuner_cancel)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = if (permanentlyDenied) onOpenSettings else onRequest) {
                Text(if (permanentlyDenied) settingsLabel else requestLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(cancelLabel)
            }
        },
    )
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
 * @param modifier Modifier for the section root.
 */
@Composable
private fun ScaleSection(
    state: TunerMeasurementState,
    paused: Boolean,
    modifier: Modifier = Modifier,
) {
    val inTune = state.status == TunerStatus.InTune
    var trail by remember { mutableStateOf<PersistentList<TrailPoint>>(persistentListOf()) }

    // Frame ticker that invalidates the draw phase so the trail can fade.
    // It only runs while there are live points to animate: with an empty
    // (or fully expired) trail or under a full-screen overlay the scale
    // would otherwise redraw ~60 times per second doing nothing.
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(trail, paused) {
        while (true) {
            if (paused || trail.isEmpty() || trail.all { it.mark.elapsedNow() > TRAIL_MAX_AGE }) break
            withFrameNanos { frame = it }
        }
    }

    // Record a new trail point on every measurement update while the
    // signal is present; expired head points and the size cap are pruned
    // in place, without copying the whole list.
    LaunchedEffect(state.centsOffset, state.status, state.targetNote) {
        if (state.status != TunerStatus.Silence) {
            var updated = trail
            var expired = 0
            for (point in updated) {
                if (point.mark.elapsedNow() > TRAIL_MAX_AGE) expired += 1 else break
            }
            repeat(expired) { updated = updated.removingAt(0) }
            if (updated.size >= TRAIL_MAX_POINTS) updated = updated.removingAt(0)
            trail = updated.adding(
                TrailPoint(
                    cents = state.centsOffset,
                    inTune = state.status == TunerStatus.InTune,
                    mark = TimeSource.Monotonic.markNow(),
                ),
            )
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

    BoxWithConstraints(modifier = modifier) {
        val widthPx = constraints.maxWidth.toFloat()

        Column(Modifier.fillMaxWidth()) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(ScaleCanvasHeight)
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

            // The displayed strings change on every interpolated frame;
            // their measured widths are cached per (text, style) because a
            // fresh text layout per frame would burn UI thread time.
            val textMeasurer = rememberTextMeasurer()
            val widthCache = remember { mutableMapOf<TextStyle, MutableMap<String, Float>>() }
            fun measuredWidth(text: String, style: TextStyle): Float {
                val byText = widthCache.getOrPut(style) { mutableMapOf() }
                return byText.getOrPut(text) {
                    textMeasurer.measure(text = text, style = style).size.width.toFloat()
                }
            }
            val offsetTextWidth = measuredWidth(offsetText, MaterialTheme.typography.titleMedium)
            val frequencyTextWidth = measuredWidth(frequencyText, MaterialTheme.typography.bodySmall)

            // Half of the widest line plus an edge padding: the block is
            // clamped so it always stays fully inside the screen even when
            // the marker sits at the very edge of the scale.
            val halfBlockWidth = maxOf(offsetTextWidth, frequencyTextWidth) / 2f +
                with(LocalDensity.current) { 8.dp.toPx() }
            val blockCenterX = (markerPosition * widthPx)
                .coerceIn(halfBlockWidth, widthPx - halfBlockWidth)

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
                                x = (blockCenterX - widthPx / 2f).roundToInt(),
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
 * @param onSwap Callback invoked on tap.
 * @param modifier Modifier for the block root.
 */
@Composable
private fun TargetValuesBlock(
    target: TunerTargetState,
    noteFirst: Boolean,
    onSwap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val swapLabel = stringResource(Res.string.swap_values)
    val targetLabel = stringResource(Res.string.target_note)
    val unitHz = stringResource(Res.string.unit_hz)
    val frequencyText = formatHertz(target.targetFrequency) + " " + unitHz
    val noteText = target.targetNote
    val hasNote = noteText != null
    val primaryText = if (hasNote && noteFirst) noteText else frequencyText
    val secondaryText = when {
        !hasNote -> null
        noteFirst -> frequencyText
        else -> noteText
    }
    val inTune = target.status == TunerStatus.InTune
    val primaryColor = if (inTune) AccentGreen else White
    val secondaryColor = if (inTune) AccentGreen.copy(alpha = 0.8f) else Gray

    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val secondaryWidth = secondaryText?.let {
        textMeasurer.measure(
            text = it,
            style = MaterialTheme.typography.titleSmall,
        ).size.width
    } ?: 0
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
 * width. The marker snaps to the center while the pitch is inside the threshold.
 *
 * @param state Current measurement state.
 * @return Marker position in the `0f..1f` range.
 */
private fun markerFraction(state: TunerMeasurementState): Float {
    if (state.status == TunerStatus.InTune) return 0.5f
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
    trail: List<TrailPoint>,
    markerFraction: Float,
) {
    val midY = size.height / 2f
    val inTune = state.status == TunerStatus.InTune
    val markerColor = if (inTune) AccentGreen else White

    // Thin ticks every 10 cents; zero is occupied by the target line.
    for (cents in -SCALE_RANGE_CENTS.toInt()..SCALE_RANGE_CENTS.toInt() step 10) {
        if (cents == 0) continue
        val x = centsToX(cents.toFloat())
        val halfHeight = if (cents % 50 == 0) {
            ScaleTickMajorHalfHeight
        } else {
            ScaleTickMinorHalfHeight
        }
        drawLine(
            color = DarkGray,
            start = Offset(x, midY - halfHeight.toPx()),
            end = Offset(x, midY + halfHeight.toPx()),
            strokeWidth = if (cents % 50 == 0) 1.5.dp.toPx() else 1.dp.toPx(),
        )
    }

    // Fixed target line at the scale center: vertically centered inside the
    // tick field, it visually joins the target values shown right below.
    drawLine(
        color = White.copy(alpha = 0.85f),
        start = Offset(size.width / 2f, midY - ScaleCenterLineHalfHeight.toPx()),
        end = Offset(size.width / 2f, midY + ScaleCenterLineHalfHeight.toPx()),
        strokeWidth = 2.dp.toPx(),
        cap = StrokeCap.Round,
    )

    // Fading trail: short vertical dashes with exponentially decaying
    // alpha; the dash height shrinks with the same factor (staying
    // vertically centered), so older points are both dimmer and shorter.
    for (point in trail) {
        val age = point.mark.elapsedNow()
        if (age > TRAIL_MAX_AGE) continue
        val alpha = exp(-age.inWholeMilliseconds / TRAIL_DECAY_TAU.inWholeMilliseconds.toFloat())
            .coerceIn(0f, 1f)
        if (alpha < 0.02f) continue
        val x = centsToX(point.cents)
        val dashHalf = ScaleTrailHalfHeight.toPx() * alpha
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
            start = Offset(markerX, midY - ScaleGlowHalfHeight.toPx()),
            end = Offset(markerX, midY + ScaleGlowHalfHeight.toPx()),
            strokeWidth = 12.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
    drawLine(
        color = markerColor,
        start = Offset(markerX, midY - ScaleMarkerHalfHeight.toPx()),
        end = Offset(markerX, midY + ScaleMarkerHalfHeight.toPx()),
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
 * Formats cents with an explicit sign for values above zero, e.g. `+7`, `-12`, `0`.
 *
 * @param cents Deviation in cents.
 * @return Formatted string without a unit suffix.
 */
internal fun formatCents(cents: Float): String {
    val value = cents.roundToInt()
    return if (value > 0) "+$value" else "$value"
}

/**
 * Formats a frequency with one decimal place, e.g. `441.2`.
 *
 * @param hertz Frequency in hertz.
 * @return Formatted string without a unit suffix.
 */
internal fun formatHertz(hertz: Float): String {
    val scaled = (hertz * 10f).roundToInt()
    val whole = scaled / 10
    val fraction = abs(scaled % 10)
    return "$whole.$fraction"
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
            viewModel = null,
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
