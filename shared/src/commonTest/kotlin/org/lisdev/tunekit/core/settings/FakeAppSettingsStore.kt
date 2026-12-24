package org.lisdev.tunekit.core.settings

/**
 * In-memory [AppSettingsStore] for host tests: returns a configurable
 * settings snapshot, can fail the read on demand and records every save.
 */
internal class FakeAppSettingsStore(var loadResult: AppSettings = AppSettings()) : AppSettingsStore {

    /** Exception thrown by [load] when set. */
    var loadError: Exception? = null

    /** Snapshots passed to [save] in call order. */
    val saves = mutableListOf<AppSettings>()

    /** Number of calls to [load]. */
    var loadCalls = 0
        private set

    override suspend fun load(): AppSettings {
        loadCalls += 1
        loadError?.let { throw it }
        return loadResult
    }

    override suspend fun save(settings: AppSettings) {
        saves += settings
    }
}
