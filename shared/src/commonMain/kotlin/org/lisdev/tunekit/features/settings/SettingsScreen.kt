package org.lisdev.tunekit.features.settings

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.stringResource
import org.lisdev.tunekit.core.audio.AudioChannelPreference
import org.lisdev.tunekit.core.audio.AudioSourcePreference
import org.lisdev.tunekit.core.dsp.PitchAlgorithm
import org.lisdev.tunekit.core.music.NoteNaming
import org.lisdev.tunekit.core.settings.AppLanguage
import org.lisdev.tunekit.core.settings.NoiseMeterSettings
import org.lisdev.tunekit.core.settings.SpectrumSettings
import org.lisdev.tunekit.core.settings.TunerSettings
import org.lisdev.tunekit.features.noisemeter.NoiseMeterCalibrationGuideDialog
import org.lisdev.tunekit.features.noisemeter.NoiseMeterCalibrationOverlay
import org.lisdev.tunekit.features.noisemeter.rememberCalibrationViewModelOrNull
import org.lisdev.tunekit.ui.components.TuneKitButton
import org.lisdev.tunekit.ui.theme.Gray
import org.lisdev.tunekit.ui.theme.TuneKitTheme
import org.lisdev.tunekit.ui.theme.White
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.app_copyright
import tunekit.shared.generated.resources.app_license
import tunekit.shared.generated.resources.app_name
import tunekit.shared.generated.resources.app_site
import tunekit.shared.generated.resources.audio_channels_spectrum
import tunekit.shared.generated.resources.audio_channels_tuner
import tunekit.shared.generated.resources.audio_source_noise
import tunekit.shared.generated.resources.audio_source_spectrum
import tunekit.shared.generated.resources.audio_source_tuner
import tunekit.shared.generated.resources.settings_language
import tunekit.shared.generated.resources.settings_language_english
import tunekit.shared.generated.resources.settings_language_russian
import tunekit.shared.generated.resources.settings_language_system
import tunekit.shared.generated.resources.settings_note_names
import tunekit.shared.generated.resources.settings_note_names_letters
import tunekit.shared.generated.resources.settings_note_names_solfeggio
import tunekit.shared.generated.resources.settings_reset
import tunekit.shared.generated.resources.settings_reset_confirm
import tunekit.shared.generated.resources.settings_reset_message
import tunekit.shared.generated.resources.settings_reset_title
import tunekit.shared.generated.resources.settings_section_general
import tunekit.shared.generated.resources.settings_version
import tunekit.shared.generated.resources.tuner_cancel
import kotlin.math.roundToInt

/** Duration of the animated jump from the top to the target section, ms. */
private const val ANCHOR_SCROLL_DURATION_MS = 600

/**
 * Sample settings state rendered inside Compose previews.
 */
private val PreviewSettingsUiState = SettingsUiState(
    loaded = true,
    language = AppLanguage.System,
    version = "v0.1.1",
)

/**
 * Returns the settings state for the current composition.
 *
 * In a regular app environment this instantiates [SettingsViewModel] and
 * reads its `StateFlow`; the very same ViewModel instance is shared with
 * [org.lisdev.tunekit.App], which applies the language before the first
 * localized frame is drawn. Inside a Compose preview (`LocalInspectionMode`
 * is true) it returns [PreviewSettingsUiState] without touching the
 * ViewModel, because layoutlib cannot initialize `Dispatchers.Main`.
 *
 * @return Current settings UI state.
 */
@Composable
internal fun rememberSettingsUiState(): SettingsUiState {
    if (LocalInspectionMode.current) {
        return PreviewSettingsUiState
    }
    val viewModel: SettingsViewModel = viewModel()
    return viewModel.uiState.collectAsState().value
}

/**
 * Returns the settings ViewModel for the current composition, or `null`
 * inside a Compose preview where no ViewModel can be created. Actions
 * invoked through the returned instance become no-ops in previews.
 *
 * @return ViewModel of the settings screen or `null` in previews.
 */
@Composable
internal fun rememberSettingsViewModelOrNull(): SettingsViewModel? {
    if (LocalInspectionMode.current) {
        return null
    }
    return viewModel()
}

/**
 * Returns the spectrum settings for the current composition. Inside a
 * Compose preview it returns the defaults without touching the ViewModel.
 *
 * @return Current spectrum settings.
 */
@Composable
internal fun rememberSpectrumSettingsState(): SpectrumSettings {
    if (LocalInspectionMode.current) {
        return SpectrumSettings()
    }
    val viewModel: SettingsViewModel = viewModel()
    return viewModel.spectrumSettings.collectAsState().value
}

