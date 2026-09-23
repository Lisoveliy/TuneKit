package org.lisdev.tunekit.features.tuner

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import org.jetbrains.compose.resources.stringResource
import org.lisdev.tunekit.ui.theme.AccentGreen
import org.lisdev.tunekit.ui.theme.DarkGray
import org.lisdev.tunekit.ui.theme.Gray
import org.lisdev.tunekit.ui.theme.TuneKitTheme
import org.lisdev.tunekit.ui.theme.White
import org.lisdev.tunekit.ui.theme.rememberFiraCodeFontFamily
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.current_frequency
import tunekit.shared.generated.resources.current_offset
import tunekit.shared.generated.resources.settings
import tunekit.shared.generated.resources.swap_values
import tunekit.shared.generated.resources.target_note
import tunekit.shared.generated.resources.tuner_hint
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

/** Exponential decay time constant of the marker trail alpha. */
private val TRAIL_DECAY_TAU = 450.milliseconds

/** Maximum age of a trail point before it is removed from the list. */
private val TRAIL_MAX_AGE = 1.5.seconds

/** Maximum number of trail points kept in memory. */
private const val TRAIL_MAX_POINTS = 200

/**
 * Sample tuner state rendered inside Compose previews.
 *
 * The preview renderer (layoutlib) has no functional `Dispatchers.Main`, so a
 * live [TunerViewModel] with its mock measurement loop cannot run there.
 */
private val PreviewTunerUiState = TunerUiState(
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
 * Layout top to bottom: settings button, scale with the marker and its fading
 * trail, current values block that follows the marker, centered target values
 * block (tap to swap note and frequency), and a minimal hint at the bottom.
 *
 * @param modifier Modifier for the screen root.
 */
@Composable
fun TunerScreen(
    modifier: Modifier = Modifier,
) {
    val state = rememberTunerUiState()
    var noteFirst by rememberSaveable { mutableStateOf(true) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
    ) {
        SettingsRow()

        ScaleSection(
            state = state,
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.45f),
        )

        TargetValuesBlock(
            state = state,
            noteFirst = noteFirst,
            onSwap = { noteFirst = !noteFirst },
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp),
        )

        Spacer(Modifier.weight(1f))

        Text(
            text = stringResource(Res.string.tuner_hint),
            color = Gray,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp),
        )
    }
}

