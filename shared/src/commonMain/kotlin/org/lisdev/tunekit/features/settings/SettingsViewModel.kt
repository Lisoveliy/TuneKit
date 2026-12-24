package org.lisdev.tunekit.features.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.lisdev.tunekit.core.app.AppInfo
import org.lisdev.tunekit.core.dsp.PitchAlgorithm
import org.lisdev.tunekit.core.music.NoteNaming
import org.lisdev.tunekit.core.settings.AppLanguage
import org.lisdev.tunekit.core.settings.AppSettings
import org.lisdev.tunekit.core.settings.AppSettingsStore
import org.lisdev.tunekit.core.settings.SpectrumSettings
import org.lisdev.tunekit.core.settings.TunerSettings
import org.lisdev.tunekit.core.settings.createAppSettingsStore
import org.lisdev.tunekit.features.generator.GeneratorSettingsGraph
import org.lisdev.tunekit.features.generator.GeneratorSettingsRepository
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
 * @property version Version name of the application reported by the
 * platform build; an empty value hides the version line of the About
 * section.
 */
data class SettingsUiState(
    val loaded: Boolean = false,
    val language: AppLanguage = AppLanguage.System,
    val noteNaming: NoteNaming = NoteNaming.Letter,
    val version: String = "",
)

/**
 * ViewModel of the settings screen. Owns the application-level settings
 * (language and note naming convention): restores them from the
 * [AppSettingsStore] once at start and persists every selection. Exposes the
 * shared [SpectrumSettingsRepository] state and actions for the `Spectrum`
 * section and the shared tuner repository settings for the `Tuner` section,
 * so edits there are immediately seen by the tool screens (the same
 * repository instances back them). The build version of [AppInfo] is
 * captured once for the About section.
 */
class SettingsViewModel internal constructor(
    private val store: AppSettingsStore,
    private val spectrumRepository: SpectrumSettingsRepository,
    private val tunerRepository: TuningRepository,
    private val generatorRepository: GeneratorSettingsRepository,
) : ViewModel() {

    /**
     * Public no-argument constructor used by the platform ViewModel
     * factory; the shared repositories are resolved from
     * [SpectrumSettingsGraph], [TunerSettingsGraph] and
     * [GeneratorSettingsGraph].
     */
    constructor() : this(
        store = createAppSettingsStore(),
        spectrumRepository = SpectrumSettingsGraph.repository,
        tunerRepository = TunerSettingsGraph.repository,
        generatorRepository = GeneratorSettingsGraph.repository,
    )

    private val _uiState = MutableStateFlow(SettingsUiState(version = AppInfo.versionName))

    /** Settings state of the screen; [SettingsUiState.loaded] flips to `true` after the store read. */
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    /** Shared spectrum analyzer settings shown in the `Spectrum` section. */
    val spectrumSettings: StateFlow<SpectrumSettings> = spectrumRepository.settings

    /** Shared tuner settings shown in the `Tuner` section. */
    val tunerSettings: StateFlow<TunerSettings> = tunerRepository.state
        .map { it.settings }
        .stateIn(viewModelScope, SharingStarted.Eagerly, TunerSettings())

    init {
        loadAppSettings()
        viewModelScope.launch { spectrumRepository.load() }
        viewModelScope.launch { tunerRepository.load() }
        viewModelScope.launch { generatorRepository.load() }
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

    /** Restores the factory defaults of the tuner. */
    fun resetTunerToDefaults() {
        tunerRepository.resetToDefaults()
    }

    /** Restores the factory defaults of the frequency generator. */
    fun resetGeneratorToDefaults() {
        generatorRepository.resetToDefaults()
    }

    override fun onCleared() {
        spectrumRepository.flush()
        tunerRepository.flush()
        generatorRepository.flush()
        super.onCleared()
    }

    /**
     * Restores the stored application settings. A failed read falls back to
     * defaults and still marks the state as loaded, so the application never
     * waits forever for a broken store.
     */
    private fun loadAppSettings() {
        viewModelScope.launch {
            val settings = try {
                store.load()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                AppSettings()
            }
            _uiState.update {
                it.copy(
                    loaded = true,
                    language = settings.language,
                    noteNaming = settings.noteNaming,
                )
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
        persist()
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
        persist()
    }

    /** Persists the current in-memory application settings. */
    private fun persist() {
        val state = _uiState.value
        val settings = AppSettings(language = state.language, noteNaming = state.noteNaming)
        viewModelScope.launch { store.save(settings) }
    }
}
