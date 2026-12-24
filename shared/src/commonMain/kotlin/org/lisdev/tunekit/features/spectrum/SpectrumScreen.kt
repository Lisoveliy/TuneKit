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
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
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
import tunekit.shared.generated.resources.spectrum_peak
import tunekit.shared.generated.resources.spectrum_option_ms
import tunekit.shared.generated.resources.spectrum_option_off
import tunekit.shared.generated.resources.spectrum_record
import tunekit.shared.generated.resources.spectrum_recording_error_message
import tunekit.shared.generated.resources.spectrum_recording_error_title
import tunekit.shared.generated.resources.spectrum_recording_saved_title
import tunekit.shared.generated.resources.spectrum_reset
import tunekit.shared.generated.resources.spectrum_status_live
import tunekit.shared.generated.resources.spectrum_status_silence
import tunekit.shared.generated.resources.spectrum_stop
import tunekit.shared.generated.resources.unit_hz
import kotlin.math.ln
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
 * Layout: an adaptive top bar (in landscape a single row with mode tabs on
 * the left, fixed-width peak values in the center and controls on the right;
 * in portrait separate rows for mode tabs, controls and peak values) above
 * the visualization area that fills the rest of the space between the top
 * bar and the bottom navigation. The cursor readout is overlaid in the top
 * left of the visualization, the floor slider is an invisible full-height
 * hit area on the graph pane and the latency breakdown is shown above the
 * frequency in the values block. The microphone permission pop-up is the
 * shared component used by every microphone tool.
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
    var frozenSpectrum by remember { mutableStateOf<FrozenSpectrumSnapshot?>(null) }
    val permissionStatus = state.microphonePermission

    LaunchedEffect(permissionStatus) {
        permissionDialogDismissed = false
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val landscape = maxWidth >= maxHeight && maxWidth >= 700.dp
        Column(modifier = Modifier.fillMaxSize()) {
            SpectrumTopBar(
                state = state,
                settings = settings,
                viewModel = viewModel,
                landscape = landscape,
                frozen = frozenSpectrum,
            )
            SpectrumVisualizationArea(
                state = state,
                settings = settings,
                viewModel = viewModel,
                frozenSpectrum = frozenSpectrum,
                onFrozenSpectrumChange = { frozenSpectrum = it },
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

/** Width reserved for the fixed-width main peak frequency text. */
private val ValueFrequencyTextWidth = 112.dp

/** Width reserved for the fixed-width nearest note label. */
private val ValueNoteWidth = 24.dp

/** Width of the whole fixed-width frequency slot including the note. */
private val ValueFrequencySlotWidth = 140.dp

/** Width reserved for the peak level value. */
private val ValueLevelSlotWidth = 86.dp

/** Width reserved for the Live/Silence status. */
private val ValueStatusSlotWidth = 54.dp

/** Height of the fixed-width values row; values are centered vertically. */
private val ValueRowHeight = 26.dp

/** Gap between the fixed-width value slots. */
private val ValueSlotGap = 6.dp

/**
 * Adaptive top bar of the spectrum screen.
 *
 * Landscape uses one row: mode tabs on the left, the fixed-width peak
 * values in the center and the controls on the right. Portrait uses two
 * compact rows: mode tabs and all controls together on one line, then the
 * peak values. In map-only mode Peak, Hold and Reset are hidden.
 */
@Composable
private fun SpectrumTopBar(
    state: SpectrumUiState,
    settings: SpectrumSettings,
    viewModel: SpectrumViewModel?,
    landscape: Boolean,
    frozen: FrozenSpectrumSnapshot?,
) {
    if (landscape) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpectrumModeTabs(settings = settings, viewModel = viewModel)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                SpectrumValuesBlock(
                    state = state,
                    frozen = frozen,
                    modifier = Modifier,
                    horizontalAlignment = Alignment.CenterHorizontally,
                )
            }
            SpectrumControls(
                state = state,
                settings = settings,
                viewModel = viewModel,
            )
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SpectrumModeTabs(
                    settings = settings,
                    viewModel = viewModel,
                    compact = true,
                )
                SpectrumControls(
                    state = state,
                    settings = settings,
                    viewModel = viewModel,
                    compact = true,
                )
            }
            SpectrumValuesBlock(
                state = state,
                frozen = frozen,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalAlignment = Alignment.Start,
            )
        }
    }
}

/**
 * Mode tabs of the top bar: Spectrum, Map and the combined view.
 */
