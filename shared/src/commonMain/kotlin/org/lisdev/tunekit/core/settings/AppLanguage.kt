package org.lisdev.tunekit.core.settings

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
    Russian(tag = "ru");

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
        fun fromTag(tag: String?): AppLanguage =
            entries.firstOrNull { it.tag == tag } ?: System
    }
}

/**
 * Persistent storage of the application-level settings that outlive the
 * tools themselves (currently only [AppLanguage]).
 */
interface AppSettingsStore {

    /**
     * Reads the stored language.
     *
     * @return Stored language, or [AppLanguage.System] when the store is
     * fresh, unreadable or contains an unknown tag. Never throws: a broken
     * settings file must not prevent the application from starting.
     */
    suspend fun load(): AppLanguage

    /**
     * Persists the selected language, replacing the previous value.
     *
     * @param language Language to persist.
     */
    suspend fun save(language: AppLanguage)
}

/**
 * Creates the platform store instance backing [AppSettingsStore].
 */
expect fun createAppSettingsStore(): AppSettingsStore
