package org.lisdev.tunekit.features.tuner

import org.lisdev.tunekit.core.settings.TunerLoadResult

/**
 * Persistence gate of the tuner state holder.
 *
 * Saves are allowed only after a successful load: a failed read leaves the
 * gate closed forever, so the in-memory defaults can never overwrite a
 * possibly intact stored document. The gate also records whether the
 * initial load has finished, which lets the repository buffer user edits
 * made while the load is still in flight.
 */
internal class TunerPersistenceGate {

    /** Whether the initial store load has finished, with any outcome. */
    var loadComplete: Boolean = false
        private set

    /** Whether saves may be written to the store. */
    var canPersist: Boolean = false
        private set

    /** Whether a load has ever failed; makes the closure permanent. */
    private var failed = false

    /**
     * Applies the outcome of the initial load.
     *
     * @param result Result returned by the store; [TunerLoadResult.Error]
     * permanently closes the gate.
     */
    fun onLoadResult(result: TunerLoadResult) {
        loadComplete = true
        if (result == TunerLoadResult.Error) {
            failed = true
            canPersist = false
        } else if (!failed) {
            canPersist = true
        }
    }
}