@Composable
private fun SpectrumModeTabs(
    settings: SpectrumSettings,
    viewModel: SpectrumViewModel?,
    compact: Boolean = false,
) {
    val spectrumLabel = stringResource(Res.string.spectrum_mode_spectrum)
    val mapLabel = stringResource(Res.string.spectrum_mode_map)
    val bothLabel = stringResource(Res.string.spectrum_mode_both)
    val mode = settings.viewMode
    val horizontalPadding = if (compact) 1.dp else 8.dp
    val labelStyle = if (compact) {
        MaterialTheme.typography.titleSmall.copy(fontSize = 12.sp)
    } else {
        MaterialTheme.typography.titleSmall
    }
    val onModeSelected: (SpectrumViewMode) -> Unit = remember(viewModel) {
        { selected -> viewModel?.setViewMode(selected) }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        UnderlinedTab(
            label = spectrumLabel,
            selected = mode == SpectrumViewMode.Spectrum,
            onClick = { onModeSelected(SpectrumViewMode.Spectrum) },
            contentPadding = PaddingValues(horizontal = horizontalPadding, vertical = 6.dp),
            labelStyle = labelStyle,
        )
        UnderlinedTab(
            label = mapLabel,
            selected = mode == SpectrumViewMode.Map,
            onClick = { onModeSelected(SpectrumViewMode.Map) },
            contentPadding = PaddingValues(horizontal = horizontalPadding, vertical = 6.dp),
            labelStyle = labelStyle,
        )
        UnderlinedTab(
            label = bothLabel,
            selected = mode == SpectrumViewMode.Both,
            onClick = { onModeSelected(SpectrumViewMode.Both) },
            contentPadding = PaddingValues(horizontal = horizontalPadding, vertical = 6.dp),
            labelStyle = labelStyle,
        )
    }
}

/**
 * Control group of the top bar: recording indicator (green dot and timer)
 * to the left of the Peak / Hold / Reset / Record buttons. Peak has a status
 * dot showing whether peak hold is active; Hold freezes the spectrum graph.
 */
@Composable
private fun SpectrumControls(
    state: SpectrumUiState,
    settings: SpectrumSettings,
    viewModel: SpectrumViewModel?,
    compact: Boolean = false,
) {
    val peakLabel = stringResource(Res.string.spectrum_peak)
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
    val actionPadding = if (compact) 1.dp else 6.dp
    val dotGap = if (compact) 2.dp else 4.dp
    val actionStyle = if (compact) {
        MaterialTheme.typography.titleSmall.copy(fontSize = 12.sp)
    } else {
        MaterialTheme.typography.titleSmall
    }
    val onPeakClick: () -> Unit = remember(viewModel, state.holdEnabled) {
        { viewModel?.setHoldEnabled(!state.holdEnabled) }
    }
    val onHoldClick: () -> Unit = remember(viewModel, state.spectrumFrozen) {
        { viewModel?.setSpectrumFrozen(!state.spectrumFrozen) }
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

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 4.dp),
    ) {
        if (state.isRecording) {
            Box(
                modifier = Modifier
                    .padding(
                        start = if (compact) 1.dp else 2.dp,
                        end = if (compact) 1.dp else 2.dp,
                    )
                    .size(if (compact) 6.dp else 8.dp)
                    .background(AccentGreen, CircleShape),
            )
            Text(
                text = formatRecordingTimer(state.recordingElapsedSeconds),
                color = White,
                style = if (compact) {
                    MaterialTheme.typography.labelSmall
                } else {
                    MaterialTheme.typography.labelMedium
                },
                modifier = Modifier.padding(end = if (compact) 2.dp else 4.dp),
            )
        }
        if (mode != SpectrumViewMode.Map) {
            TopBarAction(
                text = peakLabel,
                color = if (state.holdEnabled) AccentGreen else Gray,
                onClick = onPeakClick,
                dotColor = if (state.holdEnabled) AccentGreen else DarkGray,
                horizontalPadding = actionPadding,
                dotGap = dotGap,
                textStyle = actionStyle,
            )
            TopBarAction(
                text = holdLabel,
                color = if (state.spectrumFrozen) AccentGreen else White,
                onClick = onHoldClick,
                dotColor = if (state.spectrumFrozen) AccentGreen else DarkGray,
                horizontalPadding = actionPadding,
                dotGap = dotGap,
                textStyle = actionStyle,
            )
            TopBarAction(
                text = resetLabel,
                color = White,
                onClick = onResetClick,
                horizontalPadding = actionPadding,
                textStyle = actionStyle,
            )
        }
        TopBarAction(
            text = recordLabel,
            color = recordColor,
            enabled = recordEnabled,
            onClick = onRecordClick,
            horizontalPadding = actionPadding,
            textStyle = actionStyle,
        )
    }
}

