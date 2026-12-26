package org.lisdev.tunekit.features.noisemeter

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import org.jetbrains.compose.resources.stringResource
import org.lisdev.tunekit.core.audio.MicrophonePermissionBridge
import org.lisdev.tunekit.core.audio.MicrophonePermissionStatus
import org.lisdev.tunekit.core.settings.NoiseMeterSettings
import org.lisdev.tunekit.ui.components.MicrophonePermissionDialog
import org.lisdev.tunekit.ui.components.ScreenActivityEffect
import org.lisdev.tunekit.ui.components.TuneKitButton
import org.lisdev.tunekit.ui.components.UnderlinedTab
import org.lisdev.tunekit.ui.theme.Black
import org.lisdev.tunekit.ui.theme.DarkGray
import org.lisdev.tunekit.ui.theme.Gray
import org.lisdev.tunekit.ui.theme.White
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.noise_calibration_apply
import tunekit.shared.generated.resources.noise_calibration_continue
import tunekit.shared.generated.resources.noise_calibration_custom_level
import tunekit.shared.generated.resources.noise_calibration_guide_step1
import tunekit.shared.generated.resources.noise_calibration_guide_step2
import tunekit.shared.generated.resources.noise_calibration_guide_step3
import tunekit.shared.generated.resources.noise_calibration_guide_step4
import tunekit.shared.generated.resources.noise_calibration_guide_title
import tunekit.shared.generated.resources.noise_calibration_guide_warning
import tunekit.shared.generated.resources.noise_calibration_live_level
import tunekit.shared.generated.resources.noise_calibration_manual_label
import tunekit.shared.generated.resources.noise_calibration_manual_range_error
import tunekit.shared.generated.resources.noise_calibration_measure
import tunekit.shared.generated.resources.noise_calibration_mode_manual
import tunekit.shared.generated.resources.noise_calibration_mode_reference
import tunekit.shared.generated.resources.noise_calibration_out_of_range
import tunekit.shared.generated.resources.noise_calibration_reference_level
import tunekit.shared.generated.resources.noise_calibration_reference_preset
import tunekit.shared.generated.resources.noise_calibration_reference_range_error
import tunekit.shared.generated.resources.noise_calibration_result
import tunekit.shared.generated.resources.noise_calibration_result_detail
import tunekit.shared.generated.resources.noise_calibration_title
import tunekit.shared.generated.resources.noise_calibration_unstable
import tunekit.shared.generated.resources.noise_meter_scale_dbfs
import tunekit.shared.generated.resources.noise_meter_scale_spl
import tunekit.shared.generated.resources.symbol_close
import tunekit.shared.generated.resources.tuner_cancel

/**
 * Mandatory instruction dialog shown before every calibration: explains how
 * to place the phone near an external calibrator or reference meter and what
 * the 3-second measurement expects. There is deliberately no "do not show
 * again" option.
 *
 * @param onContinue Invoked when the user confirms and wants to proceed to
 * the calibration screen.
 * @param onDismiss Invoked when the user cancels the calibration.
 */
@Composable
internal fun NoiseMeterCalibrationGuideDialog(onContinue: () -> Unit, onDismiss: () -> Unit) {
    val title = stringResource(Res.string.noise_calibration_guide_title)
    val steps = listOf(
        stringResource(Res.string.noise_calibration_guide_step1),
        stringResource(Res.string.noise_calibration_guide_step2),
        stringResource(Res.string.noise_calibration_guide_step3),
        stringResource(Res.string.noise_calibration_guide_step4),
    )
    val warning = stringResource(Res.string.noise_calibration_guide_warning)
    val continueLabel = stringResource(Res.string.noise_calibration_continue)
    val cancelLabel = stringResource(Res.string.tuner_cancel)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                steps.forEachIndexed { index, step ->
                    Text(
                        text = "${index + 1}. $step",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (index != steps.lastIndex) Spacer(Modifier.height(8.dp))
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = warning,
                    color = Gray,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onContinue) {
                Text(continueLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(cancelLabel)
            }
        },
    )
}

