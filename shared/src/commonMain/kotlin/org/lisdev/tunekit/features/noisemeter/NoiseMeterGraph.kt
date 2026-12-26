package org.lisdev.tunekit.features.noisemeter

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.PersistentList
import org.jetbrains.compose.resources.stringResource
import org.lisdev.tunekit.ui.theme.DarkGray
import org.lisdev.tunekit.ui.theme.Gray
import org.lisdev.tunekit.ui.theme.White
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.noise_graph_description
import tunekit.shared.generated.resources.noise_time_tick

/** Graph Y-axis ticks in dB SPL from bottom to top. */
private val GraphLevelTicks: List<Float> = listOf(20f, 40f, 60f, 80f, 100f, 120f)

/** Maximum extrapolation of the scrolling time axis between published frames, seconds. */
private const val MAX_AXIS_EXTRAPOLATION_SECONDS = 0.06

/** Gray color of the frame peak envelope curve, matching spectrum peak hold. */
private val GraphPeakColor = White.copy(alpha = 0.4f)

/**
 * Scrolling history graph of the sound level in dB SPL.
 *
 * The vertical axis is fixed to 20–120 dB SPL with horizontal grid lines
 * every 20 dB; the horizontal axis shows the last [windowSeconds] seconds
 * with fresh data on the right. The main white curve and its translucent fill
 * show the time-weighted level; an additional gray line (same translucent
 * white as the spectrum peak hold) shows the frame sample peak, so short
 * spikes and clips smoothed away by Fast/Slow/Impulse remain visible. Points
 * are stored in dBFS and shifted by
 * [calibrationOffsetDb] before plotting, so a calibration change relabels the
 * same history consistently. While capture is running and not paused the
 * horizontal axis extrapolates smoothly between ~20 Hz frames at 60 fps.
 *
 * @param history Level history of the selected channel in dBFS, oldest first.
 * @param nowSeconds Current measurement timestamp of the latest frame,
 * seconds; anchors the scrolling axis even while the signal is below the
 * floor and no new history points are added.
 * @param windowSeconds Visible history window in seconds.
 * @param calibrationOffsetDb Calibration offset `K` in dB.
 * @param capturing Whether capture is running.
 * @param paused Whether measurement is paused by Hold.
 * @param modifier Modifier for the graph root; expects a bounded height when
 * not in a weight-based parent.
 */
@Composable
internal fun NoiseLevelGraph(
    history: PersistentList<NoiseGraphPoint>,
    nowSeconds: Double,
    windowSeconds: Int,
    calibrationOffsetDb: Float,
    capturing: Boolean,
    paused: Boolean,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(Res.string.noise_graph_description)
    val maxTimeLabel = stringResource(Res.string.noise_time_tick, windowSeconds)
    val midTimeLabel = stringResource(Res.string.noise_time_tick, windowSeconds / 2)
    val inspectionMode = LocalInspectionMode.current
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

    Column(
        modifier = modifier
            .semantics { contentDescription = description },
    ) {
        Row(modifier = Modifier.weight(1f)) {
            Column(
                modifier = Modifier
                    .width(34.dp)
                    .fillMaxHeight()
                    .padding(vertical = 2.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                for (level in GraphLevelTicks.reversed()) {
                    Text(
                        text = formatNoiseTick(level),
                        color = Gray,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
            Canvas(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            ) {
                val gridColor = DarkGray
                val gridStroke = 1.dp.toPx()
                for (index in GraphLevelTicks.indices) {
                    val y = size.height * (1f - index / (GraphLevelTicks.size - 1f))
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = gridStroke,
                    )
                }
                for (fraction in listOf(0.25f, 0.5f, 0.75f)) {
                    val x = size.width * fraction
                    drawLine(
                        color = gridColor.copy(alpha = 0.5f),
                        start = Offset(x, 0f),
                        end = Offset(x, size.height),
                        strokeWidth = gridStroke,
                    )
                }
                if (history.isEmpty()) return@Canvas
                val windowStart = axisNow - windowSeconds
                val points = ArrayList<Offset>(history.size)
                val peakPoints = ArrayList<Offset>(history.size)
                val levelSpan = SPL_METER_MAX_DB - SPL_METER_MIN_DB
                for (point in history) {
                    if (point.timestampSeconds < windowStart - 1.0 || point.timestampSeconds > axisNow + 1.0) continue
                    val x = ((point.timestampSeconds - windowStart) / windowSeconds * size.width).toFloat()
                    val spl = clampSplGraphLevel(point.levelDbfs + calibrationOffsetDb)
                    val y = size.height * (1f - (spl - SPL_METER_MIN_DB) / levelSpan)
                    points += Offset(x, y)
                    point.peakDbfs?.let { peakDbfs ->
                        val peakSpl = clampSplGraphLevel(peakDbfs + calibrationOffsetDb)
                        val peakY = size.height * (1f - (peakSpl - SPL_METER_MIN_DB) / levelSpan)
                        peakPoints += Offset(x, peakY)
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
                    lineTo(last.x, size.height)
                    lineTo(first.x, size.height)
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
                clipRect {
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
        }
        Spacer(Modifier.height(2.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 38.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(text = maxTimeLabel, color = Gray, style = MaterialTheme.typography.labelSmall)
            Text(text = midTimeLabel, color = Gray, style = MaterialTheme.typography.labelSmall)
            Text(text = "0", color = Gray, style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** Nanoseconds in one second. */
private const val NANOS_PER_SECOND = 1_000_000_000.0