/**
 * Compact text action of the spectrum top bar with an optional status dot.
 */
@Composable
private fun TopBarAction(
    text: String,
    color: Color,
    onClick: () -> Unit,
    enabled: Boolean = true,
    dotColor: Color? = null,
    horizontalPadding: Dp = 6.dp,
    dotGap: Dp = 4.dp,
    textStyle: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.titleSmall,
) {
    Row(
        modifier = Modifier
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = horizontalPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = if (enabled) color else DarkGray,
            style = textStyle,
            maxLines = 1,
            softWrap = false,
        )
        if (dotColor != null) {
            Spacer(Modifier.width(dotGap))
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .background(dotColor, CircleShape),
            )
        }
    }
}

/**
 * Main peak values of the top bar: fixed-width slots for frequency + note,
 * level and Live/Silence status. Slot widths, row height and font sizes
 * follow the system font scale (capped by the available width) so larger
 * accessibility fonts do not overflow the slots, while the widths still
 * stay static regardless of the number of digits. All values are centered
 * vertically inside the row.
 */
@Composable
private fun SpectrumValuesBlock(
    state: SpectrumUiState,
    frozen: FrozenSpectrumSnapshot? = null,
    modifier: Modifier = Modifier,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
) {
    val fast = rememberSpectrumFastState()
    val hzUnit = stringResource(Res.string.unit_hz)
    val placeholder = stringResource(Res.string.spectrum_no_value)
    val durationMs = (fast.intervalSeconds * 1000f).roundToInt().coerceIn(16, 400)
    val animationSpec = remember(durationMs) {
        tween<Float>(durationMillis = durationMs, easing = LinearEasing)
    }
    val targetFrequency = frozen?.peakFrequencyHz
        ?: if (fast.hasFrame) fast.peakFrequencyHz else 0f
    val targetLevel = frozen?.peakLevelDb
        ?: if (fast.hasFrame) fast.peakLevelDb else SPECTRUM_FLOOR_DB
    val animatedFrequency by animateFloatAsState(
        targetValue = targetFrequency,
        animationSpec = animationSpec,
        label = "spectrum-peak-frequency",
    )
    val animatedLevel by animateFloatAsState(
        targetValue = targetLevel,
        animationSpec = animationSpec,
        label = "spectrum-peak-level",
    )
    val displayFrequency = frozen?.peakFrequencyHz ?: animatedFrequency
    val displayLevel = frozen?.peakLevelDb ?: animatedLevel
    val hasFrame = frozen != null || fast.hasFrame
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
    val live = if (frozen != null) {
        frozen.peakLevelDb >= SPECTRUM_SILENCE_THRESHOLD_DB
    } else {
        fast.status == SpectrumStatus.Live
    }
    val statusText = stringResource(
        if (live) Res.string.spectrum_status_live else Res.string.spectrum_status_silence,
    )
    val density = LocalDensity.current
    val fontScale = density.fontScale.coerceAtLeast(0.01f)
    val desiredScale = fontScale.coerceAtLeast(1f)
    val boxAlignment = when (horizontalAlignment) {
        Alignment.CenterHorizontally -> Alignment.TopCenter
        Alignment.End -> Alignment.TopEnd
        else -> Alignment.TopStart
    }

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = boxAlignment,
    ) {
        val baseSlotsWidth = ValueFrequencySlotWidth.value +
            ValueLevelSlotWidth.value +
            ValueStatusSlotWidth.value
        val baseGapsWidth = ValueSlotGap.value * 2f
        val availableWidth = maxWidth.value
        val maxScale = if (availableWidth.isFinite() && availableWidth > baseGapsWidth) {
            (availableWidth - baseGapsWidth) / baseSlotsWidth
        } else {
            desiredScale
        }
        val scale = desiredScale.coerceAtMost(maxScale).coerceAtLeast(0.1f)
        val spScale = scale / fontScale
        val frequencyTextWidth = ValueFrequencyTextWidth * scale
        val noteWidth = ValueNoteWidth * scale
        val frequencySlotWidth = ValueFrequencySlotWidth * scale
        val levelSlotWidth = ValueLevelSlotWidth * scale
        val statusSlotWidth = ValueStatusSlotWidth * scale
        val rowHeight = ValueRowHeight * scale

        Column(horizontalAlignment = horizontalAlignment) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(ValueSlotGap),
            ) {
                Row(
                    modifier = Modifier
                        .width(frequencySlotWidth)
                        .height(rowHeight),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = frequencyText,
                        color = if (hasFrame) White else Gray,
                        style = MaterialTheme.typography.displayMedium.copy(
                            fontSize = (18f * spScale).sp,
                            lineHeight = (20f * spScale).sp,
                        ),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.width(frequencyTextWidth),
                    )
                    Spacer(Modifier.width(4.dp * scale))
                    Text(
                        text = noteText,
                        color = Gray,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontSize = (11f * spScale).sp,
                            lineHeight = (13f * spScale).sp,
                        ),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.width(noteWidth),
                    )
                }
                Box(
                    modifier = Modifier
                        .width(levelSlotWidth)
                        .height(rowHeight),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = levelText,
                        color = if (hasFrame) White else Gray,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontSize = (12f * spScale).sp,
                            lineHeight = (14f * spScale).sp,
                        ),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Box(
                    modifier = Modifier
                        .width(statusSlotWidth)
                        .height(rowHeight),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = statusText,
                        color = if (live) AccentGreen else Gray,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontSize = (11f * spScale).sp,
                            lineHeight = (13f * spScale).sp,
                        ),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

