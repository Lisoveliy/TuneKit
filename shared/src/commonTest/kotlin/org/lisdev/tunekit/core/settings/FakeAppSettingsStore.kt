package org.lisdev.tunekit.core.settings

/**
 * In-memory [AppSettingsStore] for host tests: returns a configurable load
 * result and records every save.
 */
internal class FakeAppSettingsStore : AppSettingsStore {

    /** Result returned by [load]; defaults to loaded default settings. */
    var loadResult: AppSettingsLoadResult = AppSettingsLoadResult.Loaded(AppSettings())

    /** Snapshots passed to [save] in call order. */
    val saves = mutableListOf<AppSettings>()

    /** Number of calls to [load]. */
    var loadCalls = 0
        private set

    override suspend fun load(): AppSettingsLoadResult {
        loadCalls += 1
        return loadResult
    }

    override suspend fun save(settings: AppSettings) {
        saves += settings
    }
}
