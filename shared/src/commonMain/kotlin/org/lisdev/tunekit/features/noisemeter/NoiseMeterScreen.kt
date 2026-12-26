package org.lisdev.tunekit.features.noisemeter

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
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
import tunekit.shared.generated.resources.mic_permission_request
import tunekit.shared.generated.resources.noise_channel_left
import tunekit.shared.generated.resources.noise_channel_mono
import tunekit.shared.generated.resources.noise_channel_right
import tunekit.shared.generated.resources.noise_channel_state_description
import tunekit.shared.generated.resources.noise_channel_toggle_description
import tunekit.shared.generated.resources.noise_clip
import tunekit.shared.generated.resources.noise_hold
import tunekit.shared.generated.resources.noise_meter_description
import tunekit.shared.generated.resources.noise_meter_scale_dbfs
import tunekit.shared.generated.resources.noise_meter_scale_spl
import tunekit.shared.generated.resources.noise_meter_unit_state_description
import tunekit.shared.generated.resources.noise_meter_unit_toggle_description
import tunekit.shared.generated.resources.noise_processed_source
import tunekit.shared.generated.resources.noise_reset
import tunekit.shared.generated.resources.noise_stat_leq_a
import tunekit.shared.generated.resources.noise_stat_leq_c
import tunekit.shared.generated.resources.noise_stat_leq_z
import tunekit.shared.generated.resources.noise_stat_max
import tunekit.shared.generated.resources.noise_stat_min
import tunekit.shared.generated.resources.noise_stat_peak
import tunekit.shared.generated.resources.noise_status_calibrated
import tunekit.shared.generated.resources.noise_status_uncalibrated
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
import tunekit.shared.generated.resources.symbol_separator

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
    selectedChannel = MeterChannel.Left,
    meterUnit = MeterUnit.Spl,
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
        history = history.adding(NoiseGraphPoint(time, level))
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
    leftHistory = previewNoiseHistory(0f),
    rightHistory = previewNoiseHistory(-3.5f),
    graphWindowSeconds = 60,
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
 * Portrait layout from top to bottom: the scrolling level history graph, the
 * large current level with its status line, the horizontal dB meter
 * (channel/unit labels switch L/R and dB SPL/dBFS on tap), the statistics
 * block (`Leq`, Max, Min, Peak), the A/C/Z and Fast/Slow/Impulse selectors
 * and the Hold/Reset buttons. Landscape splits into two columns: the graph on
 * the left and the values, meter, statistics and controls on the right.
 * Capture starts automatically while the screen is active and the
 * microphone permission is granted; Hold pauses measurement and Reset clears
 * the accumulated statistics.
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
                    .padding(12.dp),
            ) {
                NoiseLevelGraph(
                    history = history,
                    nowSeconds = fastState.timestampSeconds,
                    windowSeconds = settings.graphWindowSeconds,
                    calibrationOffsetDb = settings.calibrationOffsetDb,
                    capturing = uiState.isCapturing,
                    paused = uiState.hold,
                    modifier = Modifier
                        .weight(0.48f)
                        .fillMaxHeight(),
                )
                Spacer(Modifier.width(12.dp))
                Column(
                    modifier = Modifier
                        .weight(0.52f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                ) {
                    NoiseValueBlock(
                        settings = settings,
                        levels = levels,
                        processedSource = uiState.processedSource,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    NoiseDbMeter(
                        levels = levels,
                        unit = uiState.meterUnit,
                        isStereo = uiState.isStereo,
                        selectedChannel = uiState.selectedChannel,
                        onToggleChannel = { viewModel?.toggleMeterChannel() },
                        onToggleUnit = { viewModel?.toggleMeterUnit() },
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
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                NoiseLevelGraph(
                    history = history,
                    nowSeconds = fastState.timestampSeconds,
                    windowSeconds = settings.graphWindowSeconds,
                    calibrationOffsetDb = settings.calibrationOffsetDb,
                    capturing = uiState.isCapturing,
                    paused = uiState.hold,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp),
                )
                Spacer(Modifier.height(8.dp))
                NoiseValueBlock(
                    settings = settings,
                    levels = levels,
                    processedSource = uiState.processedSource,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                NoiseDbMeter(
                    levels = levels,
                    unit = uiState.meterUnit,
                    isStereo = uiState.isStereo,
                    selectedChannel = uiState.selectedChannel,
                    onToggleChannel = { viewModel?.toggleMeterChannel() },
                    onToggleUnit = { viewModel?.toggleMeterUnit() },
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
 * Current level block: large value with weighting unit, status line
 * (`A · Fast · Calibrated`) and the clipping indicator.
 */
@Composable
private fun NoiseValueBlock(
    settings: NoiseMeterSettings,
    levels: NoiseChannelLevels,
    processedSource: Boolean,
    modifier: Modifier = Modifier,
) {
    val valueText = formatNoiseLevel(levels.currentSpl)
    val unitLabel = stringResource(weightingUnitRes(settings.weighting))
    val weightingLabel = stringResource(weightingAbbrRes(settings.weighting))
    val timeLabel = stringResource(timeWeightingRes(settings.timeWeighting))
    val calibrationLabel = stringResource(
        if (settings.calibrated) Res.string.noise_status_calibrated else Res.string.noise_status_uncalibrated,
    )
    val separator = stringResource(Res.string.symbol_separator)
    val baseStatusLine = "$weightingLabel $separator $timeLabel $separator $calibrationLabel"
    val statusLine = if (processedSource) {
        "$baseStatusLine $separator ${stringResource(Res.string.noise_processed_source)}"
    } else {
        baseStatusLine
    }
    val clipLabel = stringResource(Res.string.noise_clip)
    val valueDescription = stringResource(Res.string.noise_value_description, valueText, unitLabel)
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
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
        Spacer(Modifier.height(2.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(
                text = statusLine,
                color = Gray,
                style = MaterialTheme.typography.bodySmall,
            )
            if (levels.clipped) {
                Text(
                    text = " $separator $clipLabel",
                    color = AccentGreen,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

/**
 * Horizontal dB meter shown under the current value. The channel label
 * switches L/R on tap in stereo and the unit label switches dB SPL/dBFS; in
 * mono the channel label shows `M` and does not react to taps.
 */
@Composable
private fun NoiseDbMeter(
    levels: NoiseChannelLevels,
    unit: MeterUnit,
    isStereo: Boolean,
    selectedChannel: MeterChannel,
    onToggleChannel: () -> Unit,
    onToggleUnit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val meterDescription = stringResource(Res.string.noise_meter_description)
    val channelLabel = stringResource(
        when {
            !isStereo -> Res.string.noise_channel_mono
            selectedChannel == MeterChannel.Left -> Res.string.noise_channel_left
            else -> Res.string.noise_channel_right
        },
    )
    val unitLabel = stringResource(
        if (unit == MeterUnit.Spl) Res.string.noise_meter_scale_spl else Res.string.noise_meter_scale_dbfs,
    )
    val targetFraction = if (unit == MeterUnit.Spl) {
        splMeterFraction(levels.currentSpl)
    } else {
        dbfsMeterFraction(levels.currentDbfs)
    }
    val fraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = tween(durationMillis = 80, easing = LinearEasing),
        label = "noiseDbMeter",
    )
    val channelToggleDescription = stringResource(Res.string.noise_channel_toggle_description)
    val channelStateDescription = stringResource(Res.string.noise_channel_state_description, channelLabel)
    val unitToggleDescription = stringResource(Res.string.noise_meter_unit_toggle_description)
    val unitStateDescription = stringResource(Res.string.noise_meter_unit_state_description, unitLabel)
    val minTick = formatNoiseTick(if (unit == MeterUnit.Spl) SPL_METER_MIN_DB else DBFS_METER_MIN_DB)
    val maxTick = formatNoiseTick(if (unit == MeterUnit.Spl) SPL_METER_MAX_DB else DBFS_METER_MAX_DB)

    Column(
        modifier = modifier.semantics { contentDescription = meterDescription },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isStereo) {
                Text(
                    text = channelLabel,
                    color = White,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable(role = Role.Button, onClick = onToggleChannel)
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                        .semantics { contentDescription = "$channelStateDescription. $channelToggleDescription" },
                )
            } else {
                Text(
                    text = channelLabel,
                    color = Gray,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = unitLabel,
                color = White,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(role = Role.Button, onClick = onToggleUnit)
                    .padding(horizontal = 6.dp, vertical = 4.dp)
                    .semantics { contentDescription = "$unitStateDescription. $unitToggleDescription" },
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(12.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(DarkGray),
        ) {
            if (fraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .fillMaxHeight()
                        .background(White),
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(text = minTick, color = Gray, style = MaterialTheme.typography.labelSmall)
            Text(text = maxTick, color = Gray, style = MaterialTheme.typography.labelSmall)
        }
    }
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
 * weighting tabs and the Hold/Reset buttons.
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
                    label = stringResource(timeWeightingRes(timeWeighting)),
                    selected = settings.timeWeighting == timeWeighting,
                    onClick = { onTimeWeightingSelected(timeWeighting) },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 6.dp),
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

/** Resource of the time weighting tab label. */
private fun timeWeightingRes(timeWeighting: TimeWeighting): StringResource = when (timeWeighting) {
    TimeWeighting.Fast -> Res.string.noise_time_fast
    TimeWeighting.Slow -> Res.string.noise_time_slow
    TimeWeighting.Impulse -> Res.string.noise_time_impulse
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
