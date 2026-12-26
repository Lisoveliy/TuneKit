package org.lisdev.tunekit.features.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.lisdev.tunekit.core.settings.SpectrumAveraging
import org.lisdev.tunekit.core.settings.SpectrumDbfsScale
import org.lisdev.tunekit.core.settings.SpectrumFftSize
import org.lisdev.tunekit.core.settings.SpectrumOverlap
import org.lisdev.tunekit.core.settings.SpectrumPeakHold
import org.lisdev.tunekit.core.settings.SpectrumRecordFormat
import org.lisdev.tunekit.core.settings.SpectrumScale
import org.lisdev.tunekit.core.settings.SpectrumSettings
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.settings_section_spectrum
import tunekit.shared.generated.resources.spectrum_averaging
import tunekit.shared.generated.resources.spectrum_dbfs_scale
import tunekit.shared.generated.resources.spectrum_fft_size
import tunekit.shared.generated.resources.spectrum_fft_size_description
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
import tunekit.shared.generated.resources.spectrum_overlap_description
import tunekit.shared.generated.resources.spectrum_peak_hold
import tunekit.shared.generated.resources.spectrum_record_format
import tunekit.shared.generated.resources.spectrum_scale

/**
 * Section of the global settings screen with the rarely changed spectrum
 * analyzer settings: the microphone audio source, FFT size, overlap,
 * averaging, frequency scale, dBFS scale, peak hold time and recording
 * format. The floor slider, map history slider, display mode, peak hold
 * toggle/reset and recording button stay on the spectrum screen itself; the
 * `Spectrum` section is the anchor the navigation jumps to when the user
 * opens the settings from the spectrum tab.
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
    val dbfsScaleOptions = SpectrumDbfsScale.entries.map {
        it to when (it) {
            SpectrumDbfsScale.Linear -> stringResource(Res.string.spectrum_option_linear)
            SpectrumDbfsScale.Logarithmic -> stringResource(Res.string.spectrum_option_log)
        }
    }
    val recordOptions = SpectrumRecordFormat.entries.map {
        it to when (it) {
            SpectrumRecordFormat.Wav -> stringResource(Res.string.spectrum_option_wav)
            SpectrumRecordFormat.Png -> stringResource(Res.string.spectrum_option_png)
            SpectrumRecordFormat.WavAndPng -> stringResource(Res.string.spectrum_option_wav_png)
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        SettingsSectionTitle(text = sectionTitle)
        Spacer(Modifier.height(8.dp))
        AudioSourceSettingRow(
            source = settings.audioSource,
            onSourceSelected = { value -> onUpdate { it.copy(audioSource = value) } },
        )
        SettingsOptionRow(
            label = stringResource(Res.string.spectrum_fft_size),
            options = fftOptions,
            selected = settings.fftSize,
            onSelect = { value -> onUpdate { it.copy(fftSize = value) } },
            description = stringResource(Res.string.spectrum_fft_size_description),
        )
        SettingsOptionRow(
            label = stringResource(Res.string.spectrum_overlap),
            options = overlapOptions,
            selected = settings.overlap,
            onSelect = { value -> onUpdate { it.copy(overlap = value) } },
            description = stringResource(Res.string.spectrum_overlap_description),
        )
        SettingsOptionRow(
            label = stringResource(Res.string.spectrum_averaging),
            options = averagingOptions,
            selected = settings.averaging,
            onSelect = { value -> onUpdate { it.copy(averaging = value) } },
        )
        SettingsOptionRow(
            label = stringResource(Res.string.spectrum_scale),
            options = scaleOptions,
            selected = settings.scale,
            onSelect = { value -> onUpdate { it.copy(scale = value) } },
        )
        SettingsOptionRow(
            label = stringResource(Res.string.spectrum_dbfs_scale),
            options = dbfsScaleOptions,
            selected = settings.dbfsScale,
            onSelect = { value -> onUpdate { it.copy(dbfsScale = value) } },
        )
        SettingsOptionRow(
            label = stringResource(Res.string.spectrum_peak_hold),
            options = peakHoldOptions,
            selected = settings.peakHold,
            onSelect = { value -> onUpdate { it.copy(peakHold = value) } },
        )
        SettingsOptionRow(
            label = stringResource(Res.string.spectrum_record_format),
            options = recordOptions,
            selected = settings.recordFormat,
            onSelect = { value -> onUpdate { it.copy(recordFormat = value) } },
        )
    }
}
