package org.lisdev.tunekit.features.tuner

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import org.lisdev.tunekit.core.settings.createTunerStore

/**
 * Process-wide holder of the tuner settings repository shared by the tuner
 * tools and the spectrum analyzer.
 *
 * One repository backs the tuner ViewModel, the global settings reset and
 * the live A4 reference observed by the spectrum analyzer, so an A4 change
 * made in the tuner is visible to the spectrum screen immediately without
 * waiting for the debounced DataStore write or re-entering the tab.
 */
internal object TunerSettingsGraph {

    /** Shared tuner settings repository, created lazily on first use. */
    val repository: TuningRepository by lazy {
        TuningRepository(store = createTunerStore())
    }

    /**
     * Returns a flow of the current A4 reference pitch that first ensures
     * the shared repository has started its initial load and then emits
     * every change made in the tuner.
     */
    fun observeA4Reference(): Flow<Float> = flow {
        repository.load()
        emitAll(
            repository.state
                .map { it.settings.a4Reference }
                .distinctUntilChanged(),
        )
    }
}
