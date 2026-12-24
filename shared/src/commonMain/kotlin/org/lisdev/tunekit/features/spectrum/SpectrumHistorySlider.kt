package org.lisdev.tunekit.features.spectrum

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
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
import org.lisdev.tunekit.core.settings.SpectrumSettings
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.spectrum_history_description
import kotlin.math.roundToInt

/** Invisible hit width of the full-height map-history slider. */
private val HistorySliderHitWidth = 44.dp

/**
 * Invisible full-height vertical map-history slider overlaid on the left
 * edge of the waterfall map pane, matching the scale-floor slider of the
 * spectrum graph.
 *
 * Touching or dragging along Y changes the visible map history from
 * [SpectrumSettings.MAP_HISTORY_MIN_SECONDS] at the bottom to
 * [SpectrumSettings.MAP_HISTORY_MAX_SECONDS] at the top in whole seconds.
 * Every update goes through [onHistoryChange], which clamps and snaps the
 * value. The slider draws nothing and has no value label; the time grid
 * labels of the map update live while dragging. It is disabled while a
 * recording locks the spectrum controls.
 *
 * @param mapHistorySeconds Current visible map history in seconds.
 * @param onHistoryChange Callback invoked with the requested history in
 * seconds.
 * @param enabled Whether the slider accepts gestures; disabled while a
 * recording is active.
 * @param modifier Modifier for the overlay root.
 */
@Composable
internal fun SpectrumHistorySlider(
    mapHistorySeconds: Int,
    onHistoryChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val currentSeconds by rememberUpdatedState(mapHistorySeconds)
    val currentOnHistoryChange by rememberUpdatedState(onHistoryChange)
    var dragValue by remember { mutableFloatStateOf(mapHistorySeconds.toFloat()) }
    var heightPx by remember { mutableIntStateOf(0) }
    val minSeconds = SpectrumSettings.MAP_HISTORY_MIN_SECONDS.toFloat()
    val maxSeconds = SpectrumSettings.MAP_HISTORY_MAX_SECONDS.toFloat()
    val range = maxSeconds - minSeconds
    val description = stringResource(Res.string.spectrum_history_description)

    fun secondsFromY(y: Float): Int {
        if (heightPx <= 0) return currentSeconds
        val fraction = (1f - y / heightPx).coerceIn(0f, 1f)
        return (minSeconds + fraction * range).roundToInt()
            .coerceIn(SpectrumSettings.MAP_HISTORY_MIN_SECONDS, SpectrumSettings.MAP_HISTORY_MAX_SECONDS)
    }

    Box(
        modifier = modifier
            .width(HistorySliderHitWidth)
            .fillMaxHeight()
            .onSizeChanged { heightPx = it.height }
            .semantics { contentDescription = description }
            .pointerInput(heightPx, enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onTap = { offset ->
                        currentOnHistoryChange(secondsFromY(offset.y))
                    },
                )
            }
            .pointerInput(heightPx, enabled) {
                if (!enabled) return@pointerInput
                detectVerticalDragGestures(
                    onDragStart = {
                        dragValue = currentSeconds.toFloat()
                    },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        if (heightPx > 0) {
                            val deltaSeconds = -(dragAmount / heightPx) * range
                            dragValue = (dragValue + deltaSeconds).coerceIn(minSeconds, maxSeconds)
                            currentOnHistoryChange(dragValue.roundToInt())
                        }
                    },
                )
            },
    )
}
