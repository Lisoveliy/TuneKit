package org.lisdev.tunekit.features.spectrum

import org.lisdev.tunekit.core.settings.SpectrumLoadResult
import org.lisdev.tunekit.core.settings.SpectrumSettings
import org.lisdev.tunekit.core.settings.SpectrumStore

/**
 * In-memory [SpectrumStore] for host tests: returns a configurable load
 * result and records every saved snapshot.
 */
internal class FakeSpectrumStore(
    var loadResult: SpectrumLoadResult = SpectrumLoadResult.Empty,
) : SpectrumStore {

    /** Snapshots passed to [save] in call order. */
    val saves = mutableListOf<SpectrumSettings>()

    /** Number of calls to [load]. */
    var loadCalls = 0
        private set

    override suspend fun load(): SpectrumLoadResult {
        loadCalls += 1
        return loadResult
    }

    override suspend fun save(settings: SpectrumSettings) {
        saves += settings
    }
}