/**
 * Returns the tuner settings for the current composition. Inside a Compose
 * preview it returns the defaults without touching the ViewModel.
 *
 * @return Current tuner settings.
 */
@Composable
internal fun rememberTunerSettingsState(): TunerSettings {
    if (LocalInspectionMode.current) {
        return TunerSettings()
    }
    val viewModel: SettingsViewModel = viewModel()
    return viewModel.tunerSettings.collectAsState().value
}

/**
 * Returns the sound level meter settings for the current composition. Inside
 * a Compose preview it returns the defaults without touching the ViewModel.
 *
 * @return Current sound level meter settings.
 */
@Composable
internal fun rememberNoiseMeterSettingsState(): NoiseMeterSettings {
    if (LocalInspectionMode.current) {
        return NoiseMeterSettings()
    }
    val viewModel: SettingsViewModel = viewModel()
    return viewModel.noiseMeterSettings.collectAsState().value
}

/**
 * Returns whether the last noise meter capture used the processed `MIC`
 * source; inside Compose previews it returns `false` without touching the
 * ViewModel.
 *
 * @return Processed-source status for the calibration block.
 */
@Composable
internal fun rememberNoiseMeterProcessedSourceState(): Boolean {
    if (LocalInspectionMode.current) {
        return false
    }
    val viewModel: SettingsViewModel = viewModel()
    return viewModel.noiseMeterProcessedSource.collectAsState().value
}

/**
 * Screen of the application settings: the general section (language, note
 * names, A4 reference, reset action, About) plus the sections of rarely
 * changed tool settings: `Tuner`, `Spectrum` and `Noise`. The
 * language, note naming convention, A4 reference and tool settings are
 * applied and persisted by [SettingsViewModel] through their shared
 * repositories. The screen scrolls to [initialSection] when it opens,
 * implementing the anchor requested by the tab the user came from.
 *
 * @param modifier Modifier for the screen root.
 * @param initialSection Section to scroll to when the screen opens.
 */
@Composable
fun SettingsScreen(modifier: Modifier = Modifier, initialSection: SettingsSection = SettingsSection.General) {
    val state = rememberSettingsUiState()
    val viewModel = rememberSettingsViewModelOrNull()
    val tunerSettings = rememberTunerSettingsState()
    val spectrumSettings = rememberSpectrumSettingsState()
    val noiseMeterSettings = rememberNoiseMeterSettingsState()
    val noiseMeterProcessedSource = rememberNoiseMeterProcessedSourceState()
    val calibrationViewModel = rememberCalibrationViewModelOrNull()
    var resetDialogVisible by rememberSaveable { mutableStateOf(false) }
    var calibrationGuideVisible by rememberSaveable { mutableStateOf(false) }
    var calibrationOverlayVisible by rememberSaveable { mutableStateOf(false) }

    SettingsContent(
        state = state,
        tunerSettings = tunerSettings,
        spectrumSettings = spectrumSettings,
        noiseMeterSettings = noiseMeterSettings,
        noiseMeterProcessedSource = noiseMeterProcessedSource,
        initialSection = initialSection,
        onLanguageSelected = { language -> viewModel?.setLanguage(language) },
        onNoteNamingSelected = { noteNaming -> viewModel?.setNoteNaming(noteNaming) },
        onA4Step = { step ->
            when (step) {
                1 -> viewModel?.increaseA4()
                -1 -> viewModel?.decreaseA4()
            }
        },
        onTunerAlgorithmSelected = { algorithm -> viewModel?.updateTunerAlgorithm(algorithm) },
        onTunerAudioSourceSelected = { source -> viewModel?.updateTunerAudioSource(source) },
        onTunerAudioChannelSelected = { channel -> viewModel?.updateTunerAudioChannel(channel) },
        onSpectrumUpdate = { transform -> viewModel?.updateSpectrumSettings(transform) },
        onNoiseMeterUpdate = { transform -> viewModel?.updateNoiseMeterSettings(transform) },
        onCalibrateRequest = { calibrationGuideVisible = true },
        onResetNoiseCalibration = { viewModel?.resetNoiseMeterCalibration() },
        onResetRequest = { resetDialogVisible = true },
        modifier = modifier,
    )

    if (resetDialogVisible) {
        ResetConfirmationDialog(
            onConfirm = {
                resetDialogVisible = false
                viewModel?.resetA4ToDefault()
                viewModel?.resetTunerToDefaults()
                viewModel?.resetSpectrumToDefaults()
                viewModel?.resetGeneratorToDefaults()
                viewModel?.resetNoiseMeterToDefaults()
            },
            onDismiss = { resetDialogVisible = false },
        )
    }

    if (calibrationGuideVisible) {
        NoiseMeterCalibrationGuideDialog(
            onContinue = {
                calibrationGuideVisible = false
                calibrationOverlayVisible = true
            },
            onDismiss = { calibrationGuideVisible = false },
        )
    }

    if (calibrationOverlayVisible && calibrationViewModel != null) {
        NoiseMeterCalibrationOverlay(
            viewModel = calibrationViewModel,
            onClose = { calibrationOverlayVisible = false },
        )
    }
}

