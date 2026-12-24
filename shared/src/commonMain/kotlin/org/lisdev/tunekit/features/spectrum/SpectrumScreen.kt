package org.lisdev.tunekit.features.spectrum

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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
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
import org.lisdev.tunekit.ui.components.UnderlinedTabIndicatorWidth
import org.lisdev.tunekit.ui.notes.rememberNoteLabeler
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
internal fun rememberSpectrumFastStateState(): State<SpectrumFastState> {
    if (LocalInspectionMode.current) {
        return remember { mutableStateOf(PreviewSpectrumFastState) }
    }
    val viewModel: SpectrumViewModel = viewModel()
    return viewModel.fastState.collectAsState()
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
    val fastState = rememberSpectrumFastStateState()
    var permissionDialogDismissed by rememberSaveable { mutableStateOf(false) }
    val frozenSpectrum = state.frozenSpectrum
    val permissionStatus = state.microphonePermission

    LaunchedEffect(permissionStatus) {
        permissionDialogDismissed = false
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        // Use the single-row landscape top bar as soon as the available
        // content width can fit it. The threshold accounts for display
        // cutout and navigation-bar insets, which easily eat 80-100 dp from
        // the physical landscape width (e.g. 780 dp -> ~698 dp usable).
        val landscape = maxWidth >= maxHeight && maxWidth >= LANDSCAPE_TOP_BAR_MIN_WIDTH
        val topBarAvailableWidth = maxWidth
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer(),
            ) {
                SpectrumTopBar(
                    state = state,
                    settings = settings,
                    viewModel = viewModel,
                    landscape = landscape,
                    fastState = fastState,
                    frozen = frozenSpectrum,
                    availableWidth = topBarAvailableWidth,
                )
            }
            SpectrumVisualizationArea(
                state = state,
                settings = settings,
                viewModel = viewModel,
                fastState = fastState,
                frozenSpectrum = frozenSpectrum,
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

/** Minimum available width for the single-row landscape top bar. */
private val LANDSCAPE_TOP_BAR_MIN_WIDTH = 640.dp

/** Font size of the top bar mode tabs and action buttons (titleSmall + 1sp). */
private val TopBarButtonFontSize = 15.sp

/** Horizontal padding of the top bar content on each side. */
private val TopBarHorizontalPadding = 2.dp

/** Horizontal padding inside each mode tab on each side. */
private val TopBarTabHorizontalPadding = 2.dp

/** Spacing between adjacent items of the top bar controls row. */
private val TopBarButtonSpacing = 2.dp

/** Horizontal padding of a top-bar action button in portrait (compact) and landscape. */
private val TopBarActionPaddingCompact = 1.dp
private val TopBarActionPaddingRegular = 2.dp

/** Gap before the optional status dot of a top-bar action button. */
private val TopBarActionDotGapCompact = 2.dp
private val TopBarActionDotGapRegular = 4.dp

/** Size of the optional status dot of a top-bar action button. */
private val TopBarActionStatusDotSize = 5.dp

/** Padding around the recording dot. */
private val RecordingDotPaddingCompact = 1.dp
private val RecordingDotPaddingRegular = 2.dp

/** Size of the recording dot in portrait (compact) and landscape. */
private val RecordingDotSizeCompact = 5.dp
private val RecordingDotSizeRegular = 8.dp

/** End padding after the recording timer text. */
private val RecordingTimerEndPaddingCompact = 2.dp
private val RecordingTimerEndPaddingRegular = 4.dp

/** Horizontal padding of a top-bar action button for the given layout density. */
private fun topBarActionPadding(compact: Boolean): Dp =
    if (compact) TopBarActionPaddingCompact else TopBarActionPaddingRegular

/** Gap before an action status dot for the given layout density. */
private fun topBarActionDotGap(compact: Boolean): Dp =
    if (compact) TopBarActionDotGapCompact else TopBarActionDotGapRegular

/** Padding around the recording dot for the given layout density. */
private fun recordingDotPadding(compact: Boolean): Dp =
    if (compact) RecordingDotPaddingCompact else RecordingDotPaddingRegular

/** Size of the recording dot for the given layout density. */
private fun recordingDotSize(compact: Boolean): Dp =
    if (compact) RecordingDotSizeCompact else RecordingDotSizeRegular

/** End padding after the recording timer text for the given layout density. */
private fun recordingTimerEndPadding(compact: Boolean): Dp =
    if (compact) RecordingTimerEndPaddingCompact else RecordingTimerEndPaddingRegular

/** Width of the fixed-width main frequency text (displayMedium, `20000.0 Hz`). */
private val ValueFrequencyTextWidth = 198.dp

/** Width of the fixed-width nearest note label (titleSmall, `C#10`). */
private val ValueNoteWidth = 35.dp

/** Width of the frequency slot including the nearest note. */
private val ValueFrequencySlotWidth = 237.dp

/** Width of the fixed-width peak level slot (titleSmall, `−120.0 dBFS`). */
private val ValueLevelSlotWidth = 95.dp

/** Gap between the frequency text and the nearest note label. */
private val FrequencyNoteGap = 4.dp

/** Gap between the frequency slot and the level slot. */
private val ValueSlotGap = 6.dp

/** Display ticker period of the visualization (about 60 fps). */
private const val DISPLAY_TICK_MS = 16L

/** Refresh period of the live peak values readout, milliseconds. */
private const val VALUE_REFRESH_MS = 66L

/** Refresh period of the latency breakdown label, milliseconds. */
private const val LATENCY_REFRESH_MS = 250L

/**
 * Adaptive top bar of the spectrum screen.
 *
 * Landscape uses one row: mode tabs on the left, the peak values in the
 * center and the controls on the right. Portrait uses two compact rows:
 * mode tabs and all controls together on one line, then the peak values. In
 * map-only mode Peak, Hold and Reset are hidden. The recording indicator is
 * shown to the left of the action buttons; when it does not fit the main
 * row, it moves to a second level of the bar so the buttons (especially
 * Stop) are not squeezed or shifted.
 */
@Composable
private fun SpectrumTopBar(
    state: SpectrumUiState,
    settings: SpectrumSettings,
    viewModel: SpectrumViewModel?,
    landscape: Boolean,
    fastState: State<SpectrumFastState>,
    frozen: FrozenSpectrumSnapshot?,
    availableWidth: Dp,
) {
    val recordingIndicatorInline = recordingIndicatorFitsMainRow(
        state = state,
        settings = settings,
        landscape = landscape,
        availableWidth = availableWidth,
    )
    val recordingIndicatorOnSecondLevel = state.isRecording && !recordingIndicatorInline
    if (landscape) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = TopBarHorizontalPadding),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SpectrumModeTabs(settings = settings, viewModel = viewModel)
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    SpectrumValuesBlock(
                        state = state,
                        fastState = fastState,
                        frozen = frozen,
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    )
                }
                SpectrumControls(
                    state = state,
                    settings = settings,
                    viewModel = viewModel,
                    showRecordingIndicator = recordingIndicatorInline,
                )
            }
            if (recordingIndicatorOnSecondLevel) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RecordingIndicator(
                        elapsedSeconds = state.recordingElapsedSeconds,
                        compact = false,
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                }
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = TopBarHorizontalPadding),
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
                    showRecordingIndicator = recordingIndicatorInline,
                )
            }
            if (recordingIndicatorOnSecondLevel) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RecordingIndicator(
                        elapsedSeconds = state.recordingElapsedSeconds,
                        compact = true,
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                }
            }
            SpectrumValuesBlock(
                state = state,
                fastState = fastState,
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
 * Top bar row widths computed from measured text widths, all in dp.
 *
 * @property tabs Total width of the mode tabs.
 * @property controls Total width of the recording indicator and action buttons.
 * @property required Total width of the main row ([tabs] + [controls] plus
 * the values block in landscape).
 */
internal data class SpectrumTopBarWidths(
    val tabs: Float,
    val controls: Float,
    val required: Float,
)

/**
 * Computes the spectrum top bar row widths from the measured label widths
 * using the same layout dimensions as the composables. [valuesWidth] is
 * included in [SpectrumTopBarWidths.required] only in landscape, where the
 * values block shares the main row with the tabs and controls.
 *
 * @param tabTextWidths Measured text widths of the mode tabs.
 * @param actionTextWidths Measured text widths of the visible action buttons.
 * @param actionHasDot Whether each action button has a status dot.
 * @param timerTextWidth Measured text width of the recording timer.
 * @param compact Whether the compact portrait dimensions are used.
 * @param landscape Whether the landscape main row includes the values block.
 * @param valuesWidth Width required by the values block at its desired scale.
 */
internal fun spectrumTopBarWidths(
    tabTextWidths: List<Float>,
    actionTextWidths: List<Float>,
    actionHasDot: List<Boolean>,
    timerTextWidth: Float,
    compact: Boolean,
    landscape: Boolean,
    valuesWidth: Float,
): SpectrumTopBarWidths {
    val tabPadding = TopBarTabHorizontalPadding.value * 2f
    val tabs = tabTextWidths.sumOf { textWidth ->
        (maxOf(textWidth, UnderlinedTabIndicatorWidth.value) + tabPadding).toDouble()
    }.toFloat()
    val actionPadding = topBarActionPadding(compact).value
    val dotGap = topBarActionDotGap(compact).value
    val spacing = TopBarButtonSpacing.value
    val actions = actionTextWidths.mapIndexed { index, textWidth ->
        textWidth +
            actionPadding * 2f +
            if (actionHasDot.getOrElse(index) { false }) {
                dotGap + TopBarActionStatusDotSize.value
            } else {
                0f
            }
    }.sum() + spacing * (actionTextWidths.size - 1).coerceAtLeast(0)
    val indicator = recordingDotPadding(compact).value * 2f +
        recordingDotSize(compact).value +
        spacing +
        timerTextWidth +
        recordingTimerEndPadding(compact).value
    val controls = indicator +
        if (actionTextWidths.isNotEmpty()) spacing + actions else 0f
    val required = tabs + controls + if (landscape) valuesWidth else 0f
    return SpectrumTopBarWidths(tabs = tabs, controls = controls, required = required)
}

/**
 * Measures the real widths of the top bar contents with [rememberTextMeasurer]
 * and reports whether the recording indicator fits on the main row together
 * with the mode tabs, the action buttons and (in landscape) the peak values
 * at their desired size. Returns `true` when not recording.
 */
@Composable
private fun recordingIndicatorFitsMainRow(
    state: SpectrumUiState,
    settings: SpectrumSettings,
    landscape: Boolean,
    availableWidth: Dp,
): Boolean {
    if (!state.isRecording) return true
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val buttonStyle = MaterialTheme.typography.titleSmall.copy(fontSize = TopBarButtonFontSize)
    val timerStyle = MaterialTheme.typography.labelMedium
    val spectrumLabel = stringResource(Res.string.spectrum_mode_spectrum)
    val mapLabel = stringResource(Res.string.spectrum_mode_map)
    val bothLabel = stringResource(Res.string.spectrum_mode_both)
    val peakLabel = stringResource(Res.string.spectrum_peak)
    val holdLabel = stringResource(Res.string.spectrum_hold)
    val resetLabel = stringResource(Res.string.spectrum_reset)
    val recordLabel = stringResource(
        if (state.isRecording) Res.string.spectrum_stop else Res.string.spectrum_record,
    )
    val timerText = formatRecordingTimer(state.recordingElapsedSeconds)
    val compact = !landscape

    fun textWidthDp(text: String, style: TextStyle): Float = with(density) {
        textMeasurer.measure(
            text = text,
            style = style,
            maxLines = 1,
            softWrap = false,
        ).size.width.toDp().value
    }

    val actionLabels = buildList {
        if (settings.viewMode != SpectrumViewMode.Map) {
            add(peakLabel)
            add(holdLabel)
            add(resetLabel)
        }
        add(recordLabel)
    }
    val actionDots = buildList {
        if (settings.viewMode != SpectrumViewMode.Map) {
            add(true)
            add(true)
            add(false)
        }
        add(false)
    }
    val desiredScale = density.fontScale.coerceAtLeast(1f)
    val valuesWidth = (
        ValueFrequencySlotWidth.value +
            ValueSlotGap.value +
            ValueLevelSlotWidth.value
        ) * desiredScale
    val widths = spectrumTopBarWidths(
        tabTextWidths = listOf(spectrumLabel, mapLabel, bothLabel).map {
            textWidthDp(it, buttonStyle)
        },
        actionTextWidths = actionLabels.map { textWidthDp(it, buttonStyle) },
        actionHasDot = actionDots,
        timerTextWidth = textWidthDp(timerText, timerStyle),
        compact = compact,
        landscape = landscape,
        valuesWidth = valuesWidth,
    )
    val contentWidth = (availableWidth - TopBarHorizontalPadding * 2).value
    return widths.required <= contentWidth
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
    val horizontalPadding = TopBarTabHorizontalPadding
    val labelStyle = MaterialTheme.typography.titleSmall.copy(fontSize = TopBarButtonFontSize)
    // The underline sits 6 dp below the label (4 dp gap + 2 dp line); a
    // 9/3 dp vertical split keeps the label itself centered in the tab and
    // aligned with the text-only top-bar actions.
    val tabPadding = PaddingValues(start = horizontalPadding, top = 9.dp, end = horizontalPadding, bottom = 3.dp)
    val onModeSelected: (SpectrumViewMode) -> Unit = remember(viewModel) {
        { selected -> viewModel?.setViewMode(selected) }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        UnderlinedTab(
            label = spectrumLabel,
            selected = mode == SpectrumViewMode.Spectrum,
            onClick = { onModeSelected(SpectrumViewMode.Spectrum) },
            contentPadding = tabPadding,
            labelStyle = labelStyle,
        )
        UnderlinedTab(
            label = mapLabel,
            selected = mode == SpectrumViewMode.Map,
            onClick = { onModeSelected(SpectrumViewMode.Map) },
            contentPadding = tabPadding,
            labelStyle = labelStyle,
        )
        UnderlinedTab(
            label = bothLabel,
            selected = mode == SpectrumViewMode.Both,
            onClick = { onModeSelected(SpectrumViewMode.Both) },
            contentPadding = tabPadding,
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
    showRecordingIndicator: Boolean = true,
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
    val actionPadding = topBarActionPadding(compact)
    val dotGap = topBarActionDotGap(compact)
    val actionStyle = MaterialTheme.typography.titleSmall.copy(fontSize = TopBarButtonFontSize)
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
        horizontalArrangement = Arrangement.spacedBy(TopBarButtonSpacing),
    ) {
        if (state.isRecording && showRecordingIndicator) {
            RecordingIndicator(
                elapsedSeconds = state.recordingElapsedSeconds,
                compact = compact,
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
 * Recording indicator of the spectrum top bar: a green dot followed by the
 * `MM:SS` recording timer. Shown inline to the left of the action buttons, or
 * on the second level of the top bar when the main row has not enough space.
 */
@Composable
private fun RecordingIndicator(
    elapsedSeconds: Int,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TopBarButtonSpacing),
    ) {
        Box(
            modifier = Modifier
                .padding(horizontal = recordingDotPadding(compact))
                .size(recordingDotSize(compact))
                .background(AccentGreen, CircleShape),
        )
        Text(
            text = formatRecordingTimer(elapsedSeconds),
            color = White,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(end = recordingTimerEndPadding(compact)),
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
    textStyle: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.titleSmall.copy(
        fontSize = TopBarButtonFontSize,
    ),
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
                    .size(TopBarActionStatusDotSize)
                    .background(dotColor, CircleShape),
            )
        }
    }
}

/**
 * Main peak values of the top bar: the large frequency (`displayMedium`,
 * 32sp) with the nearest note and the level (`titleSmall`, 14sp, matching
 * the tuner secondary labels), all on one row. Slots have fixed widths sized
 * for the longest values, so the readout never shifts while digits change;
 * slots and fonts follow the system font scale and shrink together only when
 * the available width cannot fit them.
 */
@Composable
private fun SpectrumValuesBlock(
    state: SpectrumUiState,
    fastState: State<SpectrumFastState>,
    frozen: FrozenSpectrumSnapshot? = null,
    modifier: Modifier = Modifier,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
) {
    if (frozen != null) {
        SpectrumValuesContent(
            state = state,
            hasFrame = true,
            displayFrequency = frozen.peakFrequencyHz,
            displayLevel = frozen.peakLevelDb,
            modifier = modifier,
            horizontalAlignment = horizontalAlignment,
        )
    } else {
        val fast = rememberSampledFastState(fastState, VALUE_REFRESH_MS)
        SpectrumValuesContent(
            state = state,
            hasFrame = fast.hasFrame,
            displayFrequency = fast.peakFrequencyHz,
            displayLevel = fast.peakLevelDb,
            modifier = modifier,
            horizontalAlignment = horizontalAlignment,
        )
    }
}

/**
 * Samples the live fast state at a bounded cadence without subscribing the
 * whole readout to every analysis frame.
 */
@Composable
private fun rememberSampledFastState(
    fastState: State<SpectrumFastState>,
    intervalMs: Long,
): SpectrumFastState {
    val sampled by produceState(
        initialValue = SpectrumFastState(),
        key1 = fastState,
        key2 = intervalMs,
    ) {
        while (true) {
            value = fastState.value
            delay(intervalMs)
        }
    }
    return sampled
}

@Composable
private fun SpectrumValuesContent(
    state: SpectrumUiState,
    hasFrame: Boolean,
    displayFrequency: Float,
    displayLevel: Float,
    modifier: Modifier = Modifier,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
) {
    val hzUnit = stringResource(Res.string.unit_hz)
    val placeholder = stringResource(Res.string.spectrum_no_value)
    val noteLabels = rememberNoteLabeler()
    val frequencyText = if (hasFrame) {
        formatFrequencyHz(displayFrequency) + " " + hzUnit
    } else {
        placeholder
    }
    val noteText = if (hasFrame) {
        formatNoteLabel(
            frequencyHz = displayFrequency,
            a4ReferenceHz = state.a4ReferenceHz,
            naming = noteLabels.naming,
            languageTag = noteLabels.languageTag,
        ) ?: placeholder
    } else {
        placeholder
    }
    val levelText = if (hasFrame) {
        stringResource(Res.string.spectrum_dbfs_value, formatDbfs(displayLevel))
    } else {
        placeholder
    }
    val density = LocalDensity.current
    val fontScale = density.fontScale.coerceAtLeast(0.01f)
    val desiredScale = fontScale.coerceAtLeast(1f)
    val boxAlignment = when (horizontalAlignment) {
        Alignment.CenterHorizontally -> Alignment.TopCenter
        Alignment.End -> Alignment.TopEnd
        else -> Alignment.TopStart
    }
    val frequencyStyle = MaterialTheme.typography.displayMedium
    val secondaryStyle = MaterialTheme.typography.titleSmall

    var availableWidthPx by remember { mutableIntStateOf(0) }
    Box(
        modifier = modifier.onSizeChanged { availableWidthPx = it.width },
        contentAlignment = boxAlignment,
    ) {
        val baseRowWidth = ValueFrequencySlotWidth.value +
            ValueSlotGap.value +
            ValueLevelSlotWidth.value
        val availableWidth = if (availableWidthPx > 0) {
            with(density) { availableWidthPx.toDp().value }
        } else {
            Float.POSITIVE_INFINITY
        }
        val maxScale = if (availableWidth.isFinite() && availableWidth > 0f) {
            availableWidth / baseRowWidth
        } else {
            desiredScale
        }
        val scale = desiredScale.coerceAtMost(maxScale).coerceAtLeast(0.1f)
        val spScale = scale / fontScale
        val frequencyFontSize = (frequencyStyle.fontSize.value * spScale).sp
        val secondaryFontSize = (secondaryStyle.fontSize.value * spScale).sp
        val frequencyTextWidth = ValueFrequencyTextWidth * scale
        val noteWidth = ValueNoteWidth * scale
        val frequencySlotWidth = ValueFrequencySlotWidth * scale
        val levelSlotWidth = ValueLevelSlotWidth * scale

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ValueSlotGap * scale),
        ) {
            Row(
                modifier = Modifier.width(frequencySlotWidth),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = frequencyText,
                    color = if (hasFrame) White else Gray,
                    style = frequencyStyle.copy(fontSize = frequencyFontSize),
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.width(frequencyTextWidth),
                )
                Spacer(Modifier.width(FrequencyNoteGap * scale))
                Text(
                    text = noteText,
                    color = Gray,
                    style = secondaryStyle.copy(fontSize = secondaryFontSize),
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.width(noteWidth),
                )
            }
            Box(
                modifier = Modifier.width(levelSlotWidth),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = levelText,
                    color = if (hasFrame) White else Gray,
                    style = secondaryStyle.copy(fontSize = secondaryFontSize),
                    maxLines = 1,
                    softWrap = false,
                )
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
        "$hopPercent%",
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
 * readout is overlaid at the top right of the graph pane (or the map pane in
 * map-only mode), so in Both mode it always stays over the graph. The
 * invisible full-height floor slider belongs to the graph pane (in Both mode
 * it is only on the graph, never on the map). Portrait Both stacks the graph
 * and map with minimal inner gap.
 */
@Composable
private fun SpectrumVisualizationArea(
    state: SpectrumUiState,
    settings: SpectrumSettings,
    viewModel: SpectrumViewModel?,
    fastState: State<SpectrumFastState>,
    frozenSpectrum: FrozenSpectrumSnapshot?,
    modifier: Modifier = Modifier,
) {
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
    val onHistoryChange: (Int) -> Unit = remember(viewModel) {
        { seconds -> viewModel?.setMapHistorySeconds(seconds) }
    }
    LaunchedEffect(holder) {
        snapshotFlow { fastState.value }.collect { fast ->
            if (fast.hasFrame) {
                holder.onNewFrame(fast)
            } else {
                holder.clear()
            }
        }
    }

    LaunchedEffect(
        state.isCapturing,
        state.holdEnabled,
        state.spectrumFrozen,
        settings.viewMode,
    ) {
        if (preview) return@LaunchedEffect
        val mapVisible = settings.viewMode != SpectrumViewMode.Spectrum
        while (true) {
            val active = if (state.spectrumFrozen) {
                state.isCapturing && mapVisible
            } else {
                state.isCapturing ||
                    holder.isTransitionActive() ||
                    holder.isHoldAnimationActive()
            }
            if (!active) break
            delay(DISPLAY_TICK_MS)
            tick.value += 1L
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
                    fastState = fastState,
                    frozen = frozenSpectrum,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            SpectrumViewMode.Map -> {
                SpectrumMapPane(
                    state = state,
                    settings = settings,
                    fastState = fastState,
                    holder = holder,
                    tick = tick,
                    renderVersion = renderVersion,
                    textMeasurer = textMeasurer,
                    onTapMap = onMapTap,
                    onDragMap = onMapDrag,
                    onHistoryChange = onHistoryChange,
                    latency = true,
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
                                fastState = fastState,
                                frozen = frozenSpectrum,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            )
                            SpectrumMapPane(
                                state = state,
                                settings = settings,
                                fastState = fastState,
                                holder = holder,
                                tick = tick,
                                renderVersion = renderVersion,
                                textMeasurer = textMeasurer,
                                onTapMap = onMapTap,
                                onDragMap = onMapDrag,
                                onHistoryChange = onHistoryChange,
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
                                fastState = fastState,
                                frozen = frozenSpectrum,
                                bottomInset = 14.dp,
                                showFrequencyLabels = false,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                            )
                            SpectrumMapPane(
                                state = state,
                                settings = settings,
                                fastState = fastState,
                                holder = holder,
                                tick = tick,
                                renderVersion = renderVersion,
                                textMeasurer = textMeasurer,
                                onTapMap = onMapTap,
                                onDragMap = onMapDrag,
                                onHistoryChange = onHistoryChange,
                                topInset = 14.dp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Cursor readout composable that reads the fast state in its own narrow
 * recomposition scope, so live frames do not recompose the visualization.
 */
@Composable
private fun SpectrumCursorOverlay(
    state: SpectrumUiState,
    settings: SpectrumSettings,
    fastState: State<SpectrumFastState>,
    modifier: Modifier = Modifier,
) {
    if (state.cursor == null) return
    val fast = fastState.value
    val hzUnit = stringResource(Res.string.unit_hz)
    val cursorLine = spectrumCursorLine(state, settings, fast, hzUnit) ?: return
    Text(
        text = cursorLine,
        color = Gray,
        style = MaterialTheme.typography.bodySmall,
        maxLines = 1,
        softWrap = false,
        modifier = modifier,
    )
}

/**
 * Latency breakdown label that reads the fast state in its own narrow
 * recomposition scope.
 */
@Composable
private fun SpectrumLatencyLabel(
    settings: SpectrumSettings,
    fastState: State<SpectrumFastState>,
    modifier: Modifier = Modifier,
) {
    val fast = rememberSampledFastState(fastState, LATENCY_REFRESH_MS)
    Text(
        text = spectrumLatencyText(settings, fast),
        color = Gray,
        style = MaterialTheme.typography.labelSmall,
        maxLines = 1,
        softWrap = false,
        modifier = modifier,
    )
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
    fastState: State<SpectrumFastState>,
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
        SpectrumLatencyLabel(
            settings = settings,
            fastState = fastState,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp)
                .padding(bottom = bottomInset + 2.dp)
                .graphicsLayer(),
        )
        if (settings.viewMode != SpectrumViewMode.Map) {
            SpectrumCursorOverlay(
                state = state,
                settings = settings,
                fastState = fastState,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 16.dp, end = 16.dp)
                    .graphicsLayer(),
            )
        }
    }
}

/**
 * Waterfall map pane with the invisible full-height map-history slider on
 * its left edge (replaces the floor slider in map-only mode).
 */
@Composable
private fun SpectrumMapPane(
    state: SpectrumUiState,
    settings: SpectrumSettings,
    fastState: State<SpectrumFastState>,
    holder: SpectrumAnimationHolder,
    tick: State<Long>,
    renderVersion: State<Int>,
    textMeasurer: TextMeasurer,
    onTapMap: (Float, Double) -> Unit,
    onDragMap: (Float, Double?) -> Unit,
    onHistoryChange: (Int) -> Unit,
    latency: Boolean = false,
    modifier: Modifier = Modifier,
    topInset: Dp = 12.dp,
) {
    Box(modifier = modifier) {
        SpectrumMapView(
            settings = settings,
            ui = state,
            fastState = fastState,
            holder = holder,
            tick = tick,
            renderVersion = renderVersion,
            textMeasurer = textMeasurer,
            onTapMap = onTapMap,
            onDragMap = onDragMap,
            modifier = Modifier.fillMaxSize(),
            topInset = topInset,
        )
        SpectrumHistorySlider(
            mapHistorySeconds = settings.mapHistorySeconds,
            onHistoryChange = onHistoryChange,
            enabled = !state.isRecording,
            modifier = Modifier.align(Alignment.CenterStart),
        )
        if (latency) {
            SpectrumLatencyLabel(
                settings = settings,
                fastState = fastState,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp)
                    .padding(bottom = 24.dp)
                    .graphicsLayer(),
            )
        }
        if (settings.viewMode == SpectrumViewMode.Map) {
            SpectrumCursorOverlay(
                state = state,
                settings = settings,
                fastState = fastState,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 16.dp, end = 16.dp)
                    .graphicsLayer(),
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
