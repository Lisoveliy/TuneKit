package org.lisdev.tunekit.features.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.lisdev.tunekit.core.audio.AudioChannelPreference
import org.lisdev.tunekit.core.audio.AudioSourcePreference
import org.lisdev.tunekit.core.dsp.PitchAlgorithm
import org.lisdev.tunekit.core.settings.TunerSettings
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.settings_section_tuner
import tunekit.shared.generated.resources.tuner_algorithm
import tunekit.shared.generated.resources.tuner_algorithm_description_fft
import tunekit.shared.generated.resources.tuner_algorithm_description_yin
import tunekit.shared.generated.resources.tuner_algorithm_fft
import tunekit.shared.generated.resources.tuner_algorithm_yin

/**
 * Section of the global settings screen with the rarely changed tuner
 * settings: the microphone audio source and input channel selection (with
 * dynamic descriptions of the selected modes) and the pitch detection
 * backend (stable YIN or experimental FFT) with a short description under
 * the options that changes with the selected algorithm. The `Tuner` section
 * is the anchor the navigation jumps to when the user opens the settings
 * from the tuner tab.
 *
 * @param settings Current tuner settings.
 * @param onAudioSourceSelected Callback invoked with the selected microphone
 * audio source.
 * @param onAudioChannelSelected Callback invoked with the selected input
 * channel mode.
 * @param onAlgorithmSelected Callback invoked with the selected pitch
 * detection algorithm.
 * @param modifier Modifier for the section root.
 */
@Composable
internal fun TunerSettingsSection(
    settings: TunerSettings,
    onAudioSourceSelected: (AudioSourcePreference) -> Unit,
    onAudioChannelSelected: (AudioChannelPreference) -> Unit,
    onAlgorithmSelected: (PitchAlgorithm) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sectionTitle = stringResource(Res.string.settings_section_tuner)
    val algorithmOptions = listOf(
        PitchAlgorithm.Yin to stringResource(Res.string.tuner_algorithm_yin),
        PitchAlgorithm.Fft to stringResource(Res.string.tuner_algorithm_fft),
    )
    val algorithmDescription = when (settings.pitchAlgorithm) {
        PitchAlgorithm.Yin -> stringResource(Res.string.tuner_algorithm_description_yin)
        PitchAlgorithm.Fft -> stringResource(Res.string.tuner_algorithm_description_fft)
    }

    Column(modifier = modifier.fillMaxWidth()) {
        SettingsSectionTitle(text = sectionTitle)
        Spacer(Modifier.height(8.dp))
        AudioSourceSettingRow(
            source = settings.audioSource,
            onSourceSelected = onAudioSourceSelected,
        )
        AudioChannelSettingRow(
            channel = settings.audioChannel,
            options = listOf(
                AudioChannelPreference.Sum,
                AudioChannelPreference.Left,
                AudioChannelPreference.Right,
            ),
            onChannelSelected = onAudioChannelSelected,
        )
        SettingsOptionRow(
            label = stringResource(Res.string.tuner_algorithm),
            options = algorithmOptions,
            selected = settings.pitchAlgorithm,
            onSelect = onAlgorithmSelected,
            description = algorithmDescription,
        )
    }
}