/**
 * Content of the settings screen rendered from its state: the `Tuner`,
 * `Spectrum` and `Noise` sections come first, then the labeled general
 * settings: language selector, note naming convention, the A4 reference
 * calibration and the per-tool microphone capture settings (audio source for
 * the tuner, spectrum and noise meter, channel selection for the tuner and
 * spectrum; the dynamic description is shown only under the first one), then
 * the reset
 * action and finally the About section with the application name, version,
 * copyright, license notice and website. When [initialSection] is not
 * [SettingsSection.General] the content scrolls so the matching section
 * title sits at the top of the viewport once the first layout has been
 * measured.
 *
 * @param state Current general settings state.
 * @param tunerSettings Current tuner settings.
 * @param spectrumSettings Current spectrum analyzer settings.
 * @param noiseMeterSettings Current sound level meter settings.
 * @param noiseMeterProcessedSource Whether the last noise meter capture
 * used the processed `MIC` source, shown next to the calibration info.
 * @param initialSection Section to scroll to when the screen opens.
 * @param onLanguageSelected Callback invoked when a language is tapped.
 * @param onNoteNamingSelected Callback invoked when a note naming
 * convention is tapped.
 * @param onA4Step Callback invoked with the A4 reference step: `+1` to
 * increase, `-1` to decrease.
 * @param onTunerAlgorithmSelected Callback invoked when the tuner pitch
 * detection algorithm is selected.
 * @param onTunerAudioSourceSelected Callback invoked when the tuner audio
 * source is selected.
 * @param onTunerAudioChannelSelected Callback invoked when the tuner input
 * channel mode is selected.
 * @param onSpectrumUpdate Callback applying a transformation to the
 * spectrum settings.
 * @param onNoiseMeterUpdate Callback applying a transformation to the sound
 * level meter settings.
 * @param onCalibrateRequest Callback invoked when the calibrate button is
 * tapped; the caller shows the mandatory guide dialog.
 * @param onResetNoiseCalibration Callback invoked when the calibration reset
 * button is tapped.
 * @param onResetRequest Callback invoked when the reset button is tapped.
 * @param modifier Modifier for the content root.
 */
