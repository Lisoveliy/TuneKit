package org.lisdev.tunekit.features.noisemeter

import org.lisdev.tunekit.core.settings.NoiseMeterLoadResult
import org.lisdev.tunekit.core.settings.NoiseMeterSettings
import org.lisdev.tunekit.core.settings.NoiseMeterStore

/**
 * In-memory [NoiseMeterStore] for host tests: returns a configurable load
 * result and records every saved snapshot.
 */
internal class FakeNoiseMeterStore(var loadResult: NoiseMeterLoadResult = NoiseMeterLoadResult.Empty) :
    NoiseMeterStore {

    /** Snapshots passed to [save] in call order. */
    val saves = mutableListOf<NoiseMeterSettings>()

    /** Number of calls to [load]. */
    var loadCalls = 0
        private set

    override suspend fun load(): NoiseMeterLoadResult {
        loadCalls += 1
        return loadResult
    }

    override suspend fun save(settings: NoiseMeterSettings) {
        saves += settings
    }
}
