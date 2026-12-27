package org.lisdev.tunekit.features.noisemeter

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.lisdev.tunekit.core.audio.MicrophonePermissionBridge
import org.lisdev.tunekit.core.audio.MicrophonePermissionStatus
import org.lisdev.tunekit.core.dsp.FrequencyWeighting
import org.lisdev.tunekit.core.dsp.TimeWeighting
import org.lisdev.tunekit.core.settings.NoiseMeterSettings
import org.lisdev.tunekit.ui.components.MicrophonePermissionDialog
import org.lisdev.tunekit.ui.components.ScreenActivityEffect
import org.lisdev.tunekit.ui.components.TuneKitButton
import org.lisdev.tunekit.ui.components.UnderlinedTab
import org.lisdev.tunekit.ui.theme.AccentGreen
import org.lisdev.tunekit.ui.theme.Black
import org.lisdev.tunekit.ui.theme.DarkGray
import org.lisdev.tunekit.ui.theme.Gray
import org.lisdev.tunekit.ui.theme.TuneKitTheme
import org.lisdev.tunekit.ui.theme.White
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.noise_channel_left
import tunekit.shared.generated.resources.noise_channel_mono
import tunekit.shared.generated.resources.noise_channel_right
import tunekit.shared.generated.resources.noise_channel_sum
import tunekit.shared.generated.resources.noise_hold
import tunekit.shared.generated.resources.noise_meter_description
import tunekit.shared.generated.resources.noise_meter_mode_channels
import tunekit.shared.generated.resources.noise_meter_mode_units
import tunekit.shared.generated.resources.noise_meter_scale_dbfs
import tunekit.shared.generated.resources.noise_meter_scale_spl
import tunekit.shared.generated.resources.noise_out_of_range
import tunekit.shared.generated.resources.noise_reset
import tunekit.shared.generated.resources.noise_stat_leq_a
import tunekit.shared.generated.resources.noise_stat_leq_c
import tunekit.shared.generated.resources.noise_stat_leq_z
import tunekit.shared.generated.resources.noise_stat_max
import tunekit.shared.generated.resources.noise_stat_min
import tunekit.shared.generated.resources.noise_stat_peak
import tunekit.shared.generated.resources.noise_time_fast
import tunekit.shared.generated.resources.noise_time_impulse
import tunekit.shared.generated.resources.noise_time_slow
import tunekit.shared.generated.resources.noise_unit_dba
import tunekit.shared.generated.resources.noise_unit_dbc
import tunekit.shared.generated.resources.noise_unit_dbz
import tunekit.shared.generated.resources.noise_value_description
import tunekit.shared.generated.resources.noise_weighting_a
import tunekit.shared.generated.resources.noise_weighting_c
import tunekit.shared.generated.resources.noise_weighting_z
import kotlin.math.roundToInt

/** Rounded only at the outer top edge of the meter pair. */
private val MeterTopBarShape = RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp)

/** Rounded only at the outer bottom edge of the meter pair. */
private val MeterBottomBarShape = RoundedCornerShape(bottomStart = 2.dp, bottomEnd = 2.dp)

/** Rounded on all corners for a single mono meter bar. */
private val MeterSingleBarShape = RoundedCornerShape(2.dp)

/** Green-to-yellow gradient: the further right, the yellower and slightly lighter. */
private val MeterBarGradientColors = listOf(
    AccentGreen,
    Color(0xFFB4D65A),
    Color(0xFFE8DE5A),
)

/** Gap between the main reading and the out-of-range label, dp. */
private val OutOfRangeLabelGap = 8.dp

/** Sample settings rendered inside Compose previews. */
private val PreviewNoiseSettings = NoiseMeterSettings(
    weighting = FrequencyWeighting.A,
    timeWeighting = TimeWeighting.Fast,
    graphWindowSeconds = 60,
    calibrationOffsetDb = 124f,
    calibrated = true,
)

