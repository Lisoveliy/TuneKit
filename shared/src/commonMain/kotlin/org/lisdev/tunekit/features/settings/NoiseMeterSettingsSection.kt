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
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.lisdev.tunekit.core.audio.AudioSourcePreference
import org.lisdev.tunekit.core.settings.NoiseMeterSettings
import org.lisdev.tunekit.features.noisemeter.formatCalibrationOffset
import org.lisdev.tunekit.ui.components.TuneKitButton
import org.lisdev.tunekit.ui.theme.Gray
import org.lisdev.tunekit.ui.theme.White
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.noise_audio_source
import tunekit.shared.generated.resources.noise_audio_source_auto
import tunekit.shared.generated.resources.noise_audio_source_desc_auto
import tunekit.shared.generated.resources.noise_audio_source_desc_mic
import tunekit.shared.generated.resources.noise_audio_source_desc_unprocessed
import tunekit.shared.generated.resources.noise_audio_source_desc_voice_recognition
import tunekit.shared.generated.resources.noise_audio_source_mic
import tunekit.shared.generated.resources.noise_audio_source_unprocessed
import tunekit.shared.generated.resources.noise_audio_source_voice_recognition
import tunekit.shared.generated.resources.noise_calibrate
import tunekit.shared.generated.resources.noise_calibration
import tunekit.shared.generated.resources.noise_calibration_status_calibrated
import tunekit.shared.generated.resources.noise_calibration_status_uncalibrated
import tunekit.shared.generated.resources.noise_processed_source
import tunekit.shared.generated.resources.noise_reset_calibration
import tunekit.shared.generated.resources.settings_section_noise

/**
 * Section of the global settings screen with the rarely changed sound level
 * meter settings: the microphone audio source preference (with a dynamic
 * description of the selected source type below the options) and the
 * calibration block with its status, the `Calibrate` button (which first
 * shows the mandatory instruction dialog) and the calibration reset button.
 * Weighting, time weighting, Hold and Reset live on the noise meter screen
 * itself; the graph time window and dB SPL scale are adjusted directly on the
 * graph with its edge sliders; manual offset entry and measurement by a
 * reference are inside the calibration overlay.
 *
 * @param settings Current sound level meter settings.
 * @param processedSource Whether the last capture used the processed `MIC`
 * source, shown below the calibration status.
 * @param onUpdate Callback applying a transformation to the sound level meter
 * settings (audio source selection).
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
    val audioSourceLabel = stringResource(Res.string.noise_audio_source)
    val audioSourceOptions = listOf(
        AudioSourcePreference.Auto to stringResource(Res.string.noise_audio_source_auto),
        AudioSourcePreference.Unprocessed to stringResource(Res.string.noise_audio_source_unprocessed),
        AudioSourcePreference.VoiceRecognition to stringResource(Res.string.noise_audio_source_voice_recognition),
        AudioSourcePreference.Mic to stringResource(Res.string.noise_audio_source_mic),
    )
    val audioSourceDescription = stringResource(audioSourceDescriptionRes(settings.audioSource))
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
        SettingsOptionRow(
            label = audioSourceLabel,
            options = audioSourceOptions,
            selected = settings.audioSource,
            onSelect = { source -> onUpdate { it.copy(audioSource = source) } },
            description = audioSourceDescription,
            optionsPerRow = 2,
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

/** Resource of the dynamic description matching a selected audio source. */
private fun audioSourceDescriptionRes(source: AudioSourcePreference): StringResource = when (source) {
    AudioSourcePreference.Auto -> Res.string.noise_audio_source_desc_auto
    AudioSourcePreference.Unprocessed -> Res.string.noise_audio_source_desc_unprocessed
    AudioSourcePreference.VoiceRecognition -> Res.string.noise_audio_source_desc_voice_recognition
    AudioSourcePreference.Mic -> Res.string.noise_audio_source_desc_mic
}