/**
 * Returns the calibration ViewModel of the current composition, or `null`
 * inside Compose previews where no ViewModel can be created.
 */
@Composable
internal fun rememberCalibrationViewModelOrNull(): NoiseMeterCalibrationViewModel? {
    if (LocalInspectionMode.current) return null
    return viewModel()
}

/** Mode of the calibration screen. */
private enum class CalibrationMode {
    Reference,
    Manual,
}

/**
 * Full-screen calibration overlay opened from `Settings → Noise` after the
 * instruction dialog was confirmed. It owns a live microphone capture and
 * offers two modes:
 *
 * - **By reference** — choose 94 dB, 114 dB or a custom 40–140 dB reference
 *   level, watch live dBFS/SPL, run the 3-second measurement with a progress
 *   bar and apply the calculated offset `K = reference − measured dBFS` when
 *   the measurement was stable;
 * - **Manual** — enter a known offset `K` (80–160 dB) directly.
 *
 * @param viewModel Calibration ViewModel owning capture and measurement.
 * @param onClose Invoked when the overlay should be closed.
 */
@Composable
internal fun NoiseMeterCalibrationOverlay(viewModel: NoiseMeterCalibrationViewModel, onClose: () -> Unit) {
    val state = viewModel.uiState.collectAsState().value
    val settings = viewModel.settings.collectAsState().value
    ScreenActivityEffect(viewModel)
    var mode by rememberSaveable { mutableStateOf(CalibrationMode.Reference) }
    var referenceText by rememberSaveable(settings.lastCalibrationReferenceDb) {
        mutableStateOf(formatNoiseLevel(settings.lastCalibrationReferenceDb))
    }
    var manualText by rememberSaveable(settings.calibrationOffsetDb) {
        mutableStateOf(formatCalibrationOffset(settings.calibrationOffsetDb))
    }
    var permissionDialogDismissed by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(state.microphonePermission) {
        if (state.microphonePermission == MicrophonePermissionStatus.NotRequested) {
            MicrophonePermissionBridge.onRequestPermission?.invoke()
        }
    }

    DialogFrame(onClose = onClose) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Black)
                .systemBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            CalibrationHeader(onClose = onClose)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth()) {
                UnderlinedTab(
                    label = stringResource(Res.string.noise_calibration_mode_reference),
                    selected = mode == CalibrationMode.Reference,
                    onClick = {
                        if (state.phase != CalibrationPhase.Measuring) {
                            viewModel.dismissResult()
                            mode = CalibrationMode.Reference
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
                UnderlinedTab(
                    label = stringResource(Res.string.noise_calibration_mode_manual),
                    selected = mode == CalibrationMode.Manual,
                    onClick = {
                        if (state.phase != CalibrationPhase.Measuring) {
                            viewModel.cancelMeasurement()
                            mode = CalibrationMode.Manual
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(12.dp))
            when (mode) {
                CalibrationMode.Reference -> ReferenceCalibrationContent(
                    state = state,
                    viewModel = viewModel,
                    referenceText = referenceText,
                    onReferenceTextChange = { referenceText = it },
                    onClose = onClose,
                )

                CalibrationMode.Manual -> ManualCalibrationContent(
                    state = state,
                    viewModel = viewModel,
                    manualText = manualText,
                    onManualTextChange = { manualText = it },
                    onClose = onClose,
                )
            }
        }
    }

    if (state.microphonePermission != MicrophonePermissionStatus.Granted &&
        state.microphonePermission != MicrophonePermissionStatus.NotRequested &&
        !permissionDialogDismissed
    ) {
        MicrophonePermissionDialog(
            permanentlyDenied = state.microphonePermission == MicrophonePermissionStatus.PermanentlyDenied,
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
 * Full-screen dialog frame used by the calibration overlay.
 */
@Composable
private fun DialogFrame(onClose: () -> Unit, content: @Composable () -> Unit) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        content()
    }
}

/**
 * Header row of the calibration overlay with the title and close action.
 */
@Composable
private fun CalibrationHeader(onClose: () -> Unit) {
    val title = stringResource(Res.string.noise_calibration_title)
    val close = stringResource(Res.string.symbol_close)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = White,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onClose) {
            Text(text = close, color = White, style = MaterialTheme.typography.titleMedium)
        }
    }
}

/**
 * Reference-based calibration tab: live levels, reference level input,
 * measurement button, progress bar and the calculated result with apply /
 * discard actions.
 */
@Composable
private fun ReferenceCalibrationContent(
    state: CalibrationUiState,
    viewModel: NoiseMeterCalibrationViewModel,
    referenceText: String,
    onReferenceTextChange: (String) -> Unit,
    onClose: () -> Unit,
) {
    val parsedReference = parseNoiseDecimalInRange(
        referenceText,
        NoiseMeterSettings.MIN_REFERENCE_DB,
        NoiseMeterSettings.MAX_REFERENCE_DB,
    )
    val showReferenceError = referenceText.isNotEmpty() && parsedReference == null
    val measuring = state.phase == CalibrationPhase.Measuring
    val dbfsUnit = stringResource(Res.string.noise_meter_scale_dbfs)
    val splUnit = stringResource(Res.string.noise_meter_scale_spl)
    val referenceRangeError = stringResource(
        Res.string.noise_calibration_reference_range_error,
        formatNoiseLevel(NoiseMeterSettings.MIN_REFERENCE_DB),
        formatNoiseLevel(NoiseMeterSettings.MAX_REFERENCE_DB),
    )

    LiveLevelBlock(state = state, dbfsUnit = dbfsUnit, splUnit = splUnit)

    Spacer(Modifier.height(16.dp))
    Text(
        text = stringResource(Res.string.noise_calibration_reference_level),
        color = White,
        style = MaterialTheme.typography.titleSmall,
    )
    Spacer(Modifier.height(4.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (preset in listOf(94f, 114f)) {
            val presetLabel = stringResource(
                Res.string.noise_calibration_reference_preset,
                formatNoiseLevel(preset),
            )
            UnderlinedTab(
                label = presetLabel,
                selected = parsedReference == preset,
                onClick = {
                    if (!measuring) {
                        onReferenceTextChange(preset.toInt().toString())
                        viewModel.dismissResult()
                    }
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = referenceText,
        onValueChange = { raw ->
            if (!measuring) {
                filterNoiseDecimalInput(raw)?.let(onReferenceTextChange)
            }
        },
        enabled = !measuring,
        label = { Text(stringResource(Res.string.noise_calibration_custom_level)) },
        isError = showReferenceError,
        supportingText = if (showReferenceError) {
            { Text(referenceRangeError) }
        } else {
            null
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        colors = noiseTextFieldColors(),
        modifier = Modifier.fillMaxWidth(),
    )

    Spacer(Modifier.height(12.dp))
    if (measuring) {
        val progress = state.progress.coerceIn(0f, 1f)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(DarkGray),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress)
                    .height(8.dp)
                    .background(White),
            )
        }
        Spacer(Modifier.height(12.dp))
    }
    TuneKitButton(
        label = stringResource(Res.string.noise_calibration_measure),
        onClick = { parsedReference?.let(viewModel::startMeasurement) },
        enabled = !measuring && parsedReference != null && state.isCapturing,
        modifier = Modifier.fillMaxWidth(),
    )

    val result = state.result
    when (state.phase) {
        CalibrationPhase.Success -> if (result != null) {
            Spacer(Modifier.height(16.dp))
            ResultBlock(result = result, onApply = {
                viewModel.applyResult()
                onClose()
            }, onDiscard = { viewModel.dismissResult() })
        }

        CalibrationPhase.Unstable -> {
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(Res.string.noise_calibration_unstable),
                color = White,
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        CalibrationPhase.OutOfRange -> {
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(Res.string.noise_calibration_out_of_range),
                color = White,
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        CalibrationPhase.Idle, CalibrationPhase.Measuring -> Unit
    }
}

/**
 * Live level block showing the current dBFS and dB SPL readings of the
 * calibration capture.
 */
@Composable
private fun LiveLevelBlock(state: CalibrationUiState, dbfsUnit: String, splUnit: String) {
    Text(
        text = stringResource(Res.string.noise_calibration_live_level),
        color = Gray,
        style = MaterialTheme.typography.titleSmall,
    )
    Spacer(Modifier.height(4.dp))
    Row(Modifier.fillMaxWidth()) {
        Text(
            text = formatNoiseLevel(state.liveDbfs),
            color = White,
            style = MaterialTheme.typography.displayMedium,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.Center,
        )
        Text(
            text = formatNoiseLevel(state.liveSpl),
            color = White,
            style = MaterialTheme.typography.displayMedium,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.Center,
        )
    }
    Row(Modifier.fillMaxWidth()) {
        Text(
            text = dbfsUnit,
            color = Gray,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.Center,
        )
        Text(
            text = splUnit,
            color = Gray,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * Result block of a successful calibration measurement with apply and
 * discard buttons.
 */
@Composable
private fun ResultBlock(result: CalibrationResult, onApply: () -> Unit, onDiscard: () -> Unit) {
    val measured = result.referenceDb - result.offsetDb
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .background(DarkGray)
            .padding(12.dp),
    ) {
        Text(
            text = stringResource(Res.string.noise_calibration_result, formatCalibrationOffset(result.offsetDb)),
            color = White,
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(
                Res.string.noise_calibration_result_detail,
                formatNoiseLevel(result.referenceDb),
                formatNoiseLevel(measured),
            ),
            color = Gray,
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth()) {
            TuneKitButton(
                label = stringResource(Res.string.tuner_cancel),
                onClick = onDiscard,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 10.dp),
            )
            Spacer(Modifier.width(8.dp))
            TuneKitButton(
                label = stringResource(Res.string.noise_calibration_apply),
                onClick = onApply,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 10.dp),
            )
        }
    }
}

/**
 * Manual calibration tab: direct entry of the offset `K` in the supported
 * 80–160 dB range.
 */
@Composable
private fun ManualCalibrationContent(
    state: CalibrationUiState,
    viewModel: NoiseMeterCalibrationViewModel,
    manualText: String,
    onManualTextChange: (String) -> Unit,
    onClose: () -> Unit,
) {
    val parsedOffset = parseNoiseDecimalInRange(
        manualText,
        NoiseMeterSettings.MIN_CALIBRATION_OFFSET_DB,
        NoiseMeterSettings.MAX_CALIBRATION_OFFSET_DB,
    )
    val showError = manualText.isNotEmpty() && parsedOffset == null
    val rangeError = stringResource(
        Res.string.noise_calibration_manual_range_error,
        formatNoiseLevel(NoiseMeterSettings.MIN_CALIBRATION_OFFSET_DB),
        formatNoiseLevel(NoiseMeterSettings.MAX_CALIBRATION_OFFSET_DB),
    )
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = manualText,
        onValueChange = { raw ->
            filterNoiseDecimalInput(raw)?.let(onManualTextChange)
        },
        label = { Text(stringResource(Res.string.noise_calibration_manual_label)) },
        isError = showError,
        supportingText = if (showError) {
            { Text(rangeError) }
        } else {
            null
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        colors = noiseTextFieldColors(),
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(16.dp))
    TuneKitButton(
        label = stringResource(Res.string.noise_calibration_apply),
        onClick = {
            parsedOffset?.let { value ->
                if (viewModel.applyManualOffset(value)) {
                    onClose()
                }
            }
        },
        enabled = parsedOffset != null,
        modifier = Modifier.fillMaxWidth(),
    )
    if (state.phase == CalibrationPhase.Measuring) {
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(Res.string.noise_calibration_unstable),
            color = Gray,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** Shared text field colors of the dark calibration overlay. */
@Composable
private fun noiseTextFieldColors() = TextFieldDefaults.colors(
    focusedContainerColor = DarkGray,
    unfocusedContainerColor = DarkGray,
    focusedLabelColor = Gray,
    unfocusedLabelColor = Gray,
    focusedTextColor = White,
    unfocusedTextColor = White,
)
