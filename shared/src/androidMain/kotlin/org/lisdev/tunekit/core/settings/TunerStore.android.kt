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
 * Process-wide DataStore instance shared by every [DataStoreTunerStore].
 * AndroidX DataStore requires a single instance per file: creating one per
 * store call breaks the contract (`IllegalStateException` on read/write)
 * and silently disables persistence for the rest of the process life. A
 * corrupted store file is replaced by an empty one through the corruption
 * handler, so a bad file never disables the persistence permanently. The
 * DataStore is created lazily on the first read or write, so the application
 * context is only needed when the store is actually used.
 */
private val tunerDataStore: DataStore<Preferences> by lazy {
    PreferenceDataStoreFactory.create(
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
        produceFile = { AppContextHolder.context.preferencesDataStoreFile(FILE_NAME) },
    )
}

/**
 * Raw tuner JSON document kept in [tunerDataStore], or `null` when nothing
 * is stored or the read fails. Used once by the application settings store
 * to migrate the legacy A4 reference pitch that older versions persisted
 * inside the tuner state.
 */
internal suspend fun readLegacyTunerStateRaw(): String? = try {
    tunerDataStore.data.first()[KEY_STATE]
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Log.w(TAG, "Tuner store legacy read failed", e)
    null
}

/**
 * [TunerStore] backed by the process-wide [tunerDataStore].
 */
private class DataStoreTunerStore : TunerStore {

    override suspend fun load(): TunerLoadResult {
        val raw = try {
            tunerDataStore.data.first()[KEY_STATE]
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Tuner store read failed", e)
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
        try {
            tunerDataStore.edit { it[KEY_STATE] = raw }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Tuner store write failed", e)
        }
    }
}

/** Log tag of the tuner store diagnostics. */
private const val TAG = "TunerStore"

/** Name of the DataStore file of the tuner. */
private const val FILE_NAME = "tuner.preferences_pb"

/** Key of the JSON document inside the preferences file. */
private val KEY_STATE = stringPreferencesKey("tuner_state")
