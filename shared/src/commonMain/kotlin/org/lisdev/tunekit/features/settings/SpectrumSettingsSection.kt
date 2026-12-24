package org.lisdev.tunekit.features.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.lisdev.tunekit.core.settings.SpectrumAveraging
import org.lisdev.tunekit.core.settings.SpectrumFftSize
import org.lisdev.tunekit.core.settings.SpectrumMapHistory
import org.lisdev.tunekit.core.settings.SpectrumOverlap
import org.lisdev.tunekit.core.settings.SpectrumPeakHold
import org.lisdev.tunekit.core.settings.SpectrumRecordFormat
import org.lisdev.tunekit.core.settings.SpectrumScale
import org.lisdev.tunekit.core.settings.SpectrumSettings
import org.lisdev.tunekit.ui.components.UnderlinedTab
import org.lisdev.tunekit.ui.theme.White
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.settings_section_spectrum
import tunekit.shared.generated.resources.spectrum_averaging
import tunekit.shared.generated.resources.spectrum_fft_size
import tunekit.shared.generated.resources.spectrum_map_history
import tunekit.shared.generated.resources.spectrum_option_infinite
import tunekit.shared.generated.resources.spectrum_option_linear
import tunekit.shared.generated.resources.spectrum_option_log
import tunekit.shared.generated.resources.spectrum_option_ms
import tunekit.shared.generated.resources.spectrum_option_off
import tunekit.shared.generated.resources.spectrum_option_percent
import tunekit.shared.generated.resources.spectrum_option_png
import tunekit.shared.generated.resources.spectrum_option_seconds
import tunekit.shared.generated.resources.spectrum_option_wav
import tunekit.shared.generated.resources.spectrum_option_wav_png
import tunekit.shared.generated.resources.spectrum_overlap
import tunekit.shared.generated.resources.spectrum_peak_hold
import tunekit.shared.generated.resources.spectrum_record_format
import tunekit.shared.generated.resources.spectrum_scale

/**
 * Section of the global settings screen with the rarely changed spectrum
 * analyzer settings: FFT size, overlap, averaging, frequency scale, peak
 * hold time, map history and recording format. The floor slider, display
 * mode, peak hold toggle/reset and recording button stay on the spectrum
 * screen itself; the `Spectrum` section is the anchor the navigation jumps
 * to when the user opens the settings from the spectrum tab.
 *
 * @param settings Current spectrum settings.
 * @param onUpdate Callback applying a transformation to the settings.
 * @param modifier Modifier for the section root.
 */
@Composable
internal fun SpectrumSettingsSection(
    settings: SpectrumSettings,
    onUpdate: ((SpectrumSettings) -> SpectrumSettings) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sectionTitle = stringResource(Res.string.settings_section_spectrum)

    val fftOptions = SpectrumFftSize.entries.map { it to it.samples.toString() }
    val overlapOptions = SpectrumOverlap.entries.map {
        it to stringResource(Res.string.spectrum_option_percent, it.percent)
    }
    val averagingOptions = SpectrumAveraging.entries.map {
        it to when (it) {
            SpectrumAveraging.Off -> stringResource(Res.string.spectrum_option_off)
            else -> stringResource(Res.string.spectrum_option_ms, it.tauMs)
        }
    }
    val scaleOptions = SpectrumScale.entries.map {
        it to when (it) {
            SpectrumScale.Log -> stringResource(Res.string.spectrum_option_log)
            SpectrumScale.Linear -> stringResource(Res.string.spectrum_option_linear)
        }
    }
    val peakHoldOptions = SpectrumPeakHold.entries.map {
        it to when (val seconds = it.seconds) {
            null -> stringResource(Res.string.spectrum_option_infinite)
            else -> stringResource(Res.string.spectrum_option_seconds, seconds)
        }
    }
    val historyOptions = SpectrumMapHistory.entries.map {
        it to stringResource(Res.string.spectrum_option_seconds, it.seconds)
    }
    val recordOptions = SpectrumRecordFormat.entries.map {
        it to when (it) {
            SpectrumRecordFormat.Wav -> stringResource(Res.string.spectrum_option_wav)
            SpectrumRecordFormat.Png -> stringResource(Res.string.spectrum_option_png)
            SpectrumRecordFormat.WavAndPng -> stringResource(Res.string.spectrum_option_wav_png)
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = sectionTitle,
            color = White,
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(8.dp))
        OptionRow(
            label = stringResource(Res.string.spectrum_fft_size),
            options = fftOptions,
            selected = settings.fftSize,
            onSelect = { value -> onUpdate { it.copy(fftSize = value) } },
        )
        OptionRow(
            label = stringResource(Res.string.spectrum_overlap),
            options = overlapOptions,
            selected = settings.overlap,
            onSelect = { value -> onUpdate { it.copy(overlap = value) } },
        )
        OptionRow(
            label = stringResource(Res.string.spectrum_averaging),
            options = averagingOptions,
            selected = settings.averaging,
            onSelect = { value -> onUpdate { it.copy(averaging = value) } },
        )
        OptionRow(
            label = stringResource(Res.string.spectrum_scale),
            options = scaleOptions,
            selected = settings.scale,
            onSelect = { value -> onUpdate { it.copy(scale = value) } },
        )
        OptionRow(
            label = stringResource(Res.string.spectrum_peak_hold),
            options = peakHoldOptions,
            selected = settings.peakHold,
            onSelect = { value -> onUpdate { it.copy(peakHold = value) } },
        )
        OptionRow(
            label = stringResource(Res.string.spectrum_map_history),
            options = historyOptions,
            selected = settings.mapHistory,
            onSelect = { value -> onUpdate { it.copy(mapHistory = value) } },
        )
        OptionRow(
            label = stringResource(Res.string.spectrum_record_format),
            options = recordOptions,
            selected = settings.recordFormat,
            onSelect = { value -> onUpdate { it.copy(recordFormat = value) } },
        )
    }
}

/**
 * A labeled row of mutually exclusive text options with an underline under
 * the selected value, matching the language selector and bottom navigation
 * style.
 *
 * @param label Title of the setting.
 * @param options Available options as `(value, localized label)` pairs.
 * @param selected Currently selected value.
 * @param onSelect Callback invoked with the tapped value.
 */
@Composable
private fun <T> OptionRow(
    label: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp),
    ) {
        Text(
            text = label,
            color = White,
            style = MaterialTheme.typography.titleSmall,
        )
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
        ) {
            for ((value, optionLabel) in options) {
                UnderlinedTab(
                    label = optionLabel,
                    selected = value == selected,
                    onClick = { onSelect(value) },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 6.dp),
                )
            }
        }
    }
}

