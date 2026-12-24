package org.lisdev.tunekit.features.spectrum

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.lisdev.tunekit.core.audio.AudioFormatSpec
import org.lisdev.tunekit.core.dsp.FrequencyAxis
import org.lisdev.tunekit.core.settings.SpectrumSettings
import org.lisdev.tunekit.core.settings.SpectrumViewMode
import org.lisdev.tunekit.ui.theme.AccentGreen
import org.lisdev.tunekit.ui.theme.DarkGray
import org.lisdev.tunekit.ui.theme.Gray
import org.lisdev.tunekit.ui.theme.White
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.spectrum_plot_description
import kotlin.math.abs
import kotlin.math.roundToInt

/** Pixel-column sampling step of the drawn spectrum and hold polylines. */
private const val GRAPH_COLUMN_STEP = 4

/**
 * Spectrum graph: frequency on X (Log or Linear axis), level in dBFS on Y
 * (0 at the top, the scale floor at the bottom).
 *
 * The grid is DarkGray with Gray labels, the area under the current curve is
 * filled with a translucent gray, the spectrum is a smooth white polyline
 * interpolated between FFT bins, the main peak marker is AccentGreen, the
 * peak hold is semi-transparent white and the active cursor is a vertical
 * translucent white line. The graph interpolates between the last two
 * analysis frames through [holder] and redraws only when [tick] or
 * [renderVersion] changes or its inputs change.
 *
 * Tapping sets/toggles the cursor; a horizontal drag moves an existing
 * cursor relatively (without teleporting to the touch point).
 *
 * @param settings Current spectrum settings.
 * @param ui Current slow UI state.
 * @param holder Frame interpolation holder.
 * @param tick Display ticker state invalidating the draw phase.
 * @param renderVersion Render invalidation counter bumped on new frames.
 * @param textMeasurer Shared text measurer.
 * @param onTapFrequency Callback invoked with the frequency of a tap or
 * long press on the graph.
 * @param onDragFrequency Callback invoked with the frequency while dragging
 * the cursor across the graph.
 * @param frozen Frozen graph snapshot shown while the Hold freeze is active,
 * or `null` for live frames.
 * @param modifier Modifier for the graph root.
 * @param bottomInset Bottom label area height; reduced in compact panes.
 * @param showFrequencyLabels Whether the bottom frequency tick labels are
 * drawn; the grid lines are always drawn.
 */
