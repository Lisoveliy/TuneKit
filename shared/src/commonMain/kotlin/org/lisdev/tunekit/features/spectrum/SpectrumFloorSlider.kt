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
import tunekit.shared.generated.resources.spectrum_floor_description

/** Invisible hit width of the full-height floor slider. */
private val FloorSliderHitWidth = 44.dp

/**
 * Invisible full-height vertical scale-floor slider overlaid on the left
 * edge of the visualization pane.
 *
 * Touching or dragging along Y changes the bottom of the dBFS scale: the top
 * of the pane maps to [SpectrumSettings.FLOOR_MAX_DB] and the bottom to
 * [SpectrumSettings.FLOOR_MIN_DB]. Every update goes through
 * [onFloorChange], which snaps the value to the 5 dB step through
 * [SpectrumSettings.withFloorDb]. The slider draws nothing and has no value
 * label; it only reserves an accessible hit area and semantics.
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
    var dragValue by remember { mutableFloatStateOf(floorDb) }
    var heightPx by remember { mutableIntStateOf(0) }
    val range = SpectrumSettings.FLOOR_MAX_DB - SpectrumSettings.FLOOR_MIN_DB
    val description = stringResource(Res.string.spectrum_floor_description)

    fun floorFromY(y: Float): Float {
        if (heightPx <= 0) return currentFloor
        val fraction = (1f - y / heightPx).coerceIn(0f, 1f)
        return SpectrumSettings.FLOOR_MIN_DB + fraction * range
    }

    Box(
        modifier = modifier
            .width(FloorSliderHitWidth)
            .fillMaxHeight()
            .onSizeChanged { heightPx = it.height }
            .semantics { contentDescription = description }
            .pointerInput(heightPx, enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onTap = { offset ->
                        currentOnFloorChange(floorFromY(offset.y))
                    },
                )
            }
            .pointerInput(heightPx, enabled) {
                if (!enabled) return@pointerInput
                detectVerticalDragGestures(
                    onDragStart = {
                        dragValue = currentFloor
                    },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        if (heightPx > 0) {
                            val deltaFloor = -(dragAmount / heightPx) * range
                            dragValue = (dragValue + deltaFloor)
                                .coerceIn(SpectrumSettings.FLOOR_MIN_DB, SpectrumSettings.FLOOR_MAX_DB)
                            currentOnFloorChange(dragValue)
                        }
                    },
                )
            },
    )
}
