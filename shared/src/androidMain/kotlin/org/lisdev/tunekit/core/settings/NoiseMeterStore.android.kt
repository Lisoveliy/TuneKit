package org.lisdev.tunekit.core.settings

import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import org.lisdev.tunekit.AppContextHolder

/**
 * Android implementation of [createNoiseMeterStore]: an AndroidX DataStore
 * preferences file that keeps the whole sound level meter settings state as
 * one JSON document. A successful read that finds nothing yields
 * [NoiseMeterLoadResult.Empty]; a failed read or a corrupted document yields
 * [NoiseMeterLoadResult.Error] so the caller never overwrites possibly intact
 * data. Failed writes resolve to a no-op, so persistence failures never break
 * the tool.
 */
actual fun createNoiseMeterStore(): NoiseMeterStore = DataStoreNoiseMeterStore()

/**
 * Process-wide DataStore instance shared by every [DataStoreNoiseMeterStore].
 * AndroidX DataStore requires a single instance per file; the file is separate
 * from the tuner, spectrum, generator and application settings stores.
 */
private val noiseMeterDataStore: DataStore<Preferences> by lazy {
    PreferenceDataStoreFactory.create(
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
        produceFile = { AppContextHolder.context.preferencesDataStoreFile(FILE_NAME) },
    )
}

/**
 * [NoiseMeterStore] backed by the process-wide [noiseMeterDataStore].
 */
private class DataStoreNoiseMeterStore : NoiseMeterStore {

    override suspend fun load(): NoiseMeterLoadResult {
        val raw = try {
            noiseMeterDataStore.data.first()[KEY_STATE]
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Noise meter store read failed", e)
            return NoiseMeterLoadResult.Error
        } ?: return NoiseMeterLoadResult.Empty
        val decoded = runCatching { NoiseMeterPersistedCodec.decode(raw) }.getOrNull()
        return if (decoded == null) {
            NoiseMeterLoadResult.Error
        } else {
            NoiseMeterLoadResult.Loaded(decoded)
        }
    }

    override suspend fun save(settings: NoiseMeterSettings) {
        val raw = NoiseMeterPersistedCodec.encode(settings)
        try {
            noiseMeterDataStore.edit { it[KEY_STATE] = raw }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Noise meter store write failed", e)
        }
    }
}

/** Log tag of the noise meter store diagnostics. */
private const val TAG = "NoiseMeterStore"

/** Name of the DataStore file of the sound level meter. */
private const val FILE_NAME = "noisemeter.preferences_pb"

/** Key of the JSON document inside the preferences file. */
private val KEY_STATE = stringPreferencesKey("noisemeter_state")
