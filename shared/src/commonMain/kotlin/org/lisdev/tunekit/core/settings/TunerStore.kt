package org.lisdev.tunekit.core.settings

import org.lisdev.tunekit.core.music.Tuning

/**
 * Domain snapshot loaded from the tuner store: sanitized settings plus
 * user-defined tunings in display order (presets are not persisted).
 *
 * @property settings Settings restored from the store.
 * @property customTunings User-defined tunings restored from the store.
 */
data class PersistedTunerState(
    val settings: TunerSettings,
    val customTunings: List<Tuning>,
)

/**
 * Persistent storage of the tuner settings and user-defined tunings.
 * Implementations serialize the whole state as one document; on Android
 * the backend is an AndroidX DataStore preferences file.
 */
interface TunerStore {

    /**
     * Loads the persisted state.
     *
     * @return Restored state or `null` when the store is empty, unreadable
     * or corrupted, in which case the caller keeps its defaults.
     */
    suspend fun load(): PersistedTunerState?

    /**
     * Persists the given state, replacing the previous document.
     *
     * @param settings Settings to persist.
     * @param customTunings User-defined tunings to persist in display order.
     */
    suspend fun save(settings: TunerSettings, customTunings: List<Tuning>)
}

/**
 * Creates the platform store instance backing [TunerStore].
 */
expect fun createTunerStore(): TunerStore