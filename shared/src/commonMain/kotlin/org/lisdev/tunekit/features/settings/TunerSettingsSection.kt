package org.lisdev.tunekit.features.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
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
 * settings: the pitch detection backend (stable YIN or experimental FFT)
 * with a short description under the options that changes with the selected
 * algorithm. Microphone capture settings (audio source and channel) live in
 * the general section of the settings screen. The `Tuner` section is the
 * anchor the navigation jumps to when the user opens the settings from the
 * tuner tab.
 *
 * @param settings Current tuner settings.
 * @param onAlgorithmSelected Callback invoked with the selected pitch
 * detection algorithm.
 * @param modifier Modifier for the section root.
 */
@Composable
internal fun TunerSettingsSection(
    settings: TunerSettings,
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
        SettingsOptionRow(
            label = stringResource(Res.string.tuner_algorithm),
            options = algorithmOptions,
            selected = settings.pitchAlgorithm,
            onSelect = onAlgorithmSelected,
            description = algorithmDescription,
        )
    }
}
