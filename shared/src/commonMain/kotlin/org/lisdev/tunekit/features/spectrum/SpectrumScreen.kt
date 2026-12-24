package org.lisdev.tunekit.features.spectrum

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf
import org.jetbrains.compose.resources.stringResource
import org.lisdev.tunekit.core.audio.AudioFormatSpec
import org.lisdev.tunekit.core.audio.MicrophonePermissionBridge
import org.lisdev.tunekit.core.audio.MicrophonePermissionStatus
import org.lisdev.tunekit.core.dsp.LatencyBreakdown
import org.lisdev.tunekit.core.dsp.SPECTRUM_FLOOR_DB
import org.lisdev.tunekit.core.dsp.SpectrumPeak
import org.lisdev.tunekit.core.dsp.quantizeDbfs
import org.lisdev.tunekit.core.settings.SpectrumSettings
import org.lisdev.tunekit.core.settings.SpectrumViewMode
import org.lisdev.tunekit.ui.components.MicrophonePermissionDialog
import org.lisdev.tunekit.ui.components.ScreenActivityEffect
import org.lisdev.tunekit.ui.components.UnderlinedTab
import org.lisdev.tunekit.ui.theme.AccentGreen
import org.lisdev.tunekit.ui.theme.Black
import org.lisdev.tunekit.ui.theme.DarkGray
import org.lisdev.tunekit.ui.theme.Gray
import org.lisdev.tunekit.ui.theme.TuneKitTheme
import org.lisdev.tunekit.ui.theme.White
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.spectrum_cursor_age
import tunekit.shared.generated.resources.spectrum_cursor_map
import tunekit.shared.generated.resources.spectrum_cursor_spectrum
import tunekit.shared.generated.resources.spectrum_dbfs_value
import tunekit.shared.generated.resources.spectrum_hold
import tunekit.shared.generated.resources.spectrum_latency
import tunekit.shared.generated.resources.spectrum_mode_both
import tunekit.shared.generated.resources.spectrum_mode_map
import tunekit.shared.generated.resources.spectrum_mode_spectrum
import tunekit.shared.generated.resources.spectrum_no_value
import tunekit.shared.generated.resources.spectrum_ok
import tunekit.shared.generated.resources.spectrum_record
import tunekit.shared.generated.resources.spectrum_recording_error_message
import tunekit.shared.generated.resources.spectrum_recording_error_title
import tunekit.shared.generated.resources.spectrum_recording_saved_title
import tunekit.shared.generated.resources.spectrum_reset
import tunekit.shared.generated.resources.spectrum_status_live
import tunekit.shared.generated.resources.spectrum_status_silence
import tunekit.shared.generated.resources.spectrum_stop
import tunekit.shared.generated.resources.unit_hz
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Settings rendered inside Compose previews of the spectrum screen.
 */
private val PreviewSpectrumSettings = SpectrumSettings()

/**
 * Slow UI state rendered inside Compose previews of the spectrum screen.
 */
private val PreviewSpectrumUiState = SpectrumUiState(
    holdEnabled = true,
    microphonePermission = MicrophonePermissionStatus.Granted,
    isCapturing = true,
    a4ReferenceHz = 440f,
)

/**
 * Synthetic preview spectrum levels with a peak near 440 Hz.
 *
 * @param fftSize FFT window length used for the bin geometry.
 */
private fun previewSpectrumLevels(fftSize: Int): FloatArray {
    val binCount = fftSize / 2 + 1
    val sampleRate = AudioFormatSpec.SAMPLE_RATE.toFloat()
    fun peakAt(frequencyHz: Float, levelDb: Float, width: Float): (Float) -> Float = { f ->
        val offset = ln(f / frequencyHz) / width
        levelDb - 60f * offset * offset
    }
    val peaks = listOf(
        peakAt(440f, -12f, 0.02f),
        peakAt(880f, -36f, 0.02f),
        peakAt(1_320f, -48f, 0.025f),
        peakAt(2_500f, -60f, 0.03f),
    )
    return FloatArray(binCount) { bin ->
        val frequency = bin * sampleRate / fftSize
        var level = -96f
        for (peak in peaks) {
            val candidate = peak(frequency)
            if (candidate > level) level = candidate
        }
        level.coerceIn(SPECTRUM_FLOOR_DB, 0f)
    }
}

/**
 * Synthetic preview waterfall rows over the last ten seconds.
 *
 * @param fftSize FFT window length used for the row geometry.
 */