/** Top-right corner row holding the settings (gear) button. */
@Composable
private fun SettingsRow() {
    val settingsLabel = stringResource(Res.string.settings)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        IconButton(
            onClick = {
                // Settings screen is implemented in a later roadmap step.
            },
            modifier = Modifier.semantics {
                contentDescription = settingsLabel
            },
        ) {
            Text(
                text = "⚙",
                color = Gray,
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
}

/**
 * Scale area: the horizontal cents scale with ticks, center note mark,
 * moving marker with fading trail, and the current values block that
 * follows the marker horizontally.
 *
 * @param state Current tuner state.
 * @param modifier Modifier for the section root.
 */
@Composable
private fun ScaleSection(
    state: TunerUiState,
    modifier: Modifier = Modifier,
) {
    val inTune = state.status == TunerStatus.InTune
    val textMeasurer = rememberTextMeasurer()
    val fontFamily = rememberFiraCodeFontFamily()
    var trail by remember { mutableStateOf(emptyList<TrailPoint>()) }

    // Frame ticker that invalidates the draw phase so the trail can decay.
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos { frame = it }
        }
    }

    // Record a new trail point on every state change while signal is present.
    LaunchedEffect(state.centsOffset, state.status, state.targetNote) {
        if (state.status != TunerStatus.Silence) {
            val now = TimeSource.Monotonic.markNow()
            val fresh = trail.filter { it.mark.elapsedNow() <= TRAIL_MAX_AGE }
            val kept = if (fresh.size >= TRAIL_MAX_POINTS) {
                fresh.takeLast(TRAIL_MAX_POINTS - 1)
            } else {
                fresh
            }
            trail = kept + TrailPoint(
                cents = state.centsOffset,
                inTune = state.status == TunerStatus.InTune,
                mark = now,
            )
        }
    }

    val offsetText =
        formatCents(state.centsOffset) + " " + stringResource(Res.string.unit_cents)
    val frequencyText =
        formatHertz(state.currentFrequency) + " " + stringResource(Res.string.unit_hz)
    val currentColor = if (inTune) AccentGreen else White
    val offsetLabel = stringResource(Res.string.current_offset)
    val frequencyLabel = stringResource(Res.string.current_frequency)
    val scaleLabel = stringResource(Res.string.tuner_scale)

    BoxWithConstraints(modifier = modifier) {
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        val markerFraction = markerFraction(state)

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .semantics { contentDescription = scaleLabel },
        ) {
            // Read the frame counter so the canvas redraws every frame.
            @Suppress("UNUSED_EXPRESSION")
            frame
            drawTunerScale(
                state = state,
                textMeasurer = textMeasurer,
                fontFamily = fontFamily,
                trail = trail,
                markerFraction = markerFraction,
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset {
                    IntOffset(
                        x = ((markerFraction - 0.5f) * widthPx).roundToInt(),
                        y = (heightPx * 0.68f).roundToInt(),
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

/**
 * Centered target values block: target note and target frequency.
 * Tapping the block swaps the order of the two values.
 *
 * @param state Current tuner state.
 * @param noteFirst Whether the note is displayed before the frequency.
 * @param onSwap Callback invoked on tap.
 * @param modifier Modifier for the block root.
 */
@Composable
private fun TargetValuesBlock(
    state: TunerUiState,
    noteFirst: Boolean,
    onSwap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val swapLabel = stringResource(Res.string.swap_values)
    val targetLabel = stringResource(Res.string.target_note)
    val unitHz = stringResource(Res.string.unit_hz)
    val frequencyText = formatHertz(state.targetFrequency) + " " + unitHz

    Row(
        modifier = modifier
            .clickable(onClick = onSwap)
            .semantics {
                contentDescription = "$swapLabel: $targetLabel ${state.targetNote} $frequencyText"
            },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (noteFirst) {
            Text(
                text = state.targetNote,
                color = White,
                style = MaterialTheme.typography.displayMedium,
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = frequencyText,
                color = Gray,
                style = MaterialTheme.typography.titleSmall,
            )
        } else {
            Text(
                text = frequencyText,
                color = Gray,
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = state.targetNote,
                color = White,
                style = MaterialTheme.typography.displayMedium,
            )
        }
    }
}

/**
 * Computes the horizontal position of the marker as a fraction of the scale
 * width. The marker snaps to the center while the pitch is inside the threshold.
 *
 * @param state Current tuner state.
 * @return Marker position in the `0f..1f` range.
 */
private fun markerFraction(state: TunerUiState): Float {
    if (state.status == TunerStatus.InTune) return 0.5f
    return ((state.centsOffset + SCALE_RANGE_CENTS) / (2f * SCALE_RANGE_CENTS))
        .coerceIn(0f, 1f)
}

/**
 * Draws the scale: base line, ticks, center note label, fading trail,
 * and the marker with a green glow while inside the threshold.
 *
 * @param state Current tuner state.
 * @param textMeasurer Text measurer for the center note label.
 * @param fontFamily Font family used for the center note label.
 * @param trail Immutable list of historical marker samples for the fading trail.
 * @param markerFraction Horizontal marker position in `0f..1f`.
 */
private fun DrawScope.drawTunerScale(
    state: TunerUiState,
    textMeasurer: TextMeasurer,
    fontFamily: FontFamily,
    trail: List<TrailPoint>,
    markerFraction: Float,
) {
    val lineY = size.height * 0.40f
    val inTune = state.status == TunerStatus.InTune
    val markerColor = if (inTune) AccentGreen else White

    // Base line of the scale: continuous, vector, no "teeth".
    drawLine(
        color = White.copy(alpha = 0.85f),
        start = Offset(0f, lineY),
        end = Offset(size.width, lineY),
        strokeWidth = 2.dp.toPx(),
        cap = StrokeCap.Round,
    )

    // Thin ticks every 10 cents; slightly taller at the boundaries and zero.
    for (cents in -SCALE_RANGE_CENTS.toInt()..SCALE_RANGE_CENTS.toInt() step 10) {
        val x = centsToX(cents.toFloat())
        val halfHeight = if (cents % 50 == 0) 12.dp.toPx() else 7.dp.toPx()
        drawLine(
            color = DarkGray,
            start = Offset(x, lineY - halfHeight),
            end = Offset(x, lineY + halfHeight),
            strokeWidth = if (cents == 0) 1.5.dp.toPx() else 1.dp.toPx(),
        )
    }

    // Center mark: the exact target note label above the scale center.
    val noteLayout = textMeasurer.measure(
        text = AnnotatedString(state.targetNote),
        style = TextStyle(
            color = Gray,
            fontSize = 12.sp,
            fontFamily = fontFamily,
            fontWeight = FontWeight.Medium,
        ),
    )
    drawText(
        textLayoutResult = noteLayout,
        topLeft = Offset(
            x = (size.width - noteLayout.size.width) / 2f,
            y = lineY - 16.dp.toPx() - noteLayout.size.height,
        ),
    )

    // Fading trail: short vertical dashes with exponentially decaying alpha.
    for (point in trail) {
        val age = point.mark.elapsedNow()
        if (age > TRAIL_MAX_AGE) continue
        val alpha = exp(-age.inWholeMilliseconds / TRAIL_DECAY_TAU.inWholeMilliseconds.toFloat())
            .coerceIn(0f, 1f)
        if (alpha < 0.02f) continue
        val x = centsToX(point.cents)
        val dashHalf = 9.dp.toPx()
        drawLine(
            color = (if (point.inTune) AccentGreen else White).copy(alpha = alpha),
            start = Offset(x, lineY - dashHalf),
            end = Offset(x, lineY + dashHalf),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }

    // Marker: vertical pointer that glows green while inside the threshold.
    val markerX = fractionToX(markerFraction)
    if (inTune) {
        drawLine(
            color = AccentGreen.copy(alpha = 0.30f),
            start = Offset(markerX, lineY - 34.dp.toPx()),
            end = Offset(markerX, lineY + 34.dp.toPx()),
            strokeWidth = 12.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
    drawLine(
        color = markerColor,
        start = Offset(markerX, lineY - 30.dp.toPx()),
        end = Offset(markerX, lineY + 30.dp.toPx()),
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
