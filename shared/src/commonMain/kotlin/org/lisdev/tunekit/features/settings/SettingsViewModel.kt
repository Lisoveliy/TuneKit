package org.lisdev.tunekit.features.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.lisdev.tunekit.core.app.AppInfo
import org.lisdev.tunekit.core.audio.AudioChannelPreference
import org.lisdev.tunekit.core.audio.AudioSourcePreference
import org.lisdev.tunekit.core.dsp.PitchAlgorithm
import org.lisdev.tunekit.core.music.NoteNaming
import org.lisdev.tunekit.core.settings.A4Reference
import org.lisdev.tunekit.core.settings.AppLanguage
import org.lisdev.tunekit.core.settings.AppSettingsGraph
import org.lisdev.tunekit.core.settings.AppSettingsRepository
import org.lisdev.tunekit.core.settings.NoiseMeterSettings
import org.lisdev.tunekit.core.settings.SpectrumSettings
import org.lisdev.tunekit.core.settings.TunerSettings
import org.lisdev.tunekit.features.generator.GeneratorSettingsGraph
import org.lisdev.tunekit.features.generator.GeneratorSettingsRepository
import org.lisdev.tunekit.features.noisemeter.NoiseMeterCaptureStatus
import org.lisdev.tunekit.features.noisemeter.NoiseMeterSettingsGraph
import org.lisdev.tunekit.features.noisemeter.NoiseMeterSettingsRepository
import org.lisdev.tunekit.features.spectrum.SpectrumSettingsGraph
import org.lisdev.tunekit.features.spectrum.SpectrumSettingsRepository
import org.lisdev.tunekit.features.tuner.TunerSettingsGraph
import org.lisdev.tunekit.features.tuner.TuningRepository

/**
 * Immutable UI state of the settings screen exposed by [SettingsViewModel].
 *
 * @property loaded Whether the initial store read has finished; until then
 * the application shows no localized content, so the first frame is never
 * rendered in the wrong language.
 * @property language Currently selected application language.
 * @property noteNaming Convention of note names applied across the
 * application.
 * @property a4Reference Reference pitch of `A4` in hertz shared by the
 * tuner, the spectrum analyzer and the generator.
 * @property version Version name of the application reported by the
 * platform build; an empty value hides the version line of the About
 * section.
 */
data class SettingsUiState(
    val loaded: Boolean = false,
    val language: AppLanguage = AppLanguage.System,
    val noteNaming: NoteNaming = NoteNaming.Letter,
    val a4Reference: Float = A4Reference.DEFAULT_HZ,
    val version: String = "",
)

/**
 * ViewModel of the settings screen. Owns the application-level settings
 * (language, note naming convention and the A4 reference pitch) through the
 * shared [AppSettingsRepository]: restores them once at start and persists
 * every change, so edits are immediately seen by every tool screen. Exposes
 * the shared [SpectrumSettingsRepository] state and actions for the
 * `Spectrum` section and the shared tuner repository settings for the
 * `Tuner` section, so edits there are immediately seen by the tool screens
 * (the same repository instances back them). The build version of [AppInfo]
 * is captured once for the About section.
 *
 * @param appSettings Shared application settings repository.
 * @param spectrumRepository Shared spectrum settings repository.
 * @param tunerRepository Shared tuner settings repository.
 * @param generatorRepository Shared generator settings repository.
 * @param noiseMeterRepository Shared sound level meter settings repository.
 * @param externalScope Scope for background work; tests inject a test scope
 * so the ViewModel never touches `Dispatchers.Main`.
 */