private fun previewSpectrumRows(fftSize: Int = 4096): PersistentList<SpectrumMapRow> {
    val base = previewSpectrumLevels(fftSize)
    var rows = persistentListOf<SpectrumMapRow>()
    for (rowIndex in 0 until 11) {
        val time = 2.0 + rowIndex.toDouble()
        val offsetDb = ((rowIndex % 4) - 1.5f) * 4f
        val levelsQ = ByteArray(base.size) { bin ->
            quantizeDbfs((base[bin] + offsetDb).coerceIn(SPECTRUM_FLOOR_DB, 0f)).toByte()
        }
        rows = rows.adding(SpectrumMapRow(timestampSeconds = time, levelsQ = levelsQ))
    }
    return rows
}

/**
 * Sample fast state rendered inside Compose previews; complements
 * [PreviewSpectrumSettings] and [PreviewSpectrumUiState].
 */
private val PreviewSpectrumFastState = SpectrumFastState(
    frameIndex = 0L,
    levelsDb = previewSpectrumLevels(4096),
    peak = SpectrumPeak(bin = 41, frequencyHz = 440f, levelDb = -12.3f),
    peakFrequencyHz = 440f,
    peakLevelDb = -12.3f,
    status = SpectrumStatus.Live,
    latency = LatencyBreakdown(
        sampleDelaySamples = 0,
        fftSamples = 4096,
        hopSamples = 2048,
        sampleRate = AudioFormatSpec.SAMPLE_RATE,
        averagingTauMs = 300,
    ),
    timestampSeconds = 12.0,
    intervalSeconds = 2048f / AudioFormatSpec.SAMPLE_RATE,
    map = SpectrumMapState(rows = previewSpectrumRows()),
    fftSizeSamples = 4096,
    sampleRateHz = AudioFormatSpec.SAMPLE_RATE,
)

/**
 * Returns the slow spectrum UI state for the current composition: a sample
 * state inside Compose previews and the ViewModel state otherwise.
 */
@Composable
internal fun rememberSpectrumUiState(): SpectrumUiState {
    if (LocalInspectionMode.current) return PreviewSpectrumUiState
    val viewModel: SpectrumViewModel = viewModel()
    return viewModel.uiState.collectAsState().value
}

/**
 * Returns the fast per-frame spectrum state for the current composition:
 * a sample state inside Compose previews and the ViewModel state otherwise.
 */
@Composable
internal fun rememberSpectrumFastState(): SpectrumFastState {
    if (LocalInspectionMode.current) return PreviewSpectrumFastState
    val viewModel: SpectrumViewModel = viewModel()
    return viewModel.fastState.collectAsState().value
}

/**
 * Returns the shared spectrum settings for the current composition: default
 * settings inside Compose previews and the repository state otherwise.
 */
@Composable
internal fun rememberSpectrumSettingsState(): SpectrumSettings {
    if (LocalInspectionMode.current) return PreviewSpectrumSettings
    val viewModel: SpectrumViewModel = viewModel()
    return viewModel.settings.collectAsState().value
}

/**
 * Returns the spectrum ViewModel of the composition, or `null` inside a
 * Compose preview where no ViewModel can be created.
 */
@Composable
internal fun rememberSpectrumViewModelOrNull(): SpectrumViewModel? {
    if (LocalInspectionMode.current) {
        return null
    }
    return viewModel()
}

/**
 * Screen of the spectrum analyzer tool.
 *
 * Layout: a two-row top bar (mode tabs, Hold/Reset controls, current main
 * peak values, status and cursor line) above the visualization area that
 * fills the rest of the space between the top bar and the bottom
 * navigation. The floor slider and the estimated latency are overlaid on
 * the visualization. The microphone permission pop-up is the shared
 * component used by every microphone tool.
 *
 * @param modifier Modifier for the screen root.
 */
@Composable
fun SpectrumScreen(
    modifier: Modifier = Modifier,
) {
    val state = rememberSpectrumUiState()
    val settings = rememberSpectrumSettingsState()
    val viewModel = rememberSpectrumViewModelOrNull()
    ScreenActivityEffect(viewModel)
    var permissionDialogDismissed by rememberSaveable { mutableStateOf(false) }
    val permissionStatus = state.microphonePermission

    LaunchedEffect(permissionStatus) {
        permissionDialogDismissed = false
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            SpectrumTopBarControls(
                state = state,
                settings = settings,
                viewModel = viewModel,
            )
            SpectrumValuesBlock(
                state = state,
                settings = settings,
            )
            SpectrumVisualizationArea(
                state = state,
                settings = settings,
                viewModel = viewModel,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            )
        }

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

        val recordingResult = state.recordingResult
        if (recordingResult != null) {
            SpectrumRecordingResultDialog(
                result = recordingResult,
                onDismiss = { viewModel?.dismissRecordingResult() },
            )
        }
    }
}

