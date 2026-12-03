package org.lisdev.tunekit.features.tuner

import org.lisdev.tunekit.core.music.Tuning
import org.lisdev.tunekit.core.settings.TunerLoadResult
import org.lisdev.tunekit.core.settings.TunerSettings
import org.lisdev.tunekit.core.settings.TunerStore

/**
 * In-memory [TunerStore] for host tests: returns a configurable load result
 * and records every saved snapshot.
 */
internal class FakeTunerStore(
    var loadResult: TunerLoadResult = TunerLoadResult.Empty,
) : TunerStore {

    /** One persisted snapshot passed to [save]. */
    data class Save(val settings: TunerSettings, val customTunings: List<Tuning>)

    /** Snapshots passed to [save] in call order. */
    val saves = mutableListOf<Save>()

    /** Number of calls to [load]. */
    var loadCalls = 0
        private set

    override suspend fun load(): TunerLoadResult {
        loadCalls += 1
        return loadResult
    }

    override suspend fun save(settings: TunerSettings, customTunings: List<Tuning>) {
        saves += Save(settings, customTunings)
    }
}
