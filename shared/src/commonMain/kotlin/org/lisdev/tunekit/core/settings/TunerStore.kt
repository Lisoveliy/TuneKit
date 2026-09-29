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
 * Result of reading the persistent tuner store.
 */
sealed interface TunerLoadResult {

    /**
     * The store was read successfully and contained a decoded state.
     *
     * @param state State restored from the store.
     */
    data class Loaded(val state: PersistedTunerState) : TunerLoadResult

    /**
     * The store was read successfully but contains no state yet (a fresh
     * install); the caller keeps its defaults and may persist freely.
     */
    data object Empty : TunerLoadResult

    /**
     * The store read failed (an IO error or a corrupted document). The
     * caller must keep its defaults without ever persisting them over the
     * possibly intact stored data.
     */
    data object Error : TunerLoadResult
}

/**
 * Persistent storage of the tuner settings and user-defined tunings.
 * Implementations serialize the whole state as one document; on Android
 * the backend is an AndroidX DataStore preferences file.
 */
interface TunerStore {

    /**
     * Loads the persisted state.
     *
     * @return [TunerLoadResult.Loaded] with the restored state,
     * [TunerLoadResult.Empty] for a fresh store, or
     * [TunerLoadResult.Error] when the store could not be read; on
     * [TunerLoadResult.Error] the caller must never overwrite the stored
     * document with its defaults.
     */
    suspend fun load(): TunerLoadResult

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