/** Sample slow state rendered inside Compose previews. */
private val PreviewNoiseUiState = NoiseMeterUiState(
    microphonePermission = MicrophonePermissionStatus.Granted,
    isCapturing = true,
    isStereo = true,
    selectedChannel = MeterChannel.Sum,
    meterDisplayMode = MeterDisplayMode.LeftRight,
)

/**
 * Synthesizes preview history for one channel in dBFS.
 */
private fun previewNoiseHistory(offsetDb: Float): PersistentList<NoiseGraphPoint> {
    var history = persistentListOf<NoiseGraphPoint>()
    val start = 0.0
    for (index in 0..120) {
        val time = start + index * 0.5
        val level = -62f + 18f * kotlin.math.sin(index * 0.22).toFloat() + offsetDb
        val peak = level + 7f + (index % 5) * 2f
        history = history.adding(NoiseGraphPoint(time, level, peakDbfs = peak))
    }
    return history
}

/** Sample fast state rendered inside Compose previews. */
private val PreviewNoiseFastState = NoiseMeterFastState(
    frameIndex = 0L,
    timestampSeconds = 60.0,
    left = NoiseChannelLevels(
        currentDbfs = -40.0f,
        currentSpl = 84.0f,
        leqSpl = 78.4f,
        maxSpl = 93.2f,
        minSpl = 41.8f,
        peakSpl = 97.5f,
        clipped = false,
    ),
    right = NoiseChannelLevels(
        currentDbfs = -43.5f,
        currentSpl = 80.5f,
        leqSpl = 76.1f,
        maxSpl = 90.0f,
        minSpl = 42.3f,
        peakSpl = 94.2f,
        clipped = false,
    ),
    sum = NoiseChannelLevels(
        currentDbfs = -41.5f,
        currentSpl = 82.5f,
        leqSpl = 77.4f,
        maxSpl = 91.8f,
        minSpl = 42.0f,
        peakSpl = 96.0f,
        clipped = false,
    ),
    leftHistory = previewNoiseHistory(0f),
    rightHistory = previewNoiseHistory(-3.5f),
    sumHistory = previewNoiseHistory(-1.5f),
)

/**
 * Returns the slow noise meter UI state: a sample state inside Compose
 * previews and the ViewModel state otherwise.
 */
@Composable
internal fun rememberNoiseMeterUiState(): NoiseMeterUiState {
    if (LocalInspectionMode.current) return PreviewNoiseUiState
    val viewModel: NoiseMeterViewModel = viewModel()
    return viewModel.uiState.collectAsState().value
}

/**
 * Returns the per-frame noise meter state: a sample state inside Compose
 * previews and the ViewModel state otherwise.
 */
@Composable
internal fun rememberNoiseMeterFastState(): NoiseMeterFastState {
    if (LocalInspectionMode.current) return PreviewNoiseFastState
    val viewModel: NoiseMeterViewModel = viewModel()
    return viewModel.fastState.collectAsState().value
}

/**
 * Returns the shared noise meter settings: defaults inside Compose previews
 * and the repository state otherwise.
 */
@Composable
internal fun rememberNoiseMeterSettings(): NoiseMeterSettings {
    if (LocalInspectionMode.current) return PreviewNoiseSettings
    val viewModel: NoiseMeterViewModel = viewModel()
    return viewModel.settings.collectAsState().value
}

/**
 * Returns the noise meter ViewModel of the composition, or `null` inside
 * Compose previews where no ViewModel can be created.
 */
@Composable
internal fun rememberNoiseMeterViewModelOrNull(): NoiseMeterViewModel? {
    if (LocalInspectionMode.current) return null
    return viewModel()
}

