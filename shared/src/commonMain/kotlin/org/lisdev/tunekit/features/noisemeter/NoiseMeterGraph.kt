package org.lisdev.tunekit.features.noisemeter

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.PersistentList
import org.jetbrains.compose.resources.stringResource
import org.lisdev.tunekit.core.settings.NoiseMeterSettings
import org.lisdev.tunekit.ui.theme.DarkGray
import org.lisdev.tunekit.ui.theme.Gray
import org.lisdev.tunekit.ui.theme.White
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.noise_graph_description
import tunekit.shared.generated.resources.noise_time_tick

/** Maximum extrapolation of the scrolling time axis between published frames, seconds. */
private const val MAX_AXIS_EXTRAPOLATION_SECONDS = 0.06

/** Gray color of the frame peak envelope curve, matching spectrum peak hold. */
private val GraphPeakColor = White.copy(alpha = 0.4f)

/** Left inset of the plot area for the dB SPL axis labels. */
private val GraphLeftInset = 30.dp

/** Right inset of the plot area keeping the live marker fully visible. */
private val GraphRightInset = 6.dp

/** Top inset of the plot area so the top axis label stays inside the canvas. */
private val GraphTopInset = 8.dp

/** Bottom inset of the plot area for the time axis labels. */
private val GraphBottomInset = 20.dp

/** Gap between the dB SPL axis labels and the plot area. */
private val GraphLabelGap = 4.dp

/** Gap between the plot bottom and the time axis labels. */
private val GraphTimeLabelGap = 2.dp

/**
 * Full-width scrolling history graph of the sound level in dB SPL.
 *
 * The graph fills the available width edge to edge; the Y-axis labels and the
 * time labels are drawn inside the canvas instead of taking a separate
 * column. The vertical axis spans from the adjustable floor [floorDb] up to
 * the fixed top [NoiseMeterSettings.SPL_GRAPH_MAX_DB] with horizontal grid
 * lines every 20 dB plus the floor itself; the horizontal axis shows the last
 * [windowSeconds] seconds with fresh data on the right. The main white curve
 * and its translucent fill show the time-weighted level; an additional gray
 * line (same translucent white as the spectrum peak hold) shows the frame
 * sample peak, so short spikes and clips smoothed away by Fast/Slow/Impulse
 * remain visible. Points are stored in dBFS and shifted by
 * [calibrationOffsetDb] before plotting, so a calibration change relabels the
 * same history consistently. While capture is running and not paused the
 * horizontal axis extrapolates smoothly between ~20 Hz frames at 60 fps.
 *
 * Two invisible edge sliders are overlaid on the graph: [NoiseGraphFloorSlider]
 * on the left edge changes the scale floor and [NoiseGraphWindowSlider] on
 * the bottom edge changes the visible time window.
 *
 * @param history Level history of the selected channel in dBFS, oldest first.
 * @param nowSeconds Current measurement timestamp of the latest frame,
 * seconds; anchors the scrolling axis even while the signal is below the
 * floor and no new history points are added.
 * @param windowSeconds Visible history window in seconds.
 * @param floorDb Bottom of the visible dB SPL scale; the top is fixed at
 * [NoiseMeterSettings.SPL_GRAPH_MAX_DB].
 * @param calibrationOffsetDb Calibration offset `K` in dB.
 * @param capturing Whether capture is running.
 * @param paused Whether measurement is paused by Hold.
 * @param onWindowSecondsChange Callback invoked by the bottom slider with the
 * requested graph window in seconds.
 * @param onFloorDbChange Callback invoked by the left slider with the
 * requested scale floor in dB SPL.
 * @param modifier Modifier for the graph root; expects a bounded height when
 * not in a weight-based parent.
 */