@Composable
internal fun SettingsContent(
    state: SettingsUiState,
    tunerSettings: TunerSettings,
    spectrumSettings: SpectrumSettings,
    noiseMeterSettings: NoiseMeterSettings,
    noiseMeterProcessedSource: Boolean,
    initialSection: SettingsSection,
    onLanguageSelected: (AppLanguage) -> Unit,
    onNoteNamingSelected: (NoteNaming) -> Unit,
    onA4Step: (Int) -> Unit,
    onTunerAlgorithmSelected: (PitchAlgorithm) -> Unit,
    onTunerAudioSourceSelected: (AudioSourcePreference) -> Unit,
    onTunerAudioChannelSelected: (AudioChannelPreference) -> Unit,
    onSpectrumUpdate: ((SpectrumSettings) -> SpectrumSettings) -> Unit,
    onNoiseMeterUpdate: ((NoiseMeterSettings) -> NoiseMeterSettings) -> Unit,
    onCalibrateRequest: () -> Unit,
    onResetNoiseCalibration: () -> Unit,
    onResetRequest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()
    val sectionOffsets = remember { mutableStateMapOf<SettingsSection, Float>() }
    val topPaddingPx = with(LocalDensity.current) { 8.dp.toPx() }

    LaunchedEffect(initialSection) {
        when (initialSection) {
            SettingsSection.General -> scrollState.scrollTo(0)

            SettingsSection.Tuner, SettingsSection.Spectrum, SettingsSection.Noise -> {
                val targetOffset = snapshotFlow { sectionOffsets[initialSection] }
                    .filterNotNull()
                    .first()
                val target = (targetOffset - topPaddingPx).roundToInt().coerceAtLeast(0)
                // Start from the very top and animate down to the section so
                // the user sees that the settings screen has other items above.
                scrollState.scrollTo(0)
                scrollState.animateScrollTo(
                    value = target,
                    animationSpec = tween(durationMillis = ANCHOR_SCROLL_DURATION_MS, easing = FastOutSlowInEasing),
                )
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        TunerSettingsSection(
            settings = tunerSettings,
            onAlgorithmSelected = onTunerAlgorithmSelected,
            modifier = Modifier.onGloballyPositioned { coordinates ->
                sectionOffsets[SettingsSection.Tuner] = coordinates.positionInParent().y
            },
        )

        Spacer(Modifier.height(24.dp))

        SpectrumSettingsSection(
            settings = spectrumSettings,
            onUpdate = onSpectrumUpdate,
            modifier = Modifier.onGloballyPositioned { coordinates ->
                sectionOffsets[SettingsSection.Spectrum] = coordinates.positionInParent().y
            },
        )

        Spacer(Modifier.height(24.dp))

        NoiseMeterSettingsSection(
            settings = noiseMeterSettings,
            processedSource = noiseMeterProcessedSource,
            onCalibrate = onCalibrateRequest,
            onResetCalibration = onResetNoiseCalibration,
            modifier = Modifier.onGloballyPositioned { coordinates ->
                sectionOffsets[SettingsSection.Noise] = coordinates.positionInParent().y
            },
        )

        Spacer(Modifier.height(24.dp))

        SettingsSectionTitle(text = stringResource(Res.string.settings_section_general))
        Spacer(Modifier.height(8.dp))

        LanguageSelector(
            language = state.language,
            onLanguageSelected = onLanguageSelected,
        )

        NoteNamingSelector(
            noteNaming = state.noteNaming,
            onNoteNamingSelected = onNoteNamingSelected,
        )

        A4ReferenceRow(
            a4Reference = state.a4Reference,
            onStep = onA4Step,
            modifier = Modifier.padding(top = 12.dp),
        )

        AudioSourceSettingRow(
            label = stringResource(Res.string.audio_source_tuner),
            source = tunerSettings.audioSource,
            onSourceSelected = onTunerAudioSourceSelected,
            showDescription = true,
        )

        AudioChannelSettingRow(
            label = stringResource(Res.string.audio_channels_tuner),
            channel = tunerSettings.audioChannel,
            options = listOf(
                AudioChannelPreference.Sum,
                AudioChannelPreference.Left,
                AudioChannelPreference.Right,
            ),
            onChannelSelected = onTunerAudioChannelSelected,
        )

        AudioSourceSettingRow(
            label = stringResource(Res.string.audio_source_spectrum),
            source = spectrumSettings.audioSource,
            onSourceSelected = { value -> onSpectrumUpdate { it.copy(audioSource = value) } },
        )

        AudioChannelSettingRow(
            label = stringResource(Res.string.audio_channels_spectrum),
            channel = spectrumSettings.audioChannel,
            options = listOf(
                AudioChannelPreference.Sum,
                AudioChannelPreference.Left,
                AudioChannelPreference.Right,
            ),
            onChannelSelected = { value -> onSpectrumUpdate { it.copy(audioChannel = value) } },
        )

        AudioSourceSettingRow(
            label = stringResource(Res.string.audio_source_noise),
            source = noiseMeterSettings.audioSource,
            onSourceSelected = { value -> onNoiseMeterUpdate { it.copy(audioSource = value) } },
        )

        Spacer(Modifier.height(24.dp))

        ResetButton(onClick = onResetRequest)

        Spacer(Modifier.height(32.dp))

        AboutSection(version = state.version)
    }
}

/**
 * Language selector of the general settings section, placed before the
 * reset action: a row label matching the other general settings, followed by
 * a three-option selector with an underline on the active option, matching
 * the bottom navigation style.
 *
 * @param language Currently selected language.
 * @param onLanguageSelected Callback invoked when an option is tapped.
 */
@Composable
private fun LanguageSelector(language: AppLanguage, onLanguageSelected: (AppLanguage) -> Unit) {
    val sectionLabel = stringResource(Res.string.settings_language)
    Text(
        text = sectionLabel,
        color = White,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 12.dp),
    )
    Spacer(Modifier.height(4.dp))
    Row(Modifier.fillMaxWidth()) {
        LanguageOption(
            label = stringResource(Res.string.settings_language_system),
            selected = language == AppLanguage.System,
            modifier = Modifier.weight(1f),
            onClick = { onLanguageSelected(AppLanguage.System) },
        )
        LanguageOption(
            label = stringResource(Res.string.settings_language_english),
            selected = language == AppLanguage.English,
            modifier = Modifier.weight(1f),
            onClick = { onLanguageSelected(AppLanguage.English) },
        )
        LanguageOption(
            label = stringResource(Res.string.settings_language_russian),
            selected = language == AppLanguage.Russian,
            modifier = Modifier.weight(1f),
            onClick = { onLanguageSelected(AppLanguage.Russian) },
        )
    }
}

/**
 * A single option of the language selector.
 *
 * @param label Display label of the option.
 * @param selected Whether the option is active.
 * @param modifier Modifier for the option root.
 * @param onClick Callback invoked on tap.
 */
@Composable
private fun LanguageOption(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier = modifier
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = label,
            color = if (selected) White else Gray,
            style = MaterialTheme.typography.titleSmall,
        )
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier
                .width(36.dp)
                .height(2.dp)
                .background(if (selected) White else Color.Transparent),
        )
    }
}