/**
 * Builds the localized latency breakdown line shown above the frequency
 * visualization: total estimate plus FFT size, hop percentage and averaging
 * time constant.
 */
@Composable
private fun spectrumLatencyText(
    settings: SpectrumSettings,
    fast: SpectrumFastState,
): String {
    val fallback = remember(settings.fftSize, settings.overlap, settings.averaging) {
        LatencyBreakdown(
            sampleDelaySamples = 0,
            fftSamples = settings.fftSize.samples,
            hopSamples = settings.overlap.hopSamples(settings.fftSize),
            sampleRate = AudioFormatSpec.SAMPLE_RATE,
            averagingTauMs = settings.averaging.tauMs,
        )
    }
    val latency = fast.latency
    val latencyMs = latency?.latencyRoundedMs ?: fallback.latencyRoundedMs
    val fftSamples = latency?.fftSamples ?: settings.fftSize.samples
    val hopPercent = latency?.let {
        if (it.fftSamples > 0) {
            ((1f - it.hopSamples.toFloat() / it.fftSamples) * 100f)
                .roundToInt()
                .coerceIn(0, 100)
        } else {
            settings.overlap.percent
        }
    } ?: settings.overlap.percent
    val averagingTauMs = latency?.averagingTauMs ?: settings.averaging.tauMs
    val averagingText = if (averagingTauMs == 0) {
        stringResource(Res.string.spectrum_option_off)
    } else {
        stringResource(Res.string.spectrum_option_ms, averagingTauMs)
    }
    return stringResource(
        Res.string.spectrum_latency,
        latencyMs,
        fftSamples,
        hopPercent,
        averagingText,
    )
}

/**
 * Builds the localized cursor line for the visualization header, or `null`
 * when no cursor is active or its live readout is not available yet.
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
 * depending on the selected mode. The latency breakdown is overlaid at the
 * bottom right of the graph above the frequency tick labels, and the cursor
 * readout is overlaid at the top right of the visualization. The invisible
 * full-height floor slider belongs to the graph pane (in Both mode it is
 * only on the graph, never on the map). Portrait Both stacks the graph and
 * map with minimal inner gap.
 */
