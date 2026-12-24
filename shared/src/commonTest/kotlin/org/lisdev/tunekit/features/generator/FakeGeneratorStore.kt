package org.lisdev.tunekit.features.generator

import org.lisdev.tunekit.core.settings.GeneratorLoadResult
import org.lisdev.tunekit.core.settings.GeneratorSettings
import org.lisdev.tunekit.core.settings.GeneratorStore

/**
 * In-memory [GeneratorStore] for host tests: returns a configurable load
 * result and records every saved snapshot.
 */
internal class FakeGeneratorStore(
    var loadResult: GeneratorLoadResult = GeneratorLoadResult.Empty,
) : GeneratorStore {

    /** Snapshots passed to [save] in call order. */
    val saves = mutableListOf<GeneratorSettings>()

    /** Number of calls to [load]. */
    var loadCalls = 0
        private set

    override suspend fun load(): GeneratorLoadResult {
        loadCalls += 1
        return loadResult
    }

    override suspend fun save(settings: GeneratorSettings) {
        saves += settings
    }
}
