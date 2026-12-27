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
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.lisdev.tunekit.core.audio.AudioFormatSpec
import org.lisdev.tunekit.core.dsp.FrequencyAxis
import org.lisdev.tunekit.core.dsp.FrequencyAxisScale
import org.lisdev.tunekit.core.settings.SpectrumDbfsScale
import org.lisdev.tunekit.core.settings.SpectrumSettings
import org.lisdev.tunekit.ui.theme.DarkGray
import org.lisdev.tunekit.ui.theme.Gray
import org.lisdev.tunekit.ui.theme.White
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.spectrum_map_description
import tunekit.shared.generated.resources.spectrum_time_tick
import kotlin.math.roundToInt

/** Downsampling factor of the map bitmap relative to the plot pixels. */
private const val MAP_DOWNSAMPLE = 3

/**
 * Largest frame interval animated by the waterfall scroll, seconds. The map
 * render spans the visible history plus this lag, so frames arrive from the
 * bottom edge instead of leaving an empty gap; longer gaps (a stalled stream)
 * snap straight to the newest row.
 */
private const val MAX_MAP_SCROLL_LAG_SECONDS = 0.25

/** Cache keys of the last raster uploaded into the map bitmap. */
private class MapBitmapStamp {
    var width: Int = -1
    var height: Int = -1
    var scale: FrequencyAxisScale? = null
    var dbfsScale: SpectrumDbfsScale? = null
    var floorDb: Float = Float.NaN
    var historySeconds: Float = Float.NaN
    var rowCount: Int = -1
    var newestRow: SpectrumMapRow? = null
}

/**
 * Waterfall map: frequency on X (same Log/Linear axis as the graph), time
 * on Y with the newest rows at the bottom and history scrolling upwards,
 * level encoded as monochrome black → gray → white (below the scale floor
 * is black).
 *
 * The map raster is produced by [SpectrumMapRenderCache] into an ARGB
 * buffer covering the visible history plus the maximum scroll lag, uploaded
 * to the platform bitmap and positioned from the lagging display clock of
 * [holder]: the newest row starts at the bottom edge and slides up over one
 * frame interval, so new rows enter smoothly without leaving an empty gap
 * or per-pixel Compose draw calls. Horizontal time grid lines with labels,
 * frequency grid lines and the crosshair cursor at the active frequency (and
 * selected row time, if any) are drawn over the raster.
 *
 * @param settings Current spectrum settings.
 * @param ui Current slow UI state with the active cursor.
 * @param fastState Live fast state whose map snapshot is read in the draw
 * phase, so incoming frames do not recompose the map host.
 * @param holder Frame interpolation holder.
 * @param tick Display ticker state invalidating the draw phase.
 * @param renderVersion Render invalidation counter bumped on new frames.
 * @param textMeasurer Shared text measurer.
 * @param onTapMap Callback invoked with the frequency and time of a tap or
 * long press on the map.
 * @param onDragMap Callback invoked with the frequency and optional time
 * while an existing map cursor is dragged.
 * @param modifier Modifier for the map root.
 * @param topInset Top label inset; reduced in compact panes.
 */
