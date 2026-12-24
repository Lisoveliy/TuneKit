package org.lisdev.tunekit.core.settings

/**
 * Result of reading the persistent spectrum settings store.
 */
sealed interface SpectrumLoadResult {

    /**
     * The store was read successfully and contained decoded settings.
     *
     * @param settings Settings restored from the store.
     */
    data class Loaded(val settings: SpectrumSettings) : SpectrumLoadResult

    /**
     * The store was read successfully but contains no settings yet (a fresh
     * install); the caller keeps its defaults and may persist freely.
     */
    data object Empty : SpectrumLoadResult

    /**
     * The store read failed (an IO error or a corrupted document). The
     * caller must keep its defaults without ever persisting them over the
     * possibly intact stored data.
     */
    data object Error : SpectrumLoadResult
}

/**
 * Persistent storage of the spectrum analyzer settings.
 *
 * Implementations serialize the whole settings snapshot as one document;
 * on Android the backend is an AndroidX DataStore preferences file separate
 * from the tuner and application settings stores.
 */
interface SpectrumStore {

    /**
     * Loads the persisted settings.
     *
     * @return [SpectrumLoadResult.Loaded] with the restored settings,
     * [SpectrumLoadResult.Empty] for a fresh store, or
     * [SpectrumLoadResult.Error] when the store could not be read; on
     * [SpectrumLoadResult.Error] the caller must never overwrite the stored
     * document with its defaults.
     */
    suspend fun load(): SpectrumLoadResult

    /**
     * Persists the given settings, replacing the previous document.
     *
     * @param settings Settings to persist.
     */
    suspend fun save(settings: SpectrumSettings)
}

/**
 * Creates the platform store instance backing [SpectrumStore].
 */
expect fun createSpectrumStore(): SpectrumStore