/**
 * Screen of the sound level meter tool.
 *
 * Portrait layout from top to bottom: the full-width scrolling level history
 * graph (edge-to-edge, with invisible left and bottom edge sliders for the
 * vertical scale floor and the visible time window), the large current level
 * (with the out-of-range label to its right), the horizontal dB meter pair
 * with mode tabs (`L/R` and `dB SPL/dBFS`) and a stereo channel tab row above
 * the bars, the statistics block (`Leq`, Max, Min, Peak), the A/C/Z and
 * Fast/Slow/Impulse selectors and the Hold/Reset buttons; everything below
 * the graph is horizontally padded. Landscape splits into two columns: the
 * graph on the left and the scrolling values, meter, statistics and controls
 * on the right. Capture starts automatically while the screen is active and
 * the microphone permission is granted; Hold pauses measurement and Reset
 * clears the accumulated statistics.
 *
 * @param modifier Modifier for the screen root.
 */
@Composable
fun NoiseMeterScreen(modifier: Modifier = Modifier) {
    val uiState = rememberNoiseMeterUiState()
    val fastState = rememberNoiseMeterFastState()
    val settings = rememberNoiseMeterSettings()
    val viewModel = rememberNoiseMeterViewModelOrNull()
    ScreenActivityEffect(viewModel)
    var permissionDialogDismissed by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(uiState.microphonePermission) {
        permissionDialogDismissed = false
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Black),
    ) {
        val landscape = maxWidth > maxHeight
        val levels = fastState.levelsFor(uiState.selectedChannel)
        val history = fastState.historyFor(uiState.selectedChannel)
        if (landscape) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(vertical = 12.dp),
            ) {
                NoiseLevelGraph(
                    history = history,
                    nowSeconds = fastState.timestampSeconds,
                    windowSeconds = settings.graphWindowSeconds,
                    floorDb = settings.graphFloorDb,
                    calibrationOffsetDb = settings.calibrationOffsetDb,
                    capturing = uiState.isCapturing,
                    paused = uiState.hold,
                    onWindowSecondsChange = { seconds -> viewModel?.setGraphWindowSeconds(seconds) },
                    onFloorDbChange = { floor -> viewModel?.setGraphFloorDb(floor) },
                    modifier = Modifier
                        .weight(0.48f)
                        .fillMaxHeight(),
                )
                Spacer(Modifier.width(12.dp))
                Column(
                    modifier = Modifier
                        .weight(0.52f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(end = 12.dp),
                ) {
                    NoiseValueBlock(
                        settings = settings,
                        levels = levels,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    NoiseDbMeters(
                        leftLevels = fastState.left,
                        rightLevels = fastState.right,
                        sumLevels = fastState.sum,
                        uiState = uiState,
                        onDisplayModeSelected = { mode -> viewModel?.setMeterDisplayMode(mode) },
                        onSelectChannel = { channel -> viewModel?.selectMeterChannel(channel) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(12.dp))
                    NoiseStatsBlock(settings = settings, levels = levels, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(12.dp))
                    NoiseControls(
                        settings = settings,
                        uiState = uiState,
                        onWeightingSelected = { viewModel?.setWeighting(it) },
                        onTimeWeightingSelected = { viewModel?.setTimeWeighting(it) },
                        onHoldToggle = { viewModel?.setHold(!uiState.hold) },
                        onReset = { viewModel?.reset() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 8.dp),
            ) {
                NoiseLevelGraph(
                    history = history,
                    nowSeconds = fastState.timestampSeconds,
                    windowSeconds = settings.graphWindowSeconds,
                    floorDb = settings.graphFloorDb,
                    calibrationOffsetDb = settings.calibrationOffsetDb,
                    capturing = uiState.isCapturing,
                    paused = uiState.hold,
                    onWindowSecondsChange = { seconds -> viewModel?.setGraphWindowSeconds(seconds) },
                    onFloorDbChange = { floor -> viewModel?.setGraphFloorDb(floor) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp),
                )
                Spacer(Modifier.height(8.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                ) {
                    NoiseValueBlock(
                        settings = settings,
                        levels = levels,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    NoiseDbMeters(
                        leftLevels = fastState.left,
                        rightLevels = fastState.right,
                        sumLevels = fastState.sum,
                        uiState = uiState,
                        onDisplayModeSelected = { mode -> viewModel?.setMeterDisplayMode(mode) },
                        onSelectChannel = { channel -> viewModel?.selectMeterChannel(channel) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(12.dp))
                    NoiseStatsBlock(settings = settings, levels = levels, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(12.dp))
                    NoiseControls(
                        settings = settings,
                        uiState = uiState,
                        onWeightingSelected = { viewModel?.setWeighting(it) },
                        onTimeWeightingSelected = { viewModel?.setTimeWeighting(it) },
                        onHoldToggle = { viewModel?.setHold(!uiState.hold) },
                        onReset = { viewModel?.reset() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }

    val permissionStatus = uiState.microphonePermission
    if (permissionStatus != MicrophonePermissionStatus.Granted &&
        permissionStatus != MicrophonePermissionStatus.NotRequested &&
        !permissionDialogDismissed
    ) {
        MicrophonePermissionDialog(
            permanentlyDenied = permissionStatus == MicrophonePermissionStatus.PermanentlyDenied,
            onRequest = { MicrophonePermissionBridge.onRequestPermission?.invoke() },
            onOpenSettings = {
                permissionDialogDismissed = true
                MicrophonePermissionBridge.onOpenAppSettings?.invoke()
            },
            onDismiss = { permissionDialogDismissed = true },
        )
    }
}

/**
 * Current level block: large value with the weighting unit centered in the
 * available width; while PCM clipping is active, the out-of-range label is
 * placed to the right of the main reading. The reading stays centered
 * whenever the label fits in the remaining space and shifts only as far as
 * needed to keep the full label visible; on very narrow widths the label is
 * ellipsized so the block never overflows.
 */
@Composable
private fun NoiseValueBlock(settings: NoiseMeterSettings, levels: NoiseChannelLevels, modifier: Modifier = Modifier) {
    val valueText = formatNoiseLevel(levels.currentSpl)
    val unitLabel = stringResource(weightingUnitRes(settings.weighting))
    val outOfRangeLabel = stringResource(Res.string.noise_out_of_range)
    val valueDescription = stringResource(Res.string.noise_value_description, valueText, unitLabel)
    Layout(
        modifier = modifier,
        content = {
            Row(
                verticalAlignment = Alignment.Bottom,
                modifier = Modifier.semantics { contentDescription = valueDescription },
            ) {
                Text(
                    text = valueText,
                    color = White,
                    style = MaterialTheme.typography.displayLarge,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = unitLabel,
                    color = White,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            if (levels.clipped) {
                Text(
                    text = outOfRangeLabel,
                    color = AccentGreen,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 10.dp),
                )
            }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val gap = OutOfRangeLabelGap.roundToPx()
        val main = measurables[0].measure(Constraints(maxWidth = width))
        val centeredX = ((width - main.width) / 2).coerceAtLeast(0)
        val label = measurables.getOrNull(1)?.measure(
            Constraints(maxWidth = (width - main.width - gap).coerceAtLeast(0)),
        )
        val mainX = if (label == null) {
            centeredX
        } else {
            val shiftX = (width - main.width - gap - label.width).coerceAtLeast(0)
            minOf(centeredX, shiftX)
        }
        val height = maxOf(main.height, label?.height ?: 0)
        layout(width, height) {
            main.place(mainX, height - main.height)
            if (label != null) {
                label.place(mainX + main.width + gap, height - label.height)
            }
        }
    }
}

/**
 * Pair of horizontal dB meters shown under the current value, with the
 * display-mode selector below the bars so the meters sit directly under the
 * reading. A two-tab selector switches the display mode of the pair:
 *
 * - `L/R` shows the left and right channels in dB SPL (20–120 dB SPL
 *   scale); in stereo a second underlined tab row below the mode selector
 *   selects the active channel shown by the value, statistics and graph:
 *   `Sum` (mixed L+R, first and default), `L` or `R`; the channel bar of a
 *   non-selected channel is dimmed (both bars stay full when `Sum` is
 *   selected), and in mono a single `M` bar with a centered `M` label is
 *   shown;
 * - `dB SPL/dBFS` shows the selected channel in dB SPL (20–120 dB SPL
 *   scale) on the upper indicator and in dBFS (−120…0 dBFS scale) on the
 *   lower indicator.
 *
 * All meter bars span the full available width and share the same
 * green-to-yellow gradient; scale labels and tick marks are overlaid on top
 * of the bars, and a thin translucent seam separates the upper and lower
 * bars. The upper bar draws its tick marks at the bottom and the lower bar
 * at the top, facing the seam. The mode selector stays directly below the
 * bars in both modes; only the secondary channel row below it appears or
 * disappears with the mode.
 */
@Composable
private fun NoiseDbMeters(
    leftLevels: NoiseChannelLevels,
    rightLevels: NoiseChannelLevels?,
    sumLevels: NoiseChannelLevels?,
    uiState: NoiseMeterUiState,
    onDisplayModeSelected: (MeterDisplayMode) -> Unit,
    onSelectChannel: (MeterChannel) -> Unit,
    modifier: Modifier = Modifier,
) {
    val meterDescription = stringResource(Res.string.noise_meter_description)
    val selectedLevels = when (uiState.selectedChannel) {
        MeterChannel.Sum -> sumLevels ?: leftLevels
        MeterChannel.Right -> rightLevels ?: leftLevels
        MeterChannel.Left -> leftLevels
    }
    Column(
        modifier = modifier.semantics { contentDescription = meterDescription },
    ) {
        when (uiState.meterDisplayMode) {
            MeterDisplayMode.LeftRight -> {
                if (uiState.isStereo) {
                    MeterBarWithScale(
                        fraction = splMeterFraction(leftLevels.currentSpl),
                        minDb = SPL_METER_MIN_DB,
                        maxDb = SPL_METER_MAX_DB,
                        shape = MeterTopBarShape,
                        fillAlpha = if (uiState.selectedChannel == MeterChannel.Right) 0.45f else 1f,
                        ticksAtTop = false,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    MeterSeam()
                    MeterBarWithScale(
                        fraction = splMeterFraction(rightLevels?.currentSpl),
                        minDb = SPL_METER_MIN_DB,
                        maxDb = SPL_METER_MAX_DB,
                        shape = MeterBottomBarShape,
                        fillAlpha = if (uiState.selectedChannel == MeterChannel.Left) 0.45f else 1f,
                        ticksAtTop = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    MeterBarWithScale(
                        fraction = splMeterFraction(leftLevels.currentSpl),
                        minDb = SPL_METER_MIN_DB,
                        maxDb = SPL_METER_MAX_DB,
                        shape = MeterSingleBarShape,
                        fillAlpha = 1f,
                        ticksAtTop = false,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            MeterDisplayMode.SplDbfs -> {
                MeterBarWithScale(
                    fraction = splMeterFraction(selectedLevels.currentSpl),
                    minDb = SPL_METER_MIN_DB,
                    maxDb = SPL_METER_MAX_DB,
                    shape = MeterTopBarShape,
                    fillAlpha = 1f,
                    ticksAtTop = false,
                    modifier = Modifier.fillMaxWidth(),
                )
                MeterSeam()
                MeterBarWithScale(
                    fraction = dbfsMeterFraction(selectedLevels.currentDbfs),
                    minDb = DBFS_METER_MIN_DB,
                    maxDb = DBFS_METER_MAX_DB,
                    shape = MeterBottomBarShape,
                    fillAlpha = 1f,
                    ticksAtTop = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
        ) {
            UnderlinedTab(
                label = stringResource(Res.string.noise_meter_mode_channels),
                selected = uiState.meterDisplayMode == MeterDisplayMode.LeftRight,
                onClick = { onDisplayModeSelected(MeterDisplayMode.LeftRight) },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 4.dp),
            )
            UnderlinedTab(
                label = stringResource(Res.string.noise_meter_mode_units),
                selected = uiState.meterDisplayMode == MeterDisplayMode.SplDbfs,
                onClick = { onDisplayModeSelected(MeterDisplayMode.SplDbfs) },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 4.dp),
            )
        }
        if (uiState.meterDisplayMode == MeterDisplayMode.LeftRight) {
            Spacer(Modifier.height(2.dp))
            if (uiState.isStereo) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                ) {
                    UnderlinedTab(
                        label = stringResource(Res.string.noise_channel_sum),
                        selected = uiState.selectedChannel == MeterChannel.Sum,
                        onClick = { onSelectChannel(MeterChannel.Sum) },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(vertical = 2.dp),
                        labelStyle = MaterialTheme.typography.labelMedium,
                    )
                    UnderlinedTab(
                        label = stringResource(Res.string.noise_channel_left),
                        selected = uiState.selectedChannel == MeterChannel.Left,
                        onClick = { onSelectChannel(MeterChannel.Left) },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(vertical = 2.dp),
                        labelStyle = MaterialTheme.typography.labelMedium,
                    )
                    UnderlinedTab(
                        label = stringResource(Res.string.noise_channel_right),
                        selected = uiState.selectedChannel == MeterChannel.Right,
                        onClick = { onSelectChannel(MeterChannel.Right) },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(vertical = 2.dp),
                        labelStyle = MaterialTheme.typography.labelMedium,
                    )
                }
            } else {
                Text(
                    text = stringResource(Res.string.noise_channel_mono),
                    color = Gray,
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                )
            }
        }
    }
}

/**
 * Animated horizontal bar with the green-to-yellow gradient fill and the
 * full key-point scale (labels and tick marks) overlaid on top of the bar.
 * Every meter (L/R, dB SPL, dBFS) uses the same gradient.
 */
@Composable
private fun MeterBarWithScale(
    fraction: Float,
    minDb: Float,
    maxDb: Float,
    shape: Shape,
    fillAlpha: Float = 1f,
    ticksAtTop: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val animated by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 80, easing = LinearEasing),
        label = "noiseMeterBar",
    )
    Box(
        modifier = modifier
            .height(18.dp)
            .clip(shape)
            .background(DarkGray),
    ) {
        Canvas(Modifier.matchParentSize()) {
            if (animated > 0f) {
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = MeterBarGradientColors,
                        startX = 0f,
                        endX = size.width,
                    ),
                    topLeft = Offset.Zero,
                    size = Size(size.width * animated, size.height),
                    alpha = fillAlpha,
                )
            }
        }
        MeterScaleOverlay(
            minDb = minDb,
            maxDb = maxDb,
            ticksAtTop = ticksAtTop,
            modifier = Modifier.matchParentSize(),
        )
    }
}

/**
 * Thin translucent strip placed between the upper and lower meter bars so
 * the two levels stay visually separated without a gap.
 */
@Composable
private fun MeterSeam() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(White.copy(alpha = 0.22f)),
    )
}

/**
 * Scale labels and tick marks overlaid on the meter bar. Key-point labels
 * are positioned proportionally to their dB values:
 *
 * - dB SPL (20–120 dB): `20, 40, 60, 80, 100, 120`;
 * - dBFS (−120…0 dBFS): `−120, −90, −60, −30, 0`.
 *
 * Edge labels are clamped inside the bar, intermediate ones are centered on
 * their tick so the scale reads compactly from left to right.
 */
@Composable
private fun MeterScaleOverlay(minDb: Float, maxDb: Float, ticksAtTop: Boolean, modifier: Modifier = Modifier) {
    val ticks = remember(minDb, maxDb) { meterScaleTicks(minDb, maxDb) }
    Box(modifier = modifier) {
        Canvas(Modifier.matchParentSize()) {
            val span = (maxDb - minDb).coerceAtLeast(1f)
            val tickStartY = if (ticksAtTop) 0f else size.height * 0.62f
            val tickEndY = if (ticksAtTop) size.height * 0.38f else size.height
            for (tick in ticks) {
                val fraction = ((tick - minDb) / span).coerceIn(0f, 1f)
                val x = size.width * fraction
                drawLine(
                    color = White.copy(alpha = 0.35f),
                    start = Offset(x, tickStartY),
                    end = Offset(x, tickEndY),
                    strokeWidth = 1.dp.toPx(),
                )
            }
        }
        Layout(
            content = {
                for (tick in ticks) {
                    Text(
                        text = formatNoiseTick(tick),
                        color = White.copy(alpha = 0.95f),
                        style = MaterialTheme.typography.labelSmall.copy(
                            shadow = Shadow(
                                color = Color.Black.copy(alpha = 0.85f),
                                offset = Offset(0f, 1f),
                                blurRadius = 2f,
                            ),
                        ),
                        maxLines = 1,
                    )
                }
            },
            modifier = Modifier.matchParentSize(),
        ) { measurables, constraints ->
            val placeables = measurables.map { it.measure(Constraints()) }
            val width = constraints.maxWidth
            val height = constraints.maxHeight
            layout(width, height) {
                val span = (maxDb - minDb).coerceAtLeast(1f)
                ticks.forEachIndexed { index, tick ->
                    val placeable = placeables[index]
                    val fraction = ((tick - minDb) / span).coerceIn(0f, 1f)
                    val maxX = (width - placeable.width).coerceAtLeast(0)
                    val x = (width * fraction - placeable.width / 2f)
                        .roundToInt()
                        .coerceIn(0, maxX)
                    placeable.place(x, (height - placeable.height) / 2)
                }
            }
        }
    }
}

/**
 * Key-point ticks of the meter scales.
 *
 * @param minDb Lower scale bound.
 * @param maxDb Upper scale bound.
 * @return Tick values from [minDb] to [maxDb] in ascending order.
 */
internal fun meterScaleTicks(minDb: Float, maxDb: Float): List<Float> = when {
    minDb == SPL_METER_MIN_DB && maxDb == SPL_METER_MAX_DB -> listOf(20f, 40f, 60f, 80f, 100f, 120f)
    minDb == DBFS_METER_MIN_DB && maxDb == DBFS_METER_MAX_DB -> listOf(-120f, -90f, -60f, -30f, 0f)
    else -> listOf(minDb, maxDb)
}

/**
 * Statistics block: Leq (with weighting prefix), Max, Min and Peak in equal
 * slots; falls back to a 2×2 grid on narrow widths.
 */
@Composable
private fun NoiseStatsBlock(settings: NoiseMeterSettings, levels: NoiseChannelLevels, modifier: Modifier = Modifier) {
    val leqLabel = stringResource(leqLabelRes(settings.weighting))
    val maxLabel = stringResource(Res.string.noise_stat_max)
    val minLabel = stringResource(Res.string.noise_stat_min)
    val peakLabel = stringResource(Res.string.noise_stat_peak)
    val leqValue = formatNoiseLevel(levels.leqSpl)
    val maxValue = formatNoiseLevel(levels.maxSpl)
    val minValue = formatNoiseLevel(levels.minSpl)
    val peakValue = formatNoiseLevel(levels.peakSpl)
    BoxWithConstraints(modifier = modifier) {
        if (maxWidth < 340.dp) {
            Column {
                Row(Modifier.fillMaxWidth()) {
                    NoiseStatSlot(label = leqLabel, value = leqValue)
                    NoiseStatSlot(label = maxLabel, value = maxValue)
                }
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth()) {
                    NoiseStatSlot(label = minLabel, value = minValue)
                    NoiseStatSlot(label = peakLabel, value = peakValue)
                }
            }
        } else {
            Row(Modifier.fillMaxWidth()) {
                NoiseStatSlot(label = leqLabel, value = leqValue)
                NoiseStatSlot(label = maxLabel, value = maxValue)
                NoiseStatSlot(label = minLabel, value = minValue)
                NoiseStatSlot(label = peakLabel, value = peakValue)
            }
        }
    }
}

/** Single statistics slot with a small gray label and a white value. */
@Composable
private fun RowScope.NoiseStatSlot(label: String, value: String) {
    Column(
        modifier = Modifier.weight(1f),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = label,
            color = Gray,
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.Center,
        )
        Text(
            text = value,
            color = White,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * Control block: A/C/Z frequency weighting tabs, Fast/Slow/Impulse time
 * weighting tabs (labels include their averaging time constants) and the
 * Hold/Reset buttons.
 */
@Composable
private fun NoiseControls(
    settings: NoiseMeterSettings,
    uiState: NoiseMeterUiState,
    onWeightingSelected: (FrequencyWeighting) -> Unit,
    onTimeWeightingSelected: (TimeWeighting) -> Unit,
    onHoldToggle: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val holdLabel = stringResource(Res.string.noise_hold)
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
        ) {
            for (weighting in FrequencyWeighting.entries) {
                UnderlinedTab(
                    label = stringResource(weightingAbbrRes(weighting)),
                    selected = settings.weighting == weighting,
                    onClick = { onWeightingSelected(weighting) },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 6.dp),
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
        ) {
            for (timeWeighting in TimeWeighting.entries) {
                UnderlinedTab(
                    label = timeWeightingLabel(timeWeighting),
                    selected = settings.timeWeighting == timeWeighting,
                    onClick = { onTimeWeightingSelected(timeWeighting) },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 6.dp),
                    labelStyle = MaterialTheme.typography.labelSmall,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth()) {
            TuneKitButton(
                label = if (uiState.hold) "● $holdLabel" else holdLabel,
                onClick = onHoldToggle,
                enabled = uiState.isCapturing,
                contentColor = if (uiState.hold) AccentGreen else White,
                contentPadding = PaddingValues(vertical = 10.dp),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            TuneKitButton(
                label = stringResource(Res.string.noise_reset),
                onClick = onReset,
                enabled = uiState.isCapturing,
                contentPadding = PaddingValues(vertical = 10.dp),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** Resource of the display unit matching a frequency weighting. */
private fun weightingUnitRes(weighting: FrequencyWeighting): StringResource = when (weighting) {
    FrequencyWeighting.A -> Res.string.noise_unit_dba
    FrequencyWeighting.C -> Res.string.noise_unit_dbc
    FrequencyWeighting.Z -> Res.string.noise_unit_dbz
}

/** Resource of the compact weighting tab label. */
private fun weightingAbbrRes(weighting: FrequencyWeighting): StringResource = when (weighting) {
    FrequencyWeighting.A -> Res.string.noise_weighting_a
    FrequencyWeighting.C -> Res.string.noise_weighting_c
    FrequencyWeighting.Z -> Res.string.noise_weighting_z
}

/**
 * Localized time weighting tab label with its averaging time constant(s):
 * Fast 125 ms, Slow 1 s, Impulse attack/decay 35/1500 ms.
 */
@Composable
private fun timeWeightingLabel(timeWeighting: TimeWeighting): String = when (timeWeighting) {
    TimeWeighting.Fast -> stringResource(
        Res.string.noise_time_fast,
        (timeWeighting.attackTauSeconds * 1000.0).roundToInt(),
    )

    TimeWeighting.Slow -> stringResource(
        Res.string.noise_time_slow,
        timeWeighting.decayTauSeconds.roundToInt(),
    )

    TimeWeighting.Impulse -> stringResource(
        Res.string.noise_time_impulse,
        (timeWeighting.attackTauSeconds * 1000.0).roundToInt(),
        (timeWeighting.decayTauSeconds * 1000.0).roundToInt(),
    )
}

/** Resource of the Leq label matching a frequency weighting. */
private fun leqLabelRes(weighting: FrequencyWeighting): StringResource = when (weighting) {
    FrequencyWeighting.A -> Res.string.noise_stat_leq_a
    FrequencyWeighting.C -> Res.string.noise_stat_leq_c
    FrequencyWeighting.Z -> Res.string.noise_stat_leq_z
}

/**
 * Preview of the noise meter screen with synthetic stereo data.
 */
@Preview
@Composable
private fun NoiseMeterScreenPreview() {
    TuneKitTheme {
        NoiseMeterScreen()
    }
}
