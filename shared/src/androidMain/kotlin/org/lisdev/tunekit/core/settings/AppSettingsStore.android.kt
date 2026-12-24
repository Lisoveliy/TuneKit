package org.lisdev.tunekit.core.settings

import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import org.lisdev.tunekit.AppContextHolder
import org.lisdev.tunekit.core.music.NoteNaming

/**
 * Android implementation of [createAppSettingsStore]: an AndroidX DataStore
 * preferences file with the language tag, note naming convention and A4
 * reference pitch. An unreadable file, a corruption replaced by the
 * corruption handler or an unknown value all resolve to defaults; failed
 * writes are logged and dropped, so a broken settings file never prevents
 * the application from starting.
 *
 * When the A4 key is missing (a store written before the reference moved to
 * the application settings), the value is migrated once from the legacy
 * `a4Reference` field of the tuner document and written back to this store.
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
        val a4Reference = preferences[KEY_A4_REFERENCE]?.let(A4Reference::sanitize)
            ?: migrateLegacyA4Reference()
        return AppSettings(
            language = AppLanguage.fromTag(preferences[KEY_LANGUAGE]),
            noteNaming = NoteNaming.fromId(preferences[KEY_NOTE_NAMING]),
            a4Reference = a4Reference,
        )
    }

    override suspend fun save(settings: AppSettings) {
        try {
            appSettingsDataStore.edit { preferences ->
                preferences[KEY_LANGUAGE] = settings.language.tag.orEmpty()
                preferences[KEY_NOTE_NAMING] = settings.noteNaming.id
                preferences[KEY_A4_REFERENCE] = A4Reference.sanitize(settings.a4Reference)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "App settings write failed", e)
        }
    }

    /**
     * Reads the A4 reference pitch left in the tuner document by an older
     * version and, when present, stores it in the application settings file
     * so the migration happens once. Falls back to
     * [A4Reference.DEFAULT_HZ] when there is nothing to migrate; a failed
     * migration write is logged and the value is still returned, so the user
     * keeps the calibrated reference for this session.
     */
    private suspend fun migrateLegacyA4Reference(): Float {
        val legacy = readLegacyTunerStateRaw()
            ?.let(TunerPersistedCodec::decodeLegacyA4Reference)
            ?: return A4Reference.DEFAULT_HZ
        try {
            appSettingsDataStore.edit { preferences ->
                if (KEY_A4_REFERENCE !in preferences) {
                    preferences[KEY_A4_REFERENCE] = legacy
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "A4 migration write failed", e)
        }
        return legacy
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

/** Key of the A4 reference pitch in hertz inside the preferences file. */
private val KEY_A4_REFERENCE = floatPreferencesKey("a4_reference")