/**
 * Note naming convention selector placed under the language selector:
 * letter notation (`C D E`) and solfeggio (`До Ре Ми` / `Do Re Mi`),
 * styled as a [SettingsOptionRow].
 *
 * @param noteNaming Currently selected naming convention.
 * @param onNoteNamingSelected Callback invoked when an option is tapped.
 */
@Composable
private fun NoteNamingSelector(noteNaming: NoteNaming, onNoteNamingSelected: (NoteNaming) -> Unit) {
    SettingsOptionRow(
        label = stringResource(Res.string.settings_note_names),
        options = listOf(
            NoteNaming.Letter to stringResource(Res.string.settings_note_names_letters),
            NoteNaming.Solfeggio to stringResource(Res.string.settings_note_names_solfeggio),
        ),
        selected = noteNaming,
        onSelect = onNoteNamingSelected,
    )
}

/**
 * Full-width reset action button using the shared framed button style.
 *
 * @param onClick Callback invoked on tap.
 */
@Composable
private fun ResetButton(onClick: () -> Unit) {
    TuneKitButton(
        label = stringResource(Res.string.settings_reset),
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * About section at the bottom of the settings screen: the application
 * name, the build version, the copyright and license notice and the
 * project website, centered as one block.
 *
 * @param version Version name reported by the platform build; the version
 * line is hidden when the value is empty.
 * @param modifier Modifier for the section root.
 */
@Composable
private fun AboutSection(version: String, modifier: Modifier = Modifier) {
    val appName = stringResource(Res.string.app_name)
    val copyright = stringResource(Res.string.app_copyright)
    val license = stringResource(Res.string.app_license)
    val site = stringResource(Res.string.app_site)
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = appName,
            color = White,
            style = MaterialTheme.typography.titleSmall,
        )
        if (version.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(Res.string.settings_version, version),
                color = Gray,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = copyright,
            color = Gray,
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = license,
            color = Gray,
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = site,
            color = Gray,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/**
 * Confirmation pop-up of the reset action: explains what is going to be
 * cleared and lets the user back out.
 *
 * @param onConfirm Invoked when the user confirms the reset.
 * @param onDismiss Invoked when the pop-up is dismissed.
 */
@Composable
private fun ResetConfirmationDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val title = stringResource(Res.string.settings_reset_title)
    val message = stringResource(Res.string.settings_reset_message)
    val confirmLabel = stringResource(Res.string.settings_reset_confirm)
    val cancelLabel = stringResource(Res.string.tuner_cancel)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmLabel)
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
 * Preview of the settings screen content.
 */
@Preview
@Composable
private fun SettingsContentPreview() {
    TuneKitTheme {
        SettingsContent(
            state = PreviewSettingsUiState,
            tunerSettings = TunerSettings(),
            spectrumSettings = SpectrumSettings(),
            noiseMeterSettings = NoiseMeterSettings(),
            noiseMeterProcessedSource = false,
            initialSection = SettingsSection.General,
            onLanguageSelected = {},
            onNoteNamingSelected = {},
            onA4Step = {},
            onTunerAlgorithmSelected = {},
            onTunerAudioSourceSelected = {},
            onTunerAudioChannelSelected = {},
            onSpectrumUpdate = {},
            onNoiseMeterUpdate = {},
            onCalibrateRequest = {},
            onResetNoiseCalibration = {},
            onResetRequest = {},
            modifier = Modifier.fillMaxSize(),
        )
    }
}