class SettingsViewModel internal constructor(
    private val appSettings: AppSettingsRepository,
    private val spectrumRepository: SpectrumSettingsRepository,
    private val tunerRepository: TuningRepository,
    private val generatorRepository: GeneratorSettingsRepository,
    private val noiseMeterRepository: NoiseMeterSettingsRepository,
    private val externalScope: CoroutineScope? = null,
) : ViewModel() {

    /**
     * Public no-argument constructor used by the platform ViewModel
     * factory; the shared repositories are resolved from [AppSettingsGraph],
     * [SpectrumSettingsGraph], [TunerSettingsGraph],
     * [GeneratorSettingsGraph] and [NoiseMeterSettingsGraph].
     */
    constructor() : this(
        appSettings = AppSettingsGraph.repository,
        spectrumRepository = SpectrumSettingsGraph.repository,
        tunerRepository = TunerSettingsGraph.repository,
        generatorRepository = GeneratorSettingsGraph.repository,
        noiseMeterRepository = NoiseMeterSettingsGraph.repository,
    )

    /**
     * Scope of the background work. Tests supply an external scope so the
     * ViewModel never touches `Dispatchers.Main`; the app uses the regular
     * `viewModelScope`.
     */
    private val scope: CoroutineScope by lazy { externalScope ?: viewModelScope }

    private val _uiState = MutableStateFlow(SettingsUiState(version = AppInfo.versionName))

    /** Settings state of the screen; [SettingsUiState.loaded] flips to `true` after the store read. */
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    /** Shared spectrum analyzer settings shown in the `Spectrum` section. */
    val spectrumSettings: StateFlow<SpectrumSettings> = spectrumRepository.settings

    /** Shared tuner settings shown in the `Tuner` section. */
    val tunerSettings: StateFlow<TunerSettings> = tunerRepository.state
        .map { it.settings }
        .stateIn(scope, SharingStarted.Eagerly, TunerSettings())

    /** Shared sound level meter settings shown in the `Noise` section. */
    val noiseMeterSettings: StateFlow<NoiseMeterSettings> = noiseMeterRepository.settings

    /**
     * Whether the last sound level meter or calibration capture used the
     * processed `MIC` audio source; shown as a warning next to the
     * calibration info in the `Noise` section.
     */
    val noiseMeterProcessedSource: StateFlow<Boolean> = NoiseMeterCaptureStatus.processedSource

    init {
        loadAppSettings()
        scope.launch { spectrumRepository.load() }
        scope.launch { tunerRepository.load() }
        scope.launch { generatorRepository.load() }
        scope.launch { noiseMeterRepository.load() }
    }

    /**
     * Applies a transformation to the spectrum settings and persists them
     * through the shared repository.
     *
     * @param transform Transformation of the spectrum settings.
     */
    fun updateSpectrumSettings(transform: (SpectrumSettings) -> SpectrumSettings) {
        spectrumRepository.update(transform)
    }

    /** Restores the factory defaults of the spectrum analyzer. */
    fun resetSpectrumToDefaults() {
        spectrumRepository.resetToDefaults()
    }

    /**
     * Selects the pitch detection backend of the tuner and persists it
     * through the shared tuner repository.
     *
     * @param algorithm Selected pitch detection algorithm.
     */
    fun updateTunerAlgorithm(algorithm: PitchAlgorithm) {
        tunerRepository.updateSettings { it.copy(pitchAlgorithm = algorithm) }
    }

    /**
     * Selects the tuner microphone audio source and persists it through the
     * shared tuner repository.
     *
     * @param source Selected audio source preference.
     */
    fun updateTunerAudioSource(source: AudioSourcePreference) {
        tunerRepository.updateSettings { it.copy(audioSource = source) }
    }

    /**
     * Selects the tuner input channel mode and persists it through the shared
     * tuner repository.
     *
     * @param channel Selected channel mode.
     */
    fun updateTunerAudioChannel(channel: AudioChannelPreference) {
        tunerRepository.updateSettings { it.copy(audioChannel = channel) }
    }

    /** Restores the factory defaults of the tuner. */
    fun resetTunerToDefaults() {
        tunerRepository.resetToDefaults()
    }

    /** Restores the factory defaults of the frequency generator. */
    fun resetGeneratorToDefaults() {
        generatorRepository.resetToDefaults()
    }

    /**
     * Applies a transformation to the sound level meter settings and
     * persists them through the shared repository.
     *
     * @param transform Transformation of the noise meter settings.
     */
    fun updateNoiseMeterSettings(transform: (NoiseMeterSettings) -> NoiseMeterSettings) {
        noiseMeterRepository.update(transform)
    }

    /** Restores the factory defaults of the sound level meter, including calibration. */
    fun resetNoiseMeterToDefaults() {
        noiseMeterRepository.resetToDefaults()
    }

    /** Resets the sound level meter calibration to `K = 120 dB`, not calibrated. */
    fun resetNoiseMeterCalibration() {
        noiseMeterRepository.update {
            it.withCalibrationOffsetDb(NoiseMeterSettings.DEFAULT_CALIBRATION_OFFSET_DB)
                .copy(calibrated = false)
        }
    }

    override fun onCleared() {
        appSettings.flush()
        spectrumRepository.flush()
        tunerRepository.flush()
        generatorRepository.flush()
        noiseMeterRepository.flush()
        super.onCleared()
    }

    /**
     * Restores the stored application settings through the shared
     * repository and starts observing its state, so changes made by other
     * owners (for example a reset action) are reflected here too. A failed
     * read keeps the defaults and still marks the state as loaded, so the
     * application never waits forever for a broken store.
     */
    private fun loadAppSettings() {
        scope.launch {
            appSettings.load()
            _uiState.update {
                it.copy(
                    loaded = true,
                    language = appSettings.settings.value.language,
                    noteNaming = appSettings.settings.value.noteNaming,
                    a4Reference = appSettings.settings.value.a4Reference,
                )
            }
            appSettings.settings.collect { settings ->
                _uiState.update {
                    it.copy(
                        language = settings.language,
                        noteNaming = settings.noteNaming,
                        a4Reference = settings.a4Reference,
                    )
                }
            }
        }
    }

    /**
     * Selects the application language: updates the state immediately (the
     * UI restarts in the new language at once) and persists the choice.
     * The store swallows its own write failures, so the selection is never
     * rejected on screen.
     *
     * @param language Language to apply.
     */
    fun setLanguage(language: AppLanguage) {
        _uiState.update { it.copy(loaded = true, language = language) }
        appSettings.update { it.copy(language = language) }
    }

    /**
     * Selects the note naming convention applied across the tuner, spectrum
     * analyzer and generator: updates the state immediately and persists the
     * choice together with the other application settings.
     *
     * @param noteNaming Naming convention to apply.
     */
    fun setNoteNaming(noteNaming: NoteNaming) {
        _uiState.update { it.copy(loaded = true, noteNaming = noteNaming) }
        appSettings.update { it.copy(noteNaming = noteNaming) }
    }

    /** Increases the A4 reference by one step. */
    fun increaseA4() {
        _uiState.update { it.copy(a4Reference = A4Reference.stepped(it.a4Reference, 1)) }
        appSettings.update { it.increaseA4() }
    }

    /** Decreases the A4 reference by one step. */
    fun decreaseA4() {
        _uiState.update { it.copy(a4Reference = A4Reference.stepped(it.a4Reference, -1)) }
        appSettings.update { it.decreaseA4() }
    }

    /**
     * Restores the A4 reference to the concert pitch. The language and the
     * note naming convention are kept unchanged.
     */
    fun resetA4ToDefault() {
        _uiState.update { it.copy(a4Reference = A4Reference.DEFAULT_HZ) }
        appSettings.resetA4ToDefault()
    }
}
