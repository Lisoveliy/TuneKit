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
import org.lisdev.tunekit.core.music.NoteNaming

/**
 * Android implementation of [createAppSettingsStore]: an AndroidX DataStore
 * preferences file with the language tag and note naming convention. An
 * unreadable file, a corruption replaced by the corruption handler or an
 * unknown value all resolve to defaults; failed writes are logged and
 * dropped, so a broken settings file never prevents the application from
 * starting.
 *
 * The file is deliberately separate from the tuner DataStore: application
 * settings are written by the settings screen while the tuner state may still
 * be loading, and one file per owner keeps the AndroidX single-instance
 * contract trivial to hold.
 */
actual fun createAppSettingsStore(): AppSettingsStore = DataStoreAppSettingsStore()

/**
 * Process-wide DataStore instance shared by every [DataStoreAppSettingsStore].
 * AndroidX DataStore requires a single instance per file.
 */
private val appSettingsDataStore: DataStore<Preferences> by lazy {
    PreferenceDataStoreFactory.create(
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
        produceFile = { AppContextHolder.context.preferencesDataStoreFile(FILE_NAME) },
    )
}

/**
 * [AppSettingsStore] backed by the process-wide [appSettingsDataStore].
 */
private class DataStoreAppSettingsStore : AppSettingsStore {

    override suspend fun load(): AppSettings {
        val preferences = try {
            appSettingsDataStore.data.first()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "App settings read failed", e)
            return AppSettings()
        }
        return AppSettings(
            language = AppLanguage.fromTag(preferences[KEY_LANGUAGE]),
            noteNaming = NoteNaming.fromId(preferences[KEY_NOTE_NAMING]),
        )
    }

    override suspend fun save(settings: AppSettings) {
        try {
            appSettingsDataStore.edit { preferences ->
                preferences[KEY_LANGUAGE] = settings.language.tag.orEmpty()
                preferences[KEY_NOTE_NAMING] = settings.noteNaming.id
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "App settings write failed", e)
        }
    }
}

/** Log tag of the application settings diagnostics. */
private const val TAG = "AppSettings"

/** Name of the DataStore file of the application settings. */
private const val FILE_NAME = "app.preferences_pb"

/** Key of the language tag inside the preferences file. */
private val KEY_LANGUAGE = stringPreferencesKey("language")

/** Key of the note naming convention identifier inside the preferences file. */
private val KEY_NOTE_NAMING = stringPreferencesKey("note_naming")
