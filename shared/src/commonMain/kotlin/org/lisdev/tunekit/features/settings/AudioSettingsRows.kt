package org.lisdev.tunekit.features.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalInspectionMode
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.lisdev.tunekit.core.audio.AudioChannelPreference
import org.lisdev.tunekit.core.audio.AudioSourcePreference
import org.lisdev.tunekit.core.audio.isUnprocessedSourceSupported
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.audio_channel_desc_left
import tunekit.shared.generated.resources.audio_channel_desc_right
import tunekit.shared.generated.resources.audio_channel_desc_sum
import tunekit.shared.generated.resources.audio_channel_left
import tunekit.shared.generated.resources.audio_channel_right
import tunekit.shared.generated.resources.audio_channel_sum
import tunekit.shared.generated.resources.audio_source_auto
import tunekit.shared.generated.resources.audio_source_desc_auto
import tunekit.shared.generated.resources.audio_source_desc_mic
import tunekit.shared.generated.resources.audio_source_desc_unprocessed
import tunekit.shared.generated.resources.audio_source_desc_voice_recognition
import tunekit.shared.generated.resources.audio_source_mic
import tunekit.shared.generated.resources.audio_source_unprocessed
import tunekit.shared.generated.resources.audio_source_voice_recognition

/**
 * Shared audio source option row used by the tuner, spectrum and noise meter
 * settings sections: `Auto` / `UNPROCESSED` / `VOICE_RECOGNITION` / `MIC` in a
 * 2×2 grid with a dynamic description of the selected source type below the
 * options.
 *
 * `UNPROCESSED` is shown only when the device advertises it
 * ([isUnprocessedSourceSupported]); otherwise it is omitted from the list and
 * a previously stored `Unprocessed` selection falls back to `Auto`.
 *
 * @param label Localized row title naming the tool this source belongs to.
 * @param source Currently selected source preference.
 * @param onSourceSelected Callback invoked with the selected source.
 * @param showDescription Whether the dynamic source description is shown
 * under the options (used only for the first capture setting in the section).
 */
@Composable
internal fun AudioSourceSettingRow(
    label: String,
    source: AudioSourcePreference,
    onSourceSelected: (AudioSourcePreference) -> Unit,
    showDescription: Boolean = false,
) {
    val inspectionMode = LocalInspectionMode.current
    val unprocessedSupported = inspectionMode || isUnprocessedSourceSupported()
    val effectiveSource = if (!unprocessedSupported && source == AudioSourcePreference.Unprocessed) {
        AudioSourcePreference.Auto
    } else {
        source
    }
    if (effectiveSource != source) {
        LaunchedEffect(effectiveSource) { onSourceSelected(effectiveSource) }
    }
    val options = buildList {
        add(AudioSourcePreference.Auto to stringResource(Res.string.audio_source_auto))
        if (unprocessedSupported) {
            add(AudioSourcePreference.Unprocessed to stringResource(Res.string.audio_source_unprocessed))
        }
        add(AudioSourcePreference.VoiceRecognition to stringResource(Res.string.audio_source_voice_recognition))
        add(AudioSourcePreference.Mic to stringResource(Res.string.audio_source_mic))
    }
    SettingsOptionRow(
        label = label,
        options = options,
        selected = effectiveSource,
        onSelect = onSourceSelected,
        description = if (showDescription) {
            stringResource(audioSourceDescriptionRes(effectiveSource))
        } else {
            null
        },
        optionsPerRow = 2,
    )
}

/**
 * Shared audio channel option row used by the tuner settings section with a
 * dynamic description of the selected channel mode below the options.
 *
 * @param label Localized row title naming the tool this setting belongs to.
 * @param channel Currently selected channel mode.
 * @param options Ordered channel options offered by the tool (for example
 * `Sum`, `Left`, `Right`).
 * @param onChannelSelected Callback invoked with the selected channel.
 * @param showDescription Whether the dynamic channel description is shown
 * under the options.
 */
@Composable
internal fun AudioChannelSettingRow(
    label: String,
    channel: AudioChannelPreference,
    options: List<AudioChannelPreference>,
    onChannelSelected: (AudioChannelPreference) -> Unit,
    showDescription: Boolean = false,
) {
    val optionPairs = options.map { option ->
        option to stringResource(audioChannelLabelRes(option))
    }
    SettingsOptionRow(
        label = label,
        options = optionPairs,
        selected = channel,
        onSelect = onChannelSelected,
        description = if (showDescription) {
            stringResource(audioChannelDescriptionRes(channel))
        } else {
            null
        },
    )
}

/** Resource of the dynamic description matching a selected audio source. */
private fun audioSourceDescriptionRes(source: AudioSourcePreference): StringResource = when (source) {
    AudioSourcePreference.Auto -> Res.string.audio_source_desc_auto
    AudioSourcePreference.Unprocessed -> Res.string.audio_source_desc_unprocessed
    AudioSourcePreference.VoiceRecognition -> Res.string.audio_source_desc_voice_recognition
    AudioSourcePreference.Mic -> Res.string.audio_source_desc_mic
}

/** Resource of the short channel option label. */
private fun audioChannelLabelRes(channel: AudioChannelPreference): StringResource = when (channel) {
    AudioChannelPreference.Sum -> Res.string.audio_channel_sum
    AudioChannelPreference.Left -> Res.string.audio_channel_left
    AudioChannelPreference.Right -> Res.string.audio_channel_right
    AudioChannelPreference.Mono -> Res.string.audio_channel_sum
}

/** Resource of the dynamic description matching a selected channel mode. */
private fun audioChannelDescriptionRes(channel: AudioChannelPreference): StringResource = when (channel) {
    AudioChannelPreference.Sum, AudioChannelPreference.Mono -> Res.string.audio_channel_desc_sum
    AudioChannelPreference.Left -> Res.string.audio_channel_desc_left
    AudioChannelPreference.Right -> Res.string.audio_channel_desc_right
}
