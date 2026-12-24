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
 * Android implementation of [createGeneratorStore]: an AndroidX DataStore
 * preferences file that keeps the whole generator settings state as one JSON
 * document. A successful read that finds nothing yields
 * [GeneratorLoadResult.Empty]; a failed read or a corrupted document yields
 * [GeneratorLoadResult.Error] so the caller never overwrites possibly intact
 * data. Failed writes resolve to a no-op, so the store never breaks the tool.
 */
actual fun createGeneratorStore(): GeneratorStore = DataStoreGeneratorStore()

/**
 * Process-wide DataStore instance shared by every [DataStoreGeneratorStore].
 * AndroidX DataStore requires a single instance per file: creating one per
 * store call breaks the contract (`IllegalStateException` on read/write) and
 * silently disables persistence for the rest of the process life. The file is
 * separate from the tuner, spectrum and application settings stores, so each
 * owner keeps the single-instance contract trivial to hold.
 */
private val generatorDataStore: DataStore<Preferences> by lazy {
    PreferenceDataStoreFactory.create(
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
        produceFile = { AppContextHolder.context.preferencesDataStoreFile(FILE_NAME) },
    )
}

/**
 * [GeneratorStore] backed by the process-wide [generatorDataStore].
 */
private class DataStoreGeneratorStore : GeneratorStore {

    override suspend fun load(): GeneratorLoadResult {
        val raw = try {
            generatorDataStore.data.first()[KEY_STATE]
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Generator store read failed", e)
            return GeneratorLoadResult.Error
        } ?: return GeneratorLoadResult.Empty
        val decoded = runCatching { GeneratorPersistedCodec.decode(raw) }.getOrNull()
        return if (decoded == null) {
            GeneratorLoadResult.Error
        } else {
            GeneratorLoadResult.Loaded(decoded)
        }
    }

    override suspend fun save(settings: GeneratorSettings) {
        val raw = GeneratorPersistedCodec.encode(settings)
        try {
            generatorDataStore.edit { it[KEY_STATE] = raw }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Generator store write failed", e)
        }
    }
}

/** Log tag of the generator store diagnostics. */
private const val TAG = "GeneratorStore"

/** Name of the DataStore file of the frequency generator. */
private const val FILE_NAME = "generator.preferences_pb"

/** Key of the JSON document inside the preferences file. */
private val KEY_STATE = stringPreferencesKey("generator_state")
