package org.lisdev.tunekit.core.settings

import org.lisdev.tunekit.core.music.NoteNaming

/**
 * Language of the application interface selectable on the settings screen.
 *
 * The [tag] is the BCP 47 language tag persisted in the store; `null` means
 * "follow the system locale" and is the default of a fresh installation.
 *
 * @property tag BCP 47 tag of the language, `null` for [System].
 */
enum class AppLanguage(val tag: String?) {

    /** Follow the locale configured in the system settings. */
    System(tag = null),

    /** English interface. */
    English(tag = "en"),

    /** Russian interface. */
    Russian(tag = "ru"),
    ;

    companion object {

        /**
         * Resolves a persisted tag back to a supported language. An unknown
         * or missing tag falls back to [System], so a corrupted store or a
         * tag written by a future version never blocks the interface from
         * starting.
         *
         * @param tag Persisted BCP 47 tag, `null` when the user follows the
         * system locale.
         * @return Matching language or [System].
         */
        fun fromTag(tag: String?): AppLanguage = entries.firstOrNull { it.tag == tag } ?: System
    }
}

/**
 * Application-level settings that outlive the tools themselves.
 *
 * @property language Selected interface language.
 * @property noteNaming Convention of note names applied across the tuner,
 * spectrum analyzer and generator.
 * @property a4Reference Reference pitch of `A4` in hertz shared by the
 * tuner, the spectrum analyzer and the generator; calibrated in the general
 * section of the settings screen.
 */
data class AppSettings(
    val language: AppLanguage = AppLanguage.System,
    val noteNaming: NoteNaming = NoteNaming.Letter,
    val a4Reference: Float = A4Reference.DEFAULT_HZ,
) {

    /**
     * Increases the A4 reference by [A4Reference.STEP_HZ], clamped to the
     * supported range.
     */
    fun increaseA4(): AppSettings = copy(a4Reference = A4Reference.stepped(a4Reference, 1))

    /**
     * Decreases the A4 reference by [A4Reference.STEP_HZ], clamped to the
     * supported range.
     */
    fun decreaseA4(): AppSettings = copy(a4Reference = A4Reference.stepped(a4Reference, -1))
}

/**
 * Persistent storage of the application-level settings that outlive the
 * tools themselves.
 */
interface AppSettingsStore {

    /**
     * Reads the stored application settings.
     *
     * @return Stored settings; missing, unreadable or unknown values fall
     * back to defaults. Never throws: a broken settings file must not
     * prevent the application from starting.
     */
    suspend fun load(): AppSettings

    /**
     * Persists the application settings, replacing the previous values.
     *
     * @param settings Settings to persist.
     */
    suspend fun save(settings: AppSettings)
}

/**
 * Creates the platform store instance backing [AppSettingsStore].
 */
expect fun createAppSettingsStore(): AppSettingsStore