@Composable
private fun SpectrumVisualizationArea(
    state: SpectrumUiState,
    settings: SpectrumSettings,
    viewModel: SpectrumViewModel?,
    frozenSpectrum: FrozenSpectrumSnapshot?,
    onFrozenSpectrumChange: (FrozenSpectrumSnapshot?) -> Unit,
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
    val currentOnFrozenSpectrumChange by rememberUpdatedState(onFrozenSpectrumChange)
    val textMeasurer = rememberTextMeasurer()
    val onGraphTap: (Float) -> Unit = remember(viewModel) {
        { frequency -> viewModel?.onSpectrumTap(frequency) }
    }
    val onGraphDrag: (Float) -> Unit = remember(viewModel) {
        { frequency -> viewModel?.onSpectrumDrag(frequency) }
    }
    val onMapTap: (Float, Double) -> Unit = remember(viewModel) {
        { frequency, time -> viewModel?.onMapTap(frequency, time) }
    }
    val onMapDrag: (Float, Double?) -> Unit = remember(viewModel) {
        { frequency, time -> viewModel?.onMapDrag(frequency, time) }
    }
    val onFloorChange: (Float) -> Unit = remember(viewModel) {
        { floor -> viewModel?.setFloorDb(floor) }
    }
    val hzUnit = stringResource(Res.string.unit_hz)
    val latencyText = spectrumLatencyText(settings, fast)
    val cursorLine = spectrumCursorLine(state, settings, fast, hzUnit)

    LaunchedEffect(fast.frameIndex) {
        if (fast.hasFrame) {
            holder.onNewFrame(fast)
        } else {
            holder.clear()
        }
        renderVersion.value += 1
    }

    LaunchedEffect(state.spectrumFrozen, fast.frameIndex) {
        if (!state.spectrumFrozen) {
            currentOnFrozenSpectrumChange(null)
        } else if (frozenSpectrum == null && holder.hasFrame()) {
            val current = holder.currentLevels()
            val previous = holder.previousLevels()
            val alpha = holder.interpolationAlpha()
            val levels = if (current.isEmpty()) {
                FloatArray(0)
            } else if (previous != null && previous.size == current.size) {
                FloatArray(current.size) { index ->
                    val a = previous[index].let { if (it.isFinite()) it else SPECTRUM_FLOOR_DB }
                    val b = current[index].let { if (it.isFinite()) it else SPECTRUM_FLOOR_DB }
                    a + (b - a) * alpha
                }
            } else {
                current.copyOf()
            }
            currentOnFrozenSpectrumChange(
                FrozenSpectrumSnapshot(
                    levelsDb = levels,
                    peakFrequencyHz = holder.displayPeakFrequency(alpha),
                    peakLevelDb = holder.displayPeakLevel(alpha),
                    peakHold = holder.peakHoldSnapshot(),
                    holdElapsedSeconds = holder.holdElapsedSeconds(),
                ),
            )
        }
    }

    LaunchedEffect(fast.frameIndex, state.isCapturing, state.holdEnabled, state.spectrumFrozen) {
        if (preview) return@LaunchedEffect
        while (true) {
            val active = state.isCapturing ||
                holder.isTransitionActive() ||
                (!state.spectrumFrozen && holder.isHoldAnimationActive())
            if (!active) break
            withFrameNanos { tick.value = it }
        }
    }

    Box(modifier = modifier.background(Black)) {
        when (settings.viewMode) {
            SpectrumViewMode.Spectrum -> {
                SpectrumGraphPane(
                    state = state,
                    settings = settings,
                    holder = holder,
                    tick = tick,
                    renderVersion = renderVersion,
                    textMeasurer = textMeasurer,
                    onTapFrequency = onGraphTap,
                    onDragFrequency = onGraphDrag,
                    onFloorChange = onFloorChange,
                    withFloorSlider = true,
                    latencyText = latencyText,
                    frozen = frozenSpectrum,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            SpectrumViewMode.Map -> {
                SpectrumMapPane(
                    state = state,
                    settings = settings,
                    map = fast.map,
                    holder = holder,
                    tick = tick,
                    renderVersion = renderVersion,
                    textMeasurer = textMeasurer,
                    onTapMap = onMapTap,
                    onDragMap = onMapDrag,
                    onFloorChange = onFloorChange,
                    withFloorSlider = true,
                    latencyText = latencyText,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            SpectrumViewMode.Both -> {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val landscape = maxWidth >= maxHeight
                    if (landscape) {
                        Row(modifier = Modifier.fillMaxSize()) {
                            SpectrumGraphPane(
                                state = state,
                                settings = settings,
                                holder = holder,
                                tick = tick,
                                renderVersion = renderVersion,
                                textMeasurer = textMeasurer,
                                onTapFrequency = onGraphTap,
                                onDragFrequency = onGraphDrag,
                                onFloorChange = onFloorChange,
                                withFloorSlider = true,
                                latencyText = latencyText,
                                frozen = frozenSpectrum,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            )
                            SpectrumMapPane(
                                state = state,
                                settings = settings,
                                map = fast.map,
                                holder = holder,
                                tick = tick,
                                renderVersion = renderVersion,
                                textMeasurer = textMeasurer,
                                onTapMap = onMapTap,
                                onDragMap = onMapDrag,
                                onFloorChange = onFloorChange,
                                withFloorSlider = false,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            )
                        }
                    } else {
                        Column(modifier = Modifier.fillMaxSize()) {
                            SpectrumGraphPane(
                                state = state,
                                settings = settings,
                                holder = holder,
                                tick = tick,
                                renderVersion = renderVersion,
                                textMeasurer = textMeasurer,
                                onTapFrequency = onGraphTap,
                                onDragFrequency = onGraphDrag,
                                onFloorChange = onFloorChange,
                                withFloorSlider = true,
                                latencyText = latencyText,
                                frozen = frozenSpectrum,
                                bottomInset = 2.dp,
                                showFrequencyLabels = false,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                            )
                            SpectrumMapPane(
                                state = state,
                                settings = settings,
                                map = fast.map,
                                holder = holder,
                                tick = tick,
                                renderVersion = renderVersion,
                                textMeasurer = textMeasurer,
                                onTapMap = onMapTap,
                                onDragMap = onMapDrag,
                                onFloorChange = onFloorChange,
                                withFloorSlider = false,
                                topInset = 2.dp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                            )
                        }
                    }
                }
            }
        }

        if (cursorLine != null) {
            Text(
                text = cursorLine,
                color = Gray,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 16.dp, end = 16.dp),
            )
        }
    }
}

/**
 * Graph pane with its own invisible full-height floor slider, the latency
 * label overlaid at the bottom right above the frequency tick labels and an
 * optional frozen spectrum snapshot shown instead of live frames.
 */
@Composable
private fun SpectrumGraphPane(
    state: SpectrumUiState,
    settings: SpectrumSettings,
    holder: SpectrumAnimationHolder,
    tick: State<Long>,
    renderVersion: State<Int>,
    textMeasurer: TextMeasurer,
    onTapFrequency: (Float) -> Unit,
    onDragFrequency: (Float) -> Unit,
    onFloorChange: (Float) -> Unit,
    withFloorSlider: Boolean,
    latencyText: String? = null,
    frozen: FrozenSpectrumSnapshot? = null,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 22.dp,
    showFrequencyLabels: Boolean = true,
) {
    Box(modifier = modifier) {
        SpectrumGraphView(
            settings = settings,
            ui = state,
            holder = holder,
            tick = tick,
            renderVersion = renderVersion,
            textMeasurer = textMeasurer,
            onTapFrequency = onTapFrequency,
            onDragFrequency = onDragFrequency,
            frozen = frozen,
            modifier = Modifier.fillMaxSize(),
            bottomInset = bottomInset,
            showFrequencyLabels = showFrequencyLabels,
        )
        if (withFloorSlider) {
            SpectrumFloorSlider(
                floorDb = settings.floorDb,
                onFloorChange = onFloorChange,
                enabled = !state.isRecording,
                modifier = Modifier.align(Alignment.CenterStart),
            )
        }
        if (latencyText != null) {
            Text(
                text = latencyText,
                color = Gray,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 9.sp,
                    lineHeight = 11.sp,
                ),
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp)
                    .padding(bottom = bottomInset + 2.dp),
            )
        }
    }
}

