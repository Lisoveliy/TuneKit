package org.lisdev.tunekit.core.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import org.lisdev.tunekit.AppContextHolder
import org.lisdev.tunekit.core.music.Tuning

/**
 * Android implementation of [createTunerStore]: an AndroidX DataStore
 * preferences file that keeps the whole tuner state as one JSON document.
 * A successful read that finds nothing yields [TunerLoadResult.Empty]; a
 * failed read or a corrupted document yields [TunerLoadResult.Error] so
 * the caller never overwrites possibly intact data. Failed writes resolve
 * to a no-op, so the store never breaks the tool.
 */
actual fun createTunerStore(): TunerStore = DataStoreTunerStore()

/**
 * [TunerStore] backed by a [DataStore] preferences instance. The DataStore
 * is created lazily on the first read or write, so the application context
 * is only needed when the store is actually used.
 */
private class DataStoreTunerStore : TunerStore {

    private val dataStore: DataStore<Preferences> by lazy {
        PreferenceDataStoreFactory.create(
            produceFile = { AppContextHolder.context.preferencesDataStoreFile(FILE_NAME) },
        )
    }

    override suspend fun load(): TunerLoadResult {
        val raw = try {
            dataStore.data.first()[KEY_STATE]
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return TunerLoadResult.Error
        } ?: return TunerLoadResult.Empty
        val decoded = runCatching { TunerPersistedCodec.decode(raw) }.getOrNull()
        return if (decoded == null) {
            TunerLoadResult.Error
        } else {
            TunerLoadResult.Loaded(decoded)
        }
    }

    override suspend fun save(settings: TunerSettings, customTunings: List<Tuning>) {
        val raw = TunerPersistedCodec.encode(settings, customTunings)
        runCatching { dataStore.edit { it[KEY_STATE] = raw } }
    }
}

/** Name of the DataStore file of the tuner. */
private const val FILE_NAME = "tuner.preferences_pb"

/** Key of the JSON document inside the preferences file. */
private val KEY_STATE = stringPreferencesKey("tuner_state")