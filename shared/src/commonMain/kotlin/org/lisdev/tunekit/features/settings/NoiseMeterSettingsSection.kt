package org.lisdev.tunekit.features.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.lisdev.tunekit.core.settings.NoiseMeterSettings
import org.lisdev.tunekit.features.noisemeter.formatCalibrationOffset
import org.lisdev.tunekit.ui.components.TuneKitButton
import org.lisdev.tunekit.ui.theme.Gray
import org.lisdev.tunekit.ui.theme.White
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.noise_calibrate
import tunekit.shared.generated.resources.noise_calibration
import tunekit.shared.generated.resources.noise_calibration_status_calibrated
import tunekit.shared.generated.resources.noise_calibration_status_uncalibrated
import tunekit.shared.generated.resources.noise_graph_window
import tunekit.shared.generated.resources.noise_option_seconds
import tunekit.shared.generated.resources.noise_processed_source
import tunekit.shared.generated.resources.noise_reset_calibration
import tunekit.shared.generated.resources.settings_section_noise

/**
 * Section of the global settings screen with the rarely changed sound level
 * meter settings: the visible graph window and the calibration block with
 * its status, the `Calibrate` button (which first shows the mandatory
 * instruction dialog) and the calibration reset button. Weighting, time
 * weighting, Hold and Reset live on the noise meter screen itself; manual
 * offset entry and measurement by a reference are inside the calibration
 * overlay.
 *
 * @param settings Current sound level meter settings.
 * @param processedSource Whether the last capture used the processed `MIC`
 * source, shown below the calibration status.
 * @param onUpdate Callback applying a transformation to the settings.
 * @param onCalibrate Invoked when the user asks to start calibration; the
 * caller shows the mandatory guide dialog first.
 * @param onResetCalibration Invoked when the calibration should be reset to
 * defaults (`K = 120 dB`, not calibrated).
 * @param modifier Modifier for the section root.
 */
@Composable
internal fun NoiseMeterSettingsSection(
    settings: NoiseMeterSettings,
    processedSource: Boolean,
    onUpdate: ((NoiseMeterSettings) -> NoiseMeterSettings) -> Unit,
    onCalibrate: () -> Unit,
    onResetCalibration: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sectionTitle = stringResource(Res.string.settings_section_noise)
    val windowOptions = NoiseMeterSettings.GRAPH_WINDOW_OPTIONS.sorted().map { seconds ->
        seconds to stringResource(Res.string.noise_option_seconds, seconds)
    }
    val calibrationLabel = stringResource(Res.string.noise_calibration)
    val statusText = stringResource(
        if (settings.calibrated) {
            Res.string.noise_calibration_status_calibrated
        } else {
            Res.string.noise_calibration_status_uncalibrated
        },
        formatCalibrationOffset(settings.calibrationOffsetDb),
    )
    Column(modifier = modifier.fillMaxWidth()) {
        SettingsSectionTitle(text = sectionTitle)
        Spacer(Modifier.height(8.dp))
        SettingsOptionRow(
            label = stringResource(Res.string.noise_graph_window),
            options = windowOptions,
            selected = settings.graphWindowSeconds,
            onSelect = { seconds -> onUpdate { it.withGraphWindowSeconds(seconds) } },
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = calibrationLabel,
            color = White,
            style = MaterialTheme.typography.titleSmall,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = statusText,
            color = Gray,
            style = MaterialTheme.typography.bodySmall,
        )
        if (processedSource) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(Res.string.noise_processed_source),
                color = Gray,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            TuneKitButton(
                label = stringResource(Res.string.noise_calibrate),
                onClick = onCalibrate,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 10.dp),
            )
            Spacer(Modifier.width(8.dp))
            TuneKitButton(
                label = stringResource(Res.string.noise_reset_calibration),
                onClick = onResetCalibration,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 10.dp),
            )
        }
    }
}
