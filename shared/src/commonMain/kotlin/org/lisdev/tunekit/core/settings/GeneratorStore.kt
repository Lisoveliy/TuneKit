package org.lisdev.tunekit.core.settings

/**
 * Result of reading the persistent generator settings store.
 */
sealed interface GeneratorLoadResult {

    /**
     * The store was read successfully and contained decoded settings.
     *
     * @param settings Settings restored from the store.
     */
    data class Loaded(val settings: GeneratorSettings) : GeneratorLoadResult

    /**
     * The store was read successfully but contains no settings yet (a fresh
     * install); the caller keeps its defaults and may persist freely.
     */
    data object Empty : GeneratorLoadResult

    /**
     * The store read failed (an IO error or a corrupted document). The
     * caller must keep its defaults without ever persisting them over the
     * possibly intact stored data.
     */
    data object Error : GeneratorLoadResult
}

/**
 * Persistent storage of the frequency generator settings.
 *
 * Implementations serialize the whole settings snapshot as one document; on
 * Android the backend is an AndroidX DataStore preferences file separate from
 * the tuner, spectrum and application settings stores.
 */
interface GeneratorStore {

    /**
     * Loads the persisted settings.
     *
     * @return [GeneratorLoadResult.Loaded] with the restored settings,
     * [GeneratorLoadResult.Empty] for a fresh store, or
     * [GeneratorLoadResult.Error] when the store could not be read; on
     * [GeneratorLoadResult.Error] the caller must never overwrite the stored
     * document with its defaults.
     */
    suspend fun load(): GeneratorLoadResult

    /**
     * Persists the given settings, replacing the previous document.
     *
     * @param settings Settings to persist.
     */
    suspend fun save(settings: GeneratorSettings)
}

/**
 * Creates the platform store instance backing [GeneratorStore].
 */
expect fun createGeneratorStore(): GeneratorStore