@Composable
internal fun SpectrumGraphView(
    settings: SpectrumSettings,
    ui: SpectrumUiState,
    holder: SpectrumAnimationHolder,
    tick: State<Long>,
    renderVersion: State<Int>,
    textMeasurer: TextMeasurer,
    onTapFrequency: (Float) -> Unit,
    onDragFrequency: (Float) -> Unit = onTapFrequency,
    frozen: FrozenSpectrumSnapshot? = null,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 22.dp,
    showFrequencyLabels: Boolean = true,
) {
    val scale = settings.scale.toAxisScale()
    val axis = remember(scale) { FrequencyAxis(scale) }
    val floorDb = settings.floorDb
    val dbLevels = remember(floorDb) { dbGridLevels(floorDb) }
    val freqTicks = remember(scale) { frequencyAxisTicks(scale) }
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = Gray)
    val dbLayouts = remember(dbLevels, labelStyle, textMeasurer) {
        dbLevels.map { level -> textMeasurer.measure(formatDbfsTick(level), labelStyle) }
    }
    val freqLayouts = remember(freqTicks, labelStyle, textMeasurer) {
        freqTicks.map { hz -> textMeasurer.measure(formatFrequencyTick(hz), labelStyle) }
    }
    val description = stringResource(Res.string.spectrum_plot_description)
    val density = LocalDensity.current
    val leftInsetPx = with(density) { 40.dp.toPx() }
    val rightInsetPx = with(density) { 10.dp.toPx() }
    val topInsetPx = with(density) { 12.dp.toPx() }
    val bottomInsetPx = with(density) { bottomInset.toPx() }
    val labelGapPx = with(density) { 4.dp.toPx() }
    val labelTopGapPx = with(density) { 2.dp.toPx() }
    val currentOnTapFrequency by rememberUpdatedState(onTapFrequency)
    val currentOnDragFrequency by rememberUpdatedState(onDragFrequency)
    val currentCursor by rememberUpdatedState(ui.cursor)

    var widthPx by remember { mutableIntStateOf(0) }
    var heightPx by remember { mutableIntStateOf(0) }
    val fftSize = settings.fftSize.samples
    val plotWidthPx = (widthPx - leftInsetPx - rightInsetPx).roundToInt().coerceAtLeast(1)
    val columnMap = remember(plotWidthPx, fftSize, scale, widthPx) {
        if (widthPx > 0) {
            buildSpectrumColumnMap(
                width = plotWidthPx,
                fftSize = fftSize,
                sampleRate = AudioFormatSpec.SAMPLE_RATE,
                scale = scale,
            )
        } else {
            null
        }
    }
    val tracePath = remember { Path() }
    val fillPath = remember { Path() }
    val holdPath = remember { Path() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged {
                widthPx = it.width
                heightPx = it.height
            }
            .semantics { contentDescription = description }
            .pointerInput(widthPx, heightPx, scale) {
                fun frequencyAt(x: Float): Float? {
                    if (widthPx <= 0) return null
                    val left = leftInsetPx
                    val right = widthPx - rightInsetPx
                    if (right <= left) return null
                    val fraction = ((x - left) / (right - left)).coerceIn(0f, 1f)
                    return axis.frequencyAt(fraction)
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val pointerId = down.id
                    var moved = false
                    var dragging = false
                    var dragStartFraction = 0f
                    var dragStartX = 0f
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                        val delta = change.position - down.position
                        if (!moved && delta.getDistance() > viewConfiguration.touchSlop) {
                            moved = true
                        }
                        if (!dragging && moved && abs(delta.x) >= abs(delta.y)) {
                            val cursor = currentCursor
                            if (cursor != null) {
                                dragging = true
                                dragStartFraction = axis.fractionOf(cursor.frequencyHz)
                                dragStartX = down.position.x
                            }
                        }
                        if (dragging) {
                            val left = leftInsetPx
                            val right = widthPx - rightInsetPx
                            if (right > left) {
                                val deltaFraction = (change.position.x - dragStartX) / (right - left)
                                val fraction = (dragStartFraction + deltaFraction).coerceIn(0f, 1f)
                                currentOnDragFrequency(axis.frequencyAt(fraction))
                            }
                            change.consume()
                        }
                        if (!change.pressed) {
                            if (!moved && !dragging) {
                                frequencyAt(change.position.x)?.let(currentOnTapFrequency)
                            }
                            break
                        }
                    }
                }
            },
    ) {
        // Static grid and labels: cached in its own render layer, not
        // re-recorded on display ticks or fast-state recompositions.
        Canvas(modifier = Modifier.fillMaxSize().graphicsLayer()) {
            val plotLeft = leftInsetPx
            val plotRight = size.width - rightInsetPx
            val plotTop = topInsetPx
            val plotBottom = size.height - bottomInsetPx
            if (plotRight <= plotLeft || plotBottom <= plotTop) return@Canvas
            val plotWidth = plotRight - plotLeft
            val plotHeight = plotBottom - plotTop
            val floor = floorDb.coerceIn(SpectrumSettings.FLOOR_MIN_DB, SpectrumSettings.FLOOR_MAX_DB)
            val dbSpan = 0f - floor
            fun yFor(level: Float): Float {
                val clamped = level.coerceIn(floor, 0f)
                return plotTop + ((0f - clamped) / dbSpan) * plotHeight
            }

            dbLevels.forEachIndexed { index, level ->
                val y = yFor(level)
                drawLine(
                    color = DarkGray,
                    start = Offset(plotLeft, y),
                    end = Offset(plotRight, y),
                    strokeWidth = 1f,
                )
                val layout = dbLayouts[index]
                val textX = (plotLeft - labelGapPx - layout.size.width).coerceAtLeast(0f)
                drawText(layout, topLeft = Offset(textX, y - layout.size.height / 2f))
            }

            freqTicks.forEachIndexed { index, hz ->
                val x = plotLeft + axis.fractionOf(hz) * plotWidth
                drawLine(
                    color = DarkGray,
                    start = Offset(x, plotTop),
                    end = Offset(x, plotBottom),
                    strokeWidth = 1f,
                )
                if (showFrequencyLabels && bottomInsetPx > 0f) {
                    val layout = freqLayouts[index]
                    val textX = (x - layout.size.width / 2f)
                        .coerceIn(0f, (size.width - layout.size.width).coerceAtLeast(0f))
                    drawText(layout, topLeft = Offset(textX, plotBottom + labelTopGapPx))
                }
            }
        }

        // Dynamic spectrum, peak hold, marker and cursor.
        Canvas(modifier = Modifier.fillMaxSize().graphicsLayer()) {
            if (frozen == null) {
                @Suppress("UNUSED_EXPRESSION")
                tick.value
            }
            @Suppress("UNUSED_EXPRESSION")
            renderVersion.value

            val plotLeft = leftInsetPx
            val plotRight = size.width - rightInsetPx
            val plotTop = topInsetPx
            val plotBottom = size.height - bottomInsetPx
            if (plotRight <= plotLeft || plotBottom <= plotTop) return@Canvas
            val plotWidth = plotRight - plotLeft
            val plotHeight = plotBottom - plotTop
            val floor = floorDb.coerceIn(SpectrumSettings.FLOOR_MIN_DB, SpectrumSettings.FLOOR_MAX_DB)
            val dbSpan = 0f - floor
            fun yFor(level: Float): Float {
                val clamped = level.coerceIn(floor, 0f)
                return plotTop + ((0f - clamped) / dbSpan) * plotHeight
            }

            clipRect(left = plotLeft, top = plotTop, right = plotRight, bottom = plotBottom) {
                val hasFrame = frozen != null || holder.hasFrame()
                val current = frozen?.levelsDb ?: holder.currentLevels()
                val previous = if (frozen != null) null else holder.previousLevels()
                val alpha = if (frozen != null) 1f else holder.interpolationAlpha()
                val columns = columnMap
                if (hasFrame && current.isNotEmpty() && columns != null) {
                    // Build the smooth curve at sampled pixel-column centers.
                    tracePath.reset()
                    fillPath.reset()
                    fillPath.moveTo(plotLeft, plotBottom + 1f)
                    var firstColumn = true
                    var lastX = plotLeft
                    for (column in 0 until columns.width step GRAPH_COLUMN_STEP) {
                        val level = columns.levelAt(column, previous, current, alpha)
                        val x = plotLeft + column + 0.5f
                        lastX = x
                        val y = yFor(level)
                        if (firstColumn) {
                            tracePath.moveTo(x, y)
                            fillPath.lineTo(x, y)
                            firstColumn = false
                        } else {
                            tracePath.lineTo(x, y)
                            fillPath.lineTo(x, y)
                        }
                    }
                    fillPath.lineTo(lastX, plotBottom + 1f)
                    fillPath.close()
                    drawPath(
                        path = fillPath,
                        color = Gray.copy(alpha = 0.18f),
                    )

                    // Peak hold: semi-transparent white polyline.
                    if (ui.holdEnabled) {
                        val hold = if (frozen != null) {
                            frozen.peakHold
                        } else {
                            holder.peakHoldSnapshot()
                        }
                        if (hold != null) {
                            val elapsed = if (frozen != null) {
                                frozen.holdElapsedSeconds
                            } else {
                                holder.holdElapsedSeconds()
                            }
                            holdPath.reset()
                            var firstHoldColumn = true
                            for (column in 0 until columns.width step GRAPH_COLUMN_STEP) {
                                val level = columns.peakHoldLevelAt(column, hold, elapsed)
                                val x = plotLeft + column + 0.5f
                                val y = yFor(level)
                                if (firstHoldColumn) {
                                    holdPath.moveTo(x, y)
                                    firstHoldColumn = false
                                } else {
                                    holdPath.lineTo(x, y)
                                }
                            }
                            drawPath(
                                path = holdPath,
                                color = White.copy(alpha = 0.4f),
                                style = Stroke(
                                    width = 1.2.dp.toPx(),
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round,
                                ),
                            )
                        }
                    }

                    // Current spectrum: white polyline.
                    drawPath(
                        path = tracePath,
                        color = White,
                        style = Stroke(
                            width = 1.5.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
                    )

                    // Main peak: AccentGreen vertical line and dot.
                    val peakFrequency = if (frozen != null) {
                        frozen.peakFrequencyHz
                    } else {
                        holder.displayPeakFrequency(alpha)
                    }
                    val peakLevel = if (frozen != null) {
                        frozen.peakLevelDb
                    } else {
                        holder.displayPeakLevel(alpha)
                    }
                    if (peakFrequency.isFinite() && peakFrequency > 0f) {
                        val peakX = plotLeft + axis.fractionOf(peakFrequency) * plotWidth
                        val peakY = yFor(peakLevel)
                        drawLine(
                            color = AccentGreen.copy(alpha = 0.7f),
                            start = Offset(peakX, plotTop),
                            end = Offset(peakX, plotBottom),
                            strokeWidth = 1.dp.toPx(),
                        )
                        drawCircle(
                            color = AccentGreen,
                            radius = 4.dp.toPx(),
                            center = Offset(peakX, peakY),
                        )
                    }
                }

                // Active cursor: vertical line, drawn only on the graph.
                val cursor = ui.cursor
                if (cursor != null && settings.viewMode != SpectrumViewMode.Map) {
                    val cursorX = plotLeft + axis.fractionOf(cursor.frequencyHz) * plotWidth
                    drawLine(
                        color = White.copy(alpha = 0.55f),
                        start = Offset(cursorX, plotTop),
                        end = Offset(cursorX, plotBottom),
                        strokeWidth = 1.dp.toPx(),
                    )
                }
            }
        }
    }
}
