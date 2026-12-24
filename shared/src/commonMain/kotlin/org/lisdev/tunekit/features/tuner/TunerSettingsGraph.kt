package org.lisdev.tunekit.features.tuner

import org.lisdev.tunekit.core.settings.createTunerStore

/**
 * Process-wide holder of the tuner settings repository shared by the tuner
 * tool and the global settings reset.
 *
 * One repository backs the tuner ViewModel, the global settings reset and
 * the tuner settings section of the settings screen, so edits made in either
 * place are seen immediately by the other.
 */
internal object TunerSettingsGraph {

    /** Shared tuner settings repository, created lazily on first use. */
    val repository: TuningRepository by lazy {
        TuningRepository(store = createTunerStore())
    }
}
