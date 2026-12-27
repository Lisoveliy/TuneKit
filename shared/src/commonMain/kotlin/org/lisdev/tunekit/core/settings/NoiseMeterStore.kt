package org.lisdev.tunekit.core.settings

/**
 * Result of reading the persistent sound level meter settings store.
 */
sealed interface NoiseMeterLoadResult {

    /**
     * The store was read successfully and contained decoded settings.
     *
     * @param settings Settings restored from the store.
     */
    data class Loaded(val settings: NoiseMeterSettings) : NoiseMeterLoadResult

    /**
     * The store was read successfully but contains no settings yet (a fresh
     * install); the caller keeps its defaults and may persist freely.
     */
    data object Empty : NoiseMeterLoadResult

    /**
     * The store read failed (an IO error or a corrupted document). The
     * caller must keep its defaults without ever persisting them over the
     * possibly intact stored data.
     */
    data object Error : NoiseMeterLoadResult
}

/**
 * Persistent storage of the sound level meter settings.
 *
 * Implementations serialize the whole settings snapshot as one document;
 * on Android the backend is an AndroidX DataStore preferences file separate
 * from the tuner, spectrum, generator and application settings stores.
 */
interface NoiseMeterStore {

    /**
     * Loads the persisted settings.
     *
     * @return [NoiseMeterLoadResult.Loaded] with the restored settings,
     * [NoiseMeterLoadResult.Empty] for a fresh store, or
     * [NoiseMeterLoadResult.Error] when the store could not be read or its
     * document is corrupted.
     */
    suspend fun load(): NoiseMeterLoadResult

    /**
     * Persists the given settings, replacing the previous document.
     *
     * @param settings Settings to persist.
     */
    suspend fun save(settings: NoiseMeterSettings)
}

/**
 * Creates the platform store instance backing [NoiseMeterStore].
 */
expect fun createNoiseMeterStore(): NoiseMeterStore
