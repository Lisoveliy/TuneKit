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
 * Android implementation of [createSpectrumStore]: an AndroidX DataStore
 * preferences file that keeps the whole spectrum settings state as one JSON
 * document. A successful read that finds nothing yields
 * [SpectrumLoadResult.Empty]; a failed read or a corrupted document yields
 * [SpectrumLoadResult.Error] so the caller never overwrites possibly intact
 * data. Failed writes resolve to a no-op, so the store never breaks the tool.
 */
actual fun createSpectrumStore(): SpectrumStore = DataStoreSpectrumStore()

/**
 * Process-wide DataStore instance shared by every [DataStoreSpectrumStore].
 * AndroidX DataStore requires a single instance per file: creating one per
 * store call breaks the contract (`IllegalStateException` on read/write)
 * and silently disables persistence for the rest of the process life. The
 * file is separate from the tuner and application settings stores, so each
 * owner keeps the single-instance contract trivial to hold.
 */
private val spectrumDataStore: DataStore<Preferences> by lazy {
    PreferenceDataStoreFactory.create(
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
        produceFile = { AppContextHolder.context.preferencesDataStoreFile(FILE_NAME) },
    )
}

/**
 * [SpectrumStore] backed by the process-wide [spectrumDataStore].
 */
private class DataStoreSpectrumStore : SpectrumStore {

    override suspend fun load(): SpectrumLoadResult {
        val raw = try {
            spectrumDataStore.data.first()[KEY_STATE]
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Spectrum store read failed", e)
            return SpectrumLoadResult.Error
        } ?: return SpectrumLoadResult.Empty
        val decoded = runCatching { SpectrumPersistedCodec.decode(raw) }.getOrNull()
        return if (decoded == null) {
            SpectrumLoadResult.Error
        } else {
            SpectrumLoadResult.Loaded(decoded)
        }
    }

    override suspend fun save(settings: SpectrumSettings) {
        val raw = SpectrumPersistedCodec.encode(settings)
        try {
            spectrumDataStore.edit { it[KEY_STATE] = raw }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Spectrum store write failed", e)
        }
    }
}

/** Log tag of the spectrum store diagnostics. */
private const val TAG = "SpectrumStore"

/** Name of the DataStore file of the spectrum analyzer. */
private const val FILE_NAME = "spectrum.preferences_pb"

/** Key of the JSON document inside the preferences file. */
private val KEY_STATE = stringPreferencesKey("spectrum_state")
