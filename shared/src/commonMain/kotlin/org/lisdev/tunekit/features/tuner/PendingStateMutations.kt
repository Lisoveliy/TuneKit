package org.lisdev.tunekit.features.tuner

/**
 * Ordered queue of state mutations recorded while the persistent store is
 * still loading. Replaying the queue over the final snapshot preserves
 * every edit the user made before the initial load finished; nothing is
 * overwritten by the late-arriving persisted state.
 */
internal class PendingStateMutations<T> {

    private val mutations = mutableListOf<(T) -> T>()

    /** Whether any mutation has been recorded since the last [clear]. */
    val hasPending: Boolean
        get() = mutations.isNotEmpty()

    /**
     * Records a mutation for a later replay.
     *
     * @param mutation Transformation of the state.
     */
    fun record(mutation: (T) -> T) {
        mutations += mutation
    }

    /**
     * Applies all recorded mutations to [base] in the recording order.
     *
     * @param base State the mutations are applied on top of.
     * @return State after all the recorded mutations.
     */
    fun replay(base: T): T {
        var state = base
        for (mutation in mutations) {
            state = mutation(state)
        }
        return state
    }

    /** Drops all recorded mutations. */
    fun clear() {
        mutations.clear()
    }
}