/**
 * Short confirmation dialog of the finished recording listing the saved
 * file locations, or reporting that files could not be saved.
 */
@Composable
private fun SpectrumRecordingResultDialog(
    result: SpectrumRecordingResult,
    onDismiss: () -> Unit,
) {
    val title = stringResource(
        if (result.files.isNotEmpty()) {
            Res.string.spectrum_recording_saved_title
        } else {
            Res.string.spectrum_recording_error_title
        },
    )
    val errorMessage = stringResource(Res.string.spectrum_recording_error_message)
    val okLabel = stringResource(Res.string.spectrum_ok)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                result.files.forEach { path ->
                    Text(
                        text = path,
                        color = White,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (result.failed) {
                    if (result.files.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                    }
                    Text(
                        text = errorMessage,
                        color = Gray,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(okLabel)
            }
        },
    )
}

/**
 * First row of the top bar: compact mode tabs on the left and the Hold /
 * Reset controls on the right. In map-only mode Hold and Reset are hidden.
 * On narrow screens the two groups wrap within the bar.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpectrumTopBarControls(
    state: SpectrumUiState,
    settings: SpectrumSettings,
    viewModel: SpectrumViewModel?,
) {
    val spectrumLabel = stringResource(Res.string.spectrum_mode_spectrum)
    val mapLabel = stringResource(Res.string.spectrum_mode_map)
    val bothLabel = stringResource(Res.string.spectrum_mode_both)
    val holdLabel = stringResource(Res.string.spectrum_hold)
    val resetLabel = stringResource(Res.string.spectrum_reset)
    val recordLabel = stringResource(
        if (state.isRecording) Res.string.spectrum_stop else Res.string.spectrum_record,
    )
    val mode = settings.viewMode
    val canRecord = state.microphonePermission == MicrophonePermissionStatus.Granted
    val recordEnabled = !state.isFinalizing && (state.isRecording || canRecord)
    val recordColor = when {
        state.isRecording -> AccentGreen
        !recordEnabled -> DarkGray
        else -> White
    }
    val onModeSelected: (SpectrumViewMode) -> Unit = remember(viewModel) {
        { selected -> viewModel?.setViewMode(selected) }
    }
    val onHoldClick: () -> Unit = remember(viewModel, state.holdEnabled) {
        { viewModel?.setHoldEnabled(!state.holdEnabled) }
    }
    val onResetClick: () -> Unit = remember(viewModel) {
        { viewModel?.resetPeakHold() }
    }
    val onRecordClick: () -> Unit = remember(viewModel, state.isRecording) {
        {
            if (state.isRecording) {
                viewModel?.stopRecording()
            } else {
                viewModel?.startRecording()
            }
        }
    }

    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            UnderlinedTab(
                label = spectrumLabel,
                selected = mode == SpectrumViewMode.Spectrum,
                onClick = { onModeSelected(SpectrumViewMode.Spectrum) },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            )
            UnderlinedTab(
                label = mapLabel,
                selected = mode == SpectrumViewMode.Map,
                onClick = { onModeSelected(SpectrumViewMode.Map) },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            )
            UnderlinedTab(
                label = bothLabel,
                selected = mode == SpectrumViewMode.Both,
                onClick = { onModeSelected(SpectrumViewMode.Both) },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (mode != SpectrumViewMode.Map) {
                TopBarAction(
                    text = holdLabel,
                    color = if (state.holdEnabled) AccentGreen else Gray,
                    onClick = onHoldClick,
                )
                TopBarAction(
                    text = resetLabel,
                    color = White,
                    onClick = onResetClick,
                )
            }
            TopBarAction(
                text = recordLabel,
                color = recordColor,
                enabled = recordEnabled,
                onClick = onRecordClick,
            )
            if (state.isRecording) {
                Box(
                    modifier = Modifier
                        .padding(start = 2.dp)
                        .size(8.dp)
                        .background(AccentGreen, CircleShape),
                )
                Text(
                    text = formatRecordingTimer(state.recordingElapsedSeconds),
                    color = White,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
        }
    }
}

/**
 * Compact text action of the spectrum top bar.
 */
@Composable
private fun TopBarAction(
    text: String,
    color: Color,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    Text(
        text = text,
        color = if (enabled) color else DarkGray,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
    )
}

/**
 * Second row of the top bar: main peak frequency and nearest note, peak
 * level and Live/Silence status, and the cursor line when a cursor is
 * active. The displayed numbers are interpolated towards the latest frame
 * for smoothness.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpectrumValuesBlock(
    state: SpectrumUiState,
    settings: SpectrumSettings,
) {
    val fast = rememberSpectrumFastState()
    val hzUnit = stringResource(Res.string.unit_hz)
    val placeholder = stringResource(Res.string.spectrum_no_value)
    val durationMs = (fast.intervalSeconds * 1000f).roundToInt().coerceIn(16, 400)
    val animationSpec = remember(durationMs) {
        tween<Float>(durationMillis = durationMs, easing = LinearEasing)
    }
    val displayFrequency by animateFloatAsState(
        targetValue = if (fast.hasFrame) fast.peakFrequencyHz else 0f,
        animationSpec = animationSpec,
        label = "spectrum-peak-frequency",
    )
    val displayLevel by animateFloatAsState(
        targetValue = if (fast.hasFrame) fast.peakLevelDb else SPECTRUM_FLOOR_DB,
        animationSpec = animationSpec,
        label = "spectrum-peak-level",
    )
    val hasFrame = fast.hasFrame
    val frequencyText = if (hasFrame) {
        formatFrequencyHz(displayFrequency) + " " + hzUnit
    } else {
        placeholder
    }
    val noteText = if (hasFrame) {
        formatNoteLabel(displayFrequency, state.a4ReferenceHz) ?: placeholder
    } else {
        placeholder
    }
    val levelText = if (hasFrame) {
        stringResource(Res.string.spectrum_dbfs_value, formatDbfs(displayLevel))
    } else {
        placeholder
    }
    val live = fast.status == SpectrumStatus.Live
    val statusText = stringResource(
        if (live) Res.string.spectrum_status_live else Res.string.spectrum_status_silence,
    )
    val cursorLine = spectrumCursorLine(state, settings, fast, hzUnit)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = frequencyText,
                    color = if (hasFrame) White else Gray,
                    style = MaterialTheme.typography.displayMedium.copy(
                        fontSize = 28.sp,
                        lineHeight = 32.sp,
                    ),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = noteText,
                    color = Gray,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = levelText,
                    color = if (hasFrame) White else Gray,
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = statusText,
                    color = if (live) AccentGreen else Gray,
                    style = MaterialTheme.typography.titleSmall,
                )
            }
        }
        if (cursorLine != null) {
            Text(
                text = cursorLine,
                color = Gray,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/**
 * Builds the localized cursor line for the values block, or `null` when no
 * cursor is active or its live readout is not available yet.
 */
@Composable
private fun spectrumCursorLine(
    state: SpectrumUiState,
    settings: SpectrumSettings,
    fast: SpectrumFastState,
    hzUnit: String,
): String? {
    val cursor = state.cursor ?: return null
    val readout = fast.cursorReadout ?: return null
    val frequencyText = formatFrequencyHz(cursor.frequencyHz) + " " + hzUnit
    val useMap = settings.viewMode == SpectrumViewMode.Map ||
        (settings.viewMode == SpectrumViewMode.Both && cursor.mapTimeSeconds != null)
    return if (useMap) {
        val level = readout.mapLevelDb
        val age = readout.mapRowAgeSeconds
        if (level != null && age != null) {
            val levelText = stringResource(Res.string.spectrum_dbfs_value, formatDbfs(level))
            val ageText = stringResource(Res.string.spectrum_cursor_age, formatSecondsValue(age))
            stringResource(Res.string.spectrum_cursor_map, frequencyText, levelText, ageText)
        } else {
            null
        }
    } else {
        val level = readout.frameLevelDb
        if (level != null) {
            val levelText = stringResource(Res.string.spectrum_dbfs_value, formatDbfs(level))
            stringResource(Res.string.spectrum_cursor_spectrum, frequencyText, levelText)
        } else {
            null
        }
    }
}

/**
 * Visualization area: the spectrum graph, the waterfall map or both
 * depending on the selected mode, with the floor slider overlaid on the
 * left edge and the estimated latency label in the top-right corner.
 */
@Composable
private fun SpectrumVisualizationArea(
    state: SpectrumUiState,
    settings: SpectrumSettings,
    viewModel: SpectrumViewModel?,
    modifier: Modifier = Modifier,
) {
    val fast = rememberSpectrumFastState()
    val preview = LocalInspectionMode.current
    val holder = remember {
        SpectrumAnimationHolder().also {
            if (preview && PreviewSpectrumFastState.hasFrame) {
                it.onNewFrame(PreviewSpectrumFastState)
            }
        }
    }
    val tick = remember { mutableStateOf(0L) }
    val renderVersion = remember { mutableStateOf(0) }
    val textMeasurer = rememberTextMeasurer()
    val onGraphTap: (Float) -> Unit = remember(viewModel) {
        { frequency -> viewModel?.onSpectrumTap(frequency) }
    }
    val onMapTap: (Float, Double) -> Unit = remember(viewModel) {
        { frequency, time -> viewModel?.onMapTap(frequency, time) }
    }
    val onFloorChange: (Float) -> Unit = remember(viewModel) {
        { floor -> viewModel?.setFloorDb(floor) }
    }

    LaunchedEffect(fast.frameIndex) {
        if (fast.hasFrame) {
            holder.onNewFrame(fast)
        } else {
            holder.clear()
        }
        renderVersion.value += 1
    }

    LaunchedEffect(fast.frameIndex, state.isCapturing, state.holdEnabled) {
        if (preview) return@LaunchedEffect
        while (true) {
            val active = state.isCapturing ||
                holder.isTransitionActive() ||
                holder.isHoldAnimationActive()
            if (!active) break
            withFrameNanos { tick.value = it }
        }
    }

    Box(modifier = modifier.background(Black)) {
        when (settings.viewMode) {
            SpectrumViewMode.Spectrum -> {
                SpectrumGraphView(
                    settings = settings,
                    ui = state,
                    holder = holder,
                    tick = tick,
                    renderVersion = renderVersion,
                    textMeasurer = textMeasurer,
                    onTapFrequency = onGraphTap,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            SpectrumViewMode.Map -> {
                SpectrumMapView(
                    settings = settings,
                    ui = state,
                    map = fast.map,
                    holder = holder,
                    tick = tick,
                    renderVersion = renderVersion,
                    textMeasurer = textMeasurer,
                    onTapMap = onMapTap,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            SpectrumViewMode.Both -> {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val landscape = maxWidth >= maxHeight
                    if (landscape) {
                        Row(modifier = Modifier.fillMaxSize()) {
                            SpectrumGraphView(
                                settings = settings,
                                ui = state,
                                holder = holder,
                                tick = tick,
                                renderVersion = renderVersion,
                                textMeasurer = textMeasurer,
                                onTapFrequency = onGraphTap,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            )
                            SpectrumMapView(
                                settings = settings,
                                ui = state,
                                map = fast.map,
                                holder = holder,
                                tick = tick,
                                renderVersion = renderVersion,
                                textMeasurer = textMeasurer,
                                onTapMap = onMapTap,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            )
                        }
                    } else {
                        Column(modifier = Modifier.fillMaxSize()) {
                            SpectrumGraphView(
                                settings = settings,
                                ui = state,
                                holder = holder,
                                tick = tick,
                                renderVersion = renderVersion,
                                textMeasurer = textMeasurer,
                                onTapFrequency = onGraphTap,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                            )
                            SpectrumMapView(
                                settings = settings,
                                ui = state,
                                map = fast.map,
                                holder = holder,
                                tick = tick,
                                renderVersion = renderVersion,
                                textMeasurer = textMeasurer,
                                onTapMap = onMapTap,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                            )
                        }
                    }
                }
            }
        }

        SpectrumFloorSlider(
            floorDb = settings.floorDb,
            onFloorChange = onFloorChange,
            enabled = !state.isRecording,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 2.dp),
        )

        SpectrumLatencyLabel(
            settings = settings,
            fast = fast,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 8.dp, end = 8.dp),
        )
    }
}

/**
 * Estimated digital path latency shown in the top-right corner of the
 * visualization area: `Latency ~382 ms`.
 */
@Composable
private fun SpectrumLatencyLabel(
    settings: SpectrumSettings,
    fast: SpectrumFastState,
    modifier: Modifier = Modifier,
) {
    val fallbackMs = remember(settings.fftSize, settings.overlap, settings.averaging) {
        LatencyBreakdown(
            sampleDelaySamples = 0,
            fftSamples = settings.fftSize.samples,
            hopSamples = settings.overlap.hopSamples(settings.fftSize),
            sampleRate = AudioFormatSpec.SAMPLE_RATE,
            averagingTauMs = settings.averaging.tauMs,
        ).latencyRoundedMs
    }
    val latencyMs = fast.latency?.latencyRoundedMs ?: fallbackMs
    Text(
        text = stringResource(Res.string.spectrum_latency, latencyMs),
        color = Gray,
        style = MaterialTheme.typography.labelSmall,
        modifier = modifier,
    )
}

/**
 * Preview of the full spectrum screen before any frame arrives.
 */
@Preview
@Composable
private fun SpectrumScreenPreview() {
    TuneKitTheme {
        SpectrumScreen()
    }
}
