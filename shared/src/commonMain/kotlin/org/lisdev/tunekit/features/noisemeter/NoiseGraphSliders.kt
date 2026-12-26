package org.lisdev.tunekit.features.noisemeter

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.lisdev.tunekit.core.settings.NoiseMeterSettings
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.noise_graph_floor_description
import tunekit.shared.generated.resources.noise_graph_window_description
import kotlin.math.roundToInt

/** Shared hit thickness of the invisible noise graph scale sliders. */
private val GraphSliderHitSize = 44.dp

/**
 * Invisible vertical graph-floor slider overlaid on the left edge of the
 * noise level graph, matching `SpectrumFloorSlider`.
 *
 * Touching or dragging along Y changes the bottom of the graph's dB SPL
 * scale: the top of the graph maps to [NoiseMeterSettings.GRAPH_FLOOR_MAX_DB]
 * and the bottom to [NoiseMeterSettings.GRAPH_FLOOR_MIN_DB]. Every update goes
 * through [onFloorDbChange], which snaps the value to the 5 dB step via
 * [NoiseMeterSettings.withGraphFloorDb]. The slider draws nothing and has no
 * value label; the Y grid labels of the graph update live while dragging.
 *
 * @param floorDb Current graph scale floor in dB SPL.
 * @param onFloorDbChange Callback invoked with the requested floor in dB SPL.
 * @param modifier Modifier for the overlay root.
 */
@Composable
internal fun NoiseGraphFloorSlider(floorDb: Float, onFloorDbChange: (Float) -> Unit, modifier: Modifier = Modifier) {
    val currentFloor by rememberUpdatedState(floorDb)
    val currentOnFloorChange by rememberUpdatedState(onFloorDbChange)
    var dragValue by remember { mutableFloatStateOf(floorDb) }
    var heightPx by remember { mutableIntStateOf(0) }
    val minFloor = NoiseMeterSettings.GRAPH_FLOOR_MIN_DB
    val maxFloor = NoiseMeterSettings.GRAPH_FLOOR_MAX_DB
    val range = maxFloor - minFloor
    val description = stringResource(Res.string.noise_graph_floor_description)

    fun floorFromY(y: Float): Float {
        if (heightPx <= 0) return currentFloor
        val fraction = (1f - y / heightPx).coerceIn(0f, 1f)
        return minFloor + fraction * range
    }

    Box(
        modifier = modifier
            .width(GraphSliderHitSize)
            .fillMaxHeight()
            .onSizeChanged { heightPx = it.height }
            .semantics { contentDescription = description }
            .pointerInput(heightPx) {
                detectTapGestures(
                    onTap = { offset -> currentOnFloorChange(floorFromY(offset.y)) },
                )
            }
            .pointerInput(heightPx) {
                detectVerticalDragGestures(
                    onDragStart = { dragValue = currentFloor },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        if (heightPx > 0) {
                            val deltaFloor = -(dragAmount / heightPx) * range
                            dragValue = (dragValue + deltaFloor).coerceIn(minFloor, maxFloor)
                            currentOnFloorChange(dragValue)
                        }
                    },
                )
            },
    )
}

/**
 * Invisible horizontal graph-window slider overlaid on the bottom edge of the
 * noise level graph, the horizontal counterpart of [NoiseGraphFloorSlider].
 *
 * Touching or dragging along X changes the visible history window from
 * [NoiseMeterSettings.GRAPH_WINDOW_MIN_SECONDS] on the left to
 * [NoiseMeterSettings.GRAPH_WINDOW_MAX_SECONDS] on the right in whole
 * seconds. Every update goes through [onWindowSecondsChange], which clamps
 * the value. The slider draws nothing and has no value label; the time labels
 * of the graph update live while dragging.
 *
 * @param windowSeconds Current visible graph window in seconds.
 * @param onWindowSecondsChange Callback invoked with the requested window in
 * seconds.
 * @param modifier Modifier for the overlay root.
 */
@Composable
internal fun NoiseGraphWindowSlider(
    windowSeconds: Int,
    onWindowSecondsChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentSeconds by rememberUpdatedState(windowSeconds)
    val currentOnWindowChange by rememberUpdatedState(onWindowSecondsChange)
    var dragValue by remember { mutableFloatStateOf(windowSeconds.toFloat()) }
    var widthPx by remember { mutableIntStateOf(0) }
    val minSeconds = NoiseMeterSettings.GRAPH_WINDOW_MIN_SECONDS.toFloat()
    val maxSeconds = NoiseMeterSettings.GRAPH_WINDOW_MAX_SECONDS.toFloat()
    val range = maxSeconds - minSeconds
    val description = stringResource(Res.string.noise_graph_window_description)

    fun secondsFromX(x: Float): Int {
        if (widthPx <= 0) return currentSeconds
        val fraction = (x / widthPx).coerceIn(0f, 1f)
        return (minSeconds + fraction * range).roundToInt()
            .coerceIn(
                NoiseMeterSettings.GRAPH_WINDOW_MIN_SECONDS,
                NoiseMeterSettings.GRAPH_WINDOW_MAX_SECONDS,
            )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(GraphSliderHitSize)
            .onSizeChanged { widthPx = it.width }
            .semantics { contentDescription = description }
            .pointerInput(widthPx) {
                detectTapGestures(
                    onTap = { offset -> currentOnWindowChange(secondsFromX(offset.x)) },
                )
            }
            .pointerInput(widthPx) {
                detectHorizontalDragGestures(
                    onDragStart = { dragValue = currentSeconds.toFloat() },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        if (widthPx > 0) {
                            val deltaSeconds = (dragAmount / widthPx) * range
                            dragValue = (dragValue + deltaSeconds).coerceIn(minSeconds, maxSeconds)
                            currentOnWindowChange(dragValue.roundToInt())
                        }
                    },
                )
            },
    )
}