@Composable
internal fun NoiseLevelGraph(
    history: PersistentList<NoiseGraphPoint>,
    nowSeconds: Double,
    windowSeconds: Int,
    floorDb: Float,
    calibrationOffsetDb: Float,
    capturing: Boolean,
    paused: Boolean,
    onWindowSecondsChange: (Int) -> Unit,
    onFloorDbChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(Res.string.noise_graph_description)
    val maxTimeLabel = stringResource(Res.string.noise_time_tick, windowSeconds)
    val midTimeLabel = stringResource(Res.string.noise_time_tick, windowSeconds / 2)
    val inspectionMode = LocalInspectionMode.current
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = Gray)
    val floor = floorDb.coerceIn(
        NoiseMeterSettings.GRAPH_FLOOR_MIN_DB,
        NoiseMeterSettings.GRAPH_FLOOR_MAX_DB,
    )
    val levelTicks = remember(floor) { graphLevelTicks(floor) }
    val levelLabels = remember(levelTicks, labelStyle, textMeasurer) {
        levelTicks.map { level -> textMeasurer.measure(formatNoiseTick(level), labelStyle) }
    }
    val timeLabels = remember(maxTimeLabel, midTimeLabel, labelStyle, textMeasurer) {
        listOf(maxTimeLabel, midTimeLabel, "0").map { text -> textMeasurer.measure(text, labelStyle) }
    }
    var frameTick by remember { mutableDoubleStateOf(0.0) }

    LaunchedEffect(nowSeconds, capturing, paused, inspectionMode) {
        frameTick = 0.0
        if (capturing && !paused && !inspectionMode) {
            var startNanos = 0L
            while (true) {
                withFrameNanos { frameNanos ->
                    if (startNanos == 0L) startNanos = frameNanos
                    val elapsed = (frameNanos - startNanos) / NANOS_PER_SECOND
                    frameTick = elapsed.coerceAtMost(MAX_AXIS_EXTRAPOLATION_SECONDS)
                }
            }
        }
    }
    val axisNow = nowSeconds + frameTick.coerceAtMost(MAX_AXIS_EXTRAPOLATION_SECONDS)

    Box(
        modifier = modifier.semantics { contentDescription = description },
    ) {
        Canvas(modifier = Modifier.fillMaxSize().graphicsLayer()) {
            val plotLeft = GraphLeftInset.toPx()
            val plotRight = size.width - GraphRightInset.toPx()
            val plotTop = GraphTopInset.toPx()
            val plotBottom = size.height - GraphBottomInset.toPx()
            if (plotRight <= plotLeft || plotBottom <= plotTop) return@Canvas
            val plotWidth = plotRight - plotLeft
            val plotHeight = plotBottom - plotTop
            val maxDb = NoiseMeterSettings.SPL_GRAPH_MAX_DB
            val span = (maxDb - floor).coerceAtLeast(1f)
            val gridStroke = 1.dp.toPx()
            fun yFor(levelDb: Float): Float {
                val clamped = clampSplGraphLevel(levelDb, floor, maxDb)
                return plotTop + (maxDb - clamped) / span * plotHeight
            }
            val labelGap = GraphLabelGap.toPx()
            levelTicks.forEachIndexed { index, level ->
                val y = yFor(level)
                drawLine(
                    color = DarkGray,
                    start = Offset(plotLeft, y),
                    end = Offset(plotRight, y),
                    strokeWidth = gridStroke,
                )
                val layout = levelLabels[index]
                val textX = (plotLeft - labelGap - layout.size.width).coerceAtLeast(0f)
                val textY = (y - layout.size.height / 2f)
                    .coerceIn(0f, (size.height - layout.size.height).coerceAtLeast(0f))
                drawText(layout, topLeft = Offset(textX, textY))
            }
            for (fraction in listOf(0.25f, 0.5f, 0.75f)) {
                val x = plotLeft + plotWidth * fraction
                drawLine(
                    color = DarkGray.copy(alpha = 0.5f),
                    start = Offset(x, plotTop),
                    end = Offset(x, plotBottom),
                    strokeWidth = gridStroke,
                )
            }
            val timeLabelY = plotBottom + GraphTimeLabelGap.toPx()
            val leftLabelX = plotLeft.coerceAtMost(
                (size.width - timeLabels[0].size.width).coerceAtLeast(0f),
            )
            drawText(timeLabels[0], topLeft = Offset(leftLabelX, timeLabelY))
            val midLabelX = (plotLeft + plotWidth / 2f - timeLabels[1].size.width / 2f)
                .coerceIn(0f, (size.width - timeLabels[1].size.width).coerceAtLeast(0f))
            drawText(timeLabels[1], topLeft = Offset(midLabelX, timeLabelY))
            val zeroLabelX = (plotRight - timeLabels[2].size.width).coerceAtLeast(0f)
            drawText(timeLabels[2], topLeft = Offset(zeroLabelX, timeLabelY))
            if (history.isEmpty()) return@Canvas
            val windowStart = axisNow - windowSeconds
            val points = ArrayList<Offset>(history.size)
            val peakPoints = ArrayList<Offset>(history.size)
            for (point in history) {
                if (point.timestampSeconds < windowStart - 1.0 || point.timestampSeconds > axisNow + 1.0) continue
                val x = plotLeft + ((point.timestampSeconds - windowStart) / windowSeconds * plotWidth).toFloat()
                points += Offset(x, yFor(point.levelDbfs + calibrationOffsetDb))
                point.peakDbfs?.let { peakDbfs ->
                    peakPoints += Offset(x, yFor(peakDbfs + calibrationOffsetDb))
                }
            }
            if (points.isEmpty()) return@Canvas
            val line = Path().apply {
                val first = points.first()
                moveTo(first.x, first.y)
                for (index in 1 until points.size) {
                    lineTo(points[index].x, points[index].y)
                }
            }
            val fill = Path().apply {
                val first = points.first()
                val last = points.last()
                moveTo(first.x, first.y)
                for (index in 1 until points.size) {
                    lineTo(points[index].x, points[index].y)
                }
                lineTo(last.x, plotBottom)
                lineTo(first.x, plotBottom)
                close()
            }
            val peakLine = if (peakPoints.size >= 2) {
                Path().apply {
                    val first = peakPoints.first()
                    moveTo(first.x, first.y)
                    for (index in 1 until peakPoints.size) {
                        lineTo(peakPoints[index].x, peakPoints[index].y)
                    }
                }
            } else {
                null
            }
            clipRect(left = plotLeft, top = plotTop, right = plotRight, bottom = plotBottom) {
                drawPath(fill, color = White.copy(alpha = 0.12f))
                drawPath(
                    path = line,
                    color = White,
                    style = Stroke(
                        width = 1.5.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )
                if (peakLine != null) {
                    drawPath(
                        path = peakLine,
                        color = GraphPeakColor,
                        style = Stroke(
                            width = 1.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
                    )
                } else if (peakPoints.size == 1) {
                    drawCircle(color = GraphPeakColor, radius = 2.dp.toPx(), center = peakPoints.first())
                }
                if (peakPoints.isNotEmpty()) {
                    drawCircle(
                        color = GraphPeakColor,
                        radius = 1.5.dp.toPx(),
                        center = peakPoints.last(),
                    )
                }
                val last = points.last()
                drawCircle(color = White, radius = 2.dp.toPx(), center = last)
            }
        }
        NoiseGraphFloorSlider(
            floorDb = floorDb,
            onFloorDbChange = onFloorDbChange,
            modifier = Modifier.align(Alignment.CenterStart),
        )
        NoiseGraphWindowSlider(
            windowSeconds = windowSeconds,
            onWindowSecondsChange = onWindowSecondsChange,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

/** Nanoseconds in one second. */
private const val NANOS_PER_SECOND = 1_000_000_000.0