@Composable
internal fun SpectrumMapView(
    settings: SpectrumSettings,
    ui: SpectrumUiState,
    fastState: State<SpectrumFastState>,
    holder: SpectrumAnimationHolder,
    tick: State<Long>,
    renderVersion: State<Int>,
    textMeasurer: TextMeasurer,
    onTapMap: (Float, Double) -> Unit,
    onDragMap: (Float, Double?) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    topInset: Dp = 12.dp,
) {
    val scale = settings.scale.toAxisScale()
    val axis = remember(scale) { FrequencyAxis(scale) }
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = Gray)
    val description = stringResource(Res.string.spectrum_map_description)
    val historySeconds = settings.mapHistorySeconds
    val timeAges = remember(historySeconds) { timeGridAges(historySeconds) }
    val timeLabels = timeAges.map { age -> stringResource(Res.string.spectrum_time_tick, age) }
    val timeLayouts = remember(timeLabels, labelStyle, textMeasurer) {
        timeLabels.map { label -> textMeasurer.measure(label, labelStyle) }
    }
    val freqTicks = remember(scale) { frequencyAxisTicks(scale) }
    val freqLayouts = remember(freqTicks, labelStyle, textMeasurer) {
        freqTicks.map { hz -> textMeasurer.measure(formatFrequencyTick(hz), labelStyle) }
    }
    val density = LocalDensity.current
    val leftInsetPx = with(density) { 40.dp.toPx() }
    val rightInsetPx = with(density) { 10.dp.toPx() }
    val topInsetPx = with(density) { topInset.toPx() }
    val bottomInsetPx = with(density) { 22.dp.toPx() }
    val labelGapPx = with(density) { 4.dp.toPx() }
    val labelTopGapPx = with(density) { 2.dp.toPx() }

    var widthPx by remember { mutableIntStateOf(0) }
    var heightPx by remember { mutableIntStateOf(0) }
    val plotWidthPx = (widthPx - leftInsetPx - rightInsetPx).roundToInt().coerceAtLeast(1)
    val plotHeightPx = (heightPx - topInsetPx - bottomInsetPx).roundToInt().coerceAtLeast(1)
    val bitmapWidth = (plotWidthPx / MAP_DOWNSAMPLE).coerceAtLeast(1)
    val bitmapHeight = (plotHeightPx / MAP_DOWNSAMPLE).coerceAtLeast(1)
    val bitmap = remember(bitmapWidth, bitmapHeight) {
        SpectrumMapBitmap(bitmapWidth, bitmapHeight)
    }
    val pixels = remember(bitmapWidth, bitmapHeight) {
        IntArray(bitmapWidth * bitmapHeight)
    }
    val renderCache = remember { SpectrumMapRenderCache() }
    val bitmapStamp = remember { MapBitmapStamp() }
    val currentOnTapMap by rememberUpdatedState(onTapMap)
    val currentOnDragMap by rememberUpdatedState(onDragMap)
    val currentHistorySeconds by rememberUpdatedState(historySeconds)
    val currentCursor by rememberUpdatedState(ui.cursor)

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged {
                widthPx = it.width
                heightPx = it.height
            }
            .semantics { contentDescription = description }
            .pointerInput(widthPx, heightPx, scale, topInsetPx) {
                fun mapPointAt(offset: Offset): Pair<Float, Double>? {
                    if (widthPx <= 0 || heightPx <= 0) return null
                    val left = leftInsetPx
                    val right = widthPx - rightInsetPx
                    val top = topInsetPx
                    val bottom = heightPx - bottomInsetPx
                    if (right <= left || bottom <= top) return null
                    if (offset.x < left || offset.x > right || offset.y < top || offset.y > bottom) {
                        return null
                    }
                    val frequencyFraction = ((offset.x - left) / (right - left)).coerceIn(0f, 1f)
                    val ageFraction = ((bottom - offset.y) / (bottom - top)).coerceIn(0f, 1f)
                    val frequency = axis.frequencyAt(frequencyFraction)
                    val ageSeconds = ageFraction * currentHistorySeconds
                    val timeSeconds =
                        holder.displayLaggingNowSeconds(MAX_MAP_SCROLL_LAG_SECONDS) - ageSeconds
                    return frequency to timeSeconds
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val pointerId = down.id
                    var moved = false
                    var dragging = false
                    var dragStartFractionX = 0f
                    var dragStartAgeFraction: Float? = null
                    var dragStartX = 0f
                    var dragStartY = 0f
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                        val delta = change.position - down.position
                        if (!moved && delta.getDistance() > viewConfiguration.touchSlop) {
                            moved = true
                        }
                        if (!dragging && moved) {
                            val cursor = currentCursor
                            if (cursor != null) {
                                dragging = true
                                dragStartFractionX = axis.fractionOf(cursor.frequencyHz)
                                dragStartX = down.position.x
                                dragStartY = down.position.y
                                val cursorTime = cursor.mapTimeSeconds
                                dragStartAgeFraction = if (cursorTime != null) {
                                    val history = currentHistorySeconds.toDouble().coerceAtLeast(0.001)
                                    val displayNow =
                                        holder.displayLaggingNowSeconds(MAX_MAP_SCROLL_LAG_SECONDS)
                                    ((displayNow - cursorTime) / history)
                                        .toFloat()
                                        .coerceIn(0f, 1f)
                                } else {
                                    null
                                }
                            }
                        }
                        if (dragging) {
                            val left = leftInsetPx
                            val right = widthPx - rightInsetPx
                            val top = topInsetPx
                            val bottom = heightPx - bottomInsetPx
                            if (right > left && bottom > top) {
                                val deltaFractionX = (change.position.x - dragStartX) / (right - left)
                                val fractionX = (dragStartFractionX + deltaFractionX).coerceIn(0f, 1f)
                                val frequency = axis.frequencyAt(fractionX)
                                val startAge = dragStartAgeFraction
                                val timeSeconds = if (startAge != null) {
                                    val deltaFractionY = (change.position.y - dragStartY) / (bottom - top)
                                    val ageFraction = (startAge - deltaFractionY).coerceIn(0f, 1f)
                                    holder.displayLaggingNowSeconds(MAX_MAP_SCROLL_LAG_SECONDS) -
                                        ageFraction * currentHistorySeconds.toDouble()
                                } else {
                                    null
                                }
                                currentOnDragMap(frequency, timeSeconds)
                            }
                            change.consume()
                        }
                        if (!change.pressed) {
                            if (!moved && !dragging) {
                                mapPointAt(change.position)?.let { (frequency, time) ->
                                    currentOnTapMap(frequency, time)
                                }
                            }
                            break
                        }
                    }
                }
            },
    ) {
        // Dynamic waterfall bitmap and crosshair cursor.
        Canvas(modifier = Modifier.fillMaxSize().graphicsLayer()) {
            @Suppress("UNUSED_EXPRESSION")
            tick.value
            @Suppress("UNUSED_EXPRESSION")
            renderVersion.value

            val plotLeft = leftInsetPx
            val plotRight = size.width - rightInsetPx
            val plotTop = topInsetPx
            val plotBottom = size.height - bottomInsetPx
            if (plotRight <= plotLeft || plotBottom <= plotTop) return@Canvas
            val plotWidth = plotRight - plotLeft
            val plotHeight = plotBottom - plotTop
            val history = settings.mapHistorySeconds.toFloat()
            val spanHistory = history.coerceAtLeast(0.001f)
            // The raster spans the visible history plus the maximum scroll lag,
            // so the lagging display clock always positions real rows (or
            // interpolation between them) inside the plot: the newest row
            // enters from the bottom edge instead of leaving a black gap.
            val bitmapSpan = spanHistory + MAX_MAP_SCROLL_LAG_SECONDS.toFloat()
            val laggingNow = holder.displayLaggingNowSeconds(MAX_MAP_SCROLL_LAG_SECONDS)
            val rows = fastState.value.map.rows

            // Rasterize the waterfall only when the history or scale changed; the
            // fractional scroll between analysis frames is a cheap image offset.
            renderCache.update(
                rows = rows,
                width = bitmapWidth,
                fftSize = settings.fftSize.samples,
                scale = scale,
            )
            val newestRow = rows.lastOrNull()
            val newestTimestamp = newestRow?.timestampSeconds ?: holder.currentTimestampSeconds()
            val stamp = bitmapStamp
            val needsRaster = stamp.width != bitmapWidth ||
                stamp.height != bitmapHeight ||
                stamp.scale != scale ||
                stamp.dbfsScale != settings.dbfsScale ||
                stamp.floorDb != settings.floorDb ||
                stamp.historySeconds != history ||
                stamp.rowCount != rows.size ||
                stamp.newestRow !== newestRow
            if (needsRaster) {
                renderCache.fillPixels(
                    pixels = pixels,
                    width = bitmapWidth,
                    height = bitmapHeight,
                    newestDisplayTimeSeconds = newestTimestamp,
                    historySeconds = bitmapSpan,
                    floorDb = settings.floorDb,
                    dbfsScale = settings.dbfsScale,
                )
                bitmap.setPixels(pixels)
                stamp.width = bitmapWidth
                stamp.height = bitmapHeight
                stamp.scale = scale
                stamp.dbfsScale = settings.dbfsScale
                stamp.floorDb = settings.floorDb
                stamp.historySeconds = history
                stamp.rowCount = rows.size
                stamp.newestRow = newestRow
            }
            val lagRemaining = (newestTimestamp - laggingNow)
                .coerceIn(0.0, MAX_MAP_SCROLL_LAG_SECONDS)
            val bottomShift = (lagRemaining / spanHistory * plotHeight).toFloat()
            val dstHeight = (plotHeight * bitmapSpan / spanHistory).roundToInt().coerceAtLeast(1)
            val dstTop = plotBottom + bottomShift - dstHeight
            clipRect(left = plotLeft, top = plotTop, right = plotRight, bottom = plotBottom) {
                withTransform({
                    translate(left = plotLeft, top = dstTop)
                }) {
                    drawImage(
                        image = bitmap.image,
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(bitmapWidth, bitmapHeight),
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(plotWidth.roundToInt(), dstHeight),
                        filterQuality = FilterQuality.Low,
                    )
                }
            }

            // Crosshair cursor: frequency line plus selected row time line.
            val cursor = ui.cursor
            if (cursor != null) {
                val cursorX = plotLeft + axis.fractionOf(cursor.frequencyHz) * plotWidth
                drawLine(
                    color = White.copy(alpha = 0.6f),
                    start = Offset(cursorX, plotTop),
                    end = Offset(cursorX, plotBottom),
                    strokeWidth = 1.dp.toPx(),
                )
                val cursorTime = cursor.mapTimeSeconds
                if (cursorTime != null && history > 0f) {
                    val age = laggingNow - cursorTime
                    if (age >= 0.0 && age <= history) {
                        val y = plotBottom - (age.toFloat() / history) * plotHeight
                        drawLine(
                            color = White.copy(alpha = 0.6f),
                            start = Offset(plotLeft, y),
                            end = Offset(plotRight, y),
                            strokeWidth = 1.dp.toPx(),
                        )
                    }
                }
            }
        }

        // Static time/frequency grid and labels, cached in its own render
        // layer and not re-recorded on tick updates or fast-state changes.
        Canvas(modifier = Modifier.fillMaxSize().graphicsLayer()) {
            val plotLeft = leftInsetPx
            val plotRight = size.width - rightInsetPx
            val plotTop = topInsetPx
            val plotBottom = size.height - bottomInsetPx
            if (plotRight <= plotLeft || plotBottom <= plotTop) return@Canvas
            val plotWidth = plotRight - plotLeft
            val plotHeight = plotBottom - plotTop
            val history = settings.mapHistorySeconds.toFloat()

            timeAges.forEachIndexed { index, age ->
                val fraction = (age.toFloat() / history).coerceIn(0f, 1f)
                val y = plotBottom - fraction * plotHeight
                drawLine(
                    color = DarkGray,
                    start = Offset(plotLeft, y),
                    end = Offset(plotRight, y),
                    strokeWidth = 1f,
                )
                val layout = timeLayouts[index]
                val textX = (plotLeft - labelGapPx - layout.size.width).coerceAtLeast(0f)
                val textY = (y - layout.size.height / 2f)
                    .coerceIn(0f, (size.height - layout.size.height).coerceAtLeast(0f))
                drawText(layout, topLeft = Offset(textX, textY))
            }

            freqTicks.forEachIndexed { index, hz ->
                val x = plotLeft + axis.fractionOf(hz) * plotWidth
                drawLine(
                    color = DarkGray,
                    start = Offset(x, plotTop),
                    end = Offset(x, plotBottom),
                    strokeWidth = 1f,
                )
                val layout = freqLayouts[index]
                val textX = (x - layout.size.width / 2f)
                    .coerceIn(0f, (size.width - layout.size.width).coerceAtLeast(0f))
                drawText(layout, topLeft = Offset(textX, plotBottom + labelTopGapPx))
            }
        }
    }
}
