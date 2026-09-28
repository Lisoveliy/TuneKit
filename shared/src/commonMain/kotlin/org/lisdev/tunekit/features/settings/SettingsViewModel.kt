package org.lisdev.tunekit.features.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.lisdev.tunekit.core.app.AppInfo
import org.lisdev.tunekit.core.settings.AppLanguage
import org.lisdev.tunekit.core.settings.AppSettingsStore
import org.lisdev.tunekit.core.settings.createAppSettingsStore

/**
 * Immutable UI state of the settings screen exposed by [SettingsViewModel].
 *
 * @property loaded Whether the initial store read has finished; until then
 * the application shows no localized content, so the first frame is never
 * rendered in the wrong language.
 * @property language Currently selected application language.
 * @property version Version name of the application reported by the
 * platform build; an empty value hides the version line of the About
 * section.
 */
data class SettingsUiState(
    val loaded: Boolean = false,
    val language: AppLanguage = AppLanguage.System,
    val version: String = "",
)

/**
 * ViewModel of the settings screen. Owns the application-level language:
 * restores it from the [AppSettingsStore] once at start and persists every
 * selection. The build version of [AppInfo] is captured once for the About
 * section. The tuner state itself is not touched here — resetting it goes
 * through the tuner ViewModel, which owns the tuner store.
 */
class SettingsViewModel : ViewModel() {

    private val store: AppSettingsStore = createAppSettingsStore()

    private val _uiState = MutableStateFlow(SettingsUiState(version = AppInfo.versionName))

    /** Settings state of the screen; [SettingsUiState.loaded] flips to `true` after the store read. */
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        loadLanguage()
    }

    /**
     * Restores the stored language. A failed read falls back to
     * [AppLanguage.System] and still marks the state as loaded, so the
     * application never waits forever for a broken store.
     */
    private fun loadLanguage() {
        viewModelScope.launch {
            val language = try {
                store.load()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                AppLanguage.System
            }
            _uiState.update { it.copy(loaded = true, language = language) }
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
        viewModelScope.launch { store.save(language) }
    }
}