/**
 * Waterfall map pane with an optional invisible full-height floor slider.
 */
@Composable
private fun SpectrumMapPane(
    state: SpectrumUiState,
    settings: SpectrumSettings,
    map: SpectrumMapState,
    holder: SpectrumAnimationHolder,
    tick: State<Long>,
    renderVersion: State<Int>,
    textMeasurer: TextMeasurer,
    onTapMap: (Float, Double) -> Unit,
    onDragMap: (Float, Double?) -> Unit,
    onFloorChange: (Float) -> Unit,
    withFloorSlider: Boolean,
    latencyText: String? = null,
    modifier: Modifier = Modifier,
    topInset: Dp = 12.dp,
) {
    Box(modifier = modifier) {
        SpectrumMapView(
            settings = settings,
            ui = state,
            map = map,
            holder = holder,
            tick = tick,
            renderVersion = renderVersion,
            textMeasurer = textMeasurer,
            onTapMap = onTapMap,
            onDragMap = onDragMap,
            modifier = Modifier.fillMaxSize(),
            topInset = topInset,
        )
        if (withFloorSlider) {
            SpectrumFloorSlider(
                floorDb = settings.floorDb,
                onFloorChange = onFloorChange,
                enabled = !state.isRecording,
                modifier = Modifier.align(Alignment.CenterStart),
            )
        }
        if (latencyText != null) {
            Text(
                text = latencyText,
                color = Gray,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 9.sp,
                    lineHeight = 11.sp,
                ),
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp)
                    .padding(bottom = 24.dp),
            )
        }
    }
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
