package org.lisdev.tunekit.features.spectrum

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.lisdev.tunekit.core.settings.SpectrumSettings
import org.lisdev.tunekit.ui.theme.DarkGray
import org.lisdev.tunekit.ui.theme.White
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.spectrum_floor_description
import tunekit.shared.generated.resources.spectrum_floor_value
import kotlin.math.roundToInt

/** Width of the floor slider overlay. */
private val FloorSliderWidth = 78.dp

/** Height of the floor slider overlay. */
private val FloorSliderHeight = 160.dp

/** Vertical padding of the slider track inside the overlay. */
private val FloorTrackPadding = 10.dp

/** Horizontal position of the slider track inside the overlay. */
private val FloorTrackOffset = 14.dp

/** Alpha of the slider in its idle state. */
private const val FLOOR_IDLE_ALPHA = 0.35f

/** Alpha of the slider while touched. */
private const val FLOOR_ACTIVE_ALPHA = 1f

/**
 * Semi-transparent vertical scale-floor slider overlaid on the left edge of
 * the visualization area.
 *
 * Dragging up raises the floor (towards -40 dBFS) and dragging down lowers
 * it (towards -120 dBFS); tapping the track jumps to the tapped value. Every
 * update goes through [onFloorChange], which snaps the value to the 5 dB
 * step through [SpectrumSettings.withFloorDb]. The slider is faint at rest
 * and brightens while being touched or dragged.
 *
 * @param floorDb Current floor in dBFS.
 * @param onFloorChange Callback invoked with the requested floor in dBFS.
 * @param enabled Whether the slider accepts gestures; disabled while a
 * recording locks the analysis parameters.
 * @param modifier Modifier for the overlay root.
 */
@Composable
internal fun SpectrumFloorSlider(
    floorDb: Float,
    onFloorChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val currentFloor by rememberUpdatedState(floorDb)
    val currentOnFloorChange by rememberUpdatedState(onFloorChange)
    var pressActive by remember { mutableStateOf(false) }
    var dragActive by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(floorDb) }
    var heightPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val trackPaddingPx = with(density) { FloorTrackPadding.toPx() }
    val trackOffsetPx = with(density) { FloorTrackOffset.toPx() }
    val labelOffsetPx = with(density) { 22.dp.toPx() }
    val range = SpectrumSettings.FLOOR_MAX_DB - SpectrumSettings.FLOOR_MIN_DB
    val alpha by animateFloatAsState(
        targetValue = if (pressActive || dragActive) FLOOR_ACTIVE_ALPHA else FLOOR_IDLE_ALPHA,
        label = "spectrum-floor-alpha",
    )
    val valueText = stringResource(
        Res.string.spectrum_floor_value,
        formatFloorDb(floorDb),
    )
    val description = stringResource(Res.string.spectrum_floor_description)

    fun floorFromY(y: Float): Float {
        if (heightPx <= 0 || floorDb.isNaN()) return currentFloor
        val top = trackPaddingPx
        val bottom = (heightPx - trackPaddingPx).coerceAtLeast(top + 1f)
        val fraction = (1f - (y - top) / (bottom - top)).coerceIn(0f, 1f)
        return SpectrumSettings.FLOOR_MIN_DB + fraction * range
    }

    Box(
        modifier = modifier
            .width(FloorSliderWidth)
            .height(FloorSliderHeight)
            .onSizeChanged { heightPx = it.height }
            .semantics { contentDescription = "$description $valueText" }
            .pointerInput(heightPx, enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = {
                        pressActive = true
                        try {
                            tryAwaitRelease()
                        } finally {
                            pressActive = false
                        }
                    },
                    onTap = { offset ->
                        currentOnFloorChange(floorFromY(offset.y))
                    },
                )
            }
            .pointerInput(heightPx, enabled) {
                if (!enabled) return@pointerInput
                detectVerticalDragGestures(
                    onDragStart = {
                        dragActive = true
                        dragValue = currentFloor
                    },
                    onDragEnd = { dragActive = false },
                    onDragCancel = { dragActive = false },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        if (heightPx > 0) {
                            val top = trackPaddingPx
                            val bottom = (heightPx - trackPaddingPx).coerceAtLeast(top + 1f)
                            val deltaFloor = -(dragAmount / (bottom - top)) * range
                            dragValue = (dragValue + deltaFloor)
                                .coerceIn(SpectrumSettings.FLOOR_MIN_DB, SpectrumSettings.FLOOR_MAX_DB)
                            currentOnFloorChange(dragValue)
                        }
                    },
                )
            },
    ) {
        // Draw the track and thumb scaled by the idle/active alpha.
        val fraction = (
            (floorDb.coerceIn(SpectrumSettings.FLOOR_MIN_DB, SpectrumSettings.FLOOR_MAX_DB) -
                SpectrumSettings.FLOOR_MIN_DB) / range
            )
        Canvas(modifier = Modifier.matchParentSize()) {
            val top = trackPaddingPx
            val bottom = size.height - trackPaddingPx
            val x = trackOffsetPx
            drawLine(
                color = DarkGray.copy(alpha = alpha),
                start = Offset(x, top),
                end = Offset(x, bottom),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
            val thumbY = bottom - fraction * (bottom - top)
            drawLine(
                color = White.copy(alpha = alpha),
                start = Offset(x - 6.dp.toPx(), thumbY),
                end = Offset(x + 6.dp.toPx(), thumbY),
                strokeWidth = 3.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
        // Value label positioned next to the thumb.
        val thumbY = (heightPx - trackPaddingPx - fraction * (heightPx - 2 * trackPaddingPx))
        val labelY = (thumbY - with(density) { 8.dp.toPx() }).roundToInt()
            .coerceIn(0, (heightPx - with(density) { 16.dp.toPx() }).roundToInt().coerceAtLeast(0))
        Text(
            text = valueText,
            color = White.copy(alpha = alpha),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.offset {
                IntOffset(labelOffsetPx.roundToInt(), labelY)
            },
        )
    }
}
