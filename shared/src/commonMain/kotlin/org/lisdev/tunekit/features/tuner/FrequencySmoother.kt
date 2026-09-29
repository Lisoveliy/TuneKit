package org.lisdev.tunekit.features.tuner

import org.lisdev.tunekit.core.music.centsBetween
import kotlin.math.abs

/**
 * Exponential moving average over the raw pitch estimates with an octave
 * guard: a typical YIN octave error shows up as a sudden jump of about
 * `1200` cents in both directions, so a single outlier farther than
 * [octaveGuardCents] from the smoothed pitch is frozen out, and a sustained
 * jump (e.g. the player moved to another string) re-seeds the smoother
 * after [guardStreak] consecutive outliers. A re-seed resets the outlier
 * streak, so the octave protection is fully armed again right after the
 * jump and a single opposite outlier cannot slip through.
 *
 * The smoother is pure Kotlin: it neither touches the audio layer nor the
 * coroutines, so it is unit-testable with synthetic frame sequences.
 *
 * @param alpha Per-frame smoothing factor of the EMA.
 * @param octaveGuardCents Distance from the smoothed pitch in cents above
 * which a raw estimate is treated as an outlier.
 * @param guardStreak Consecutive outliers after which a new pitch wins.
 */
internal class FrequencySmoother(
    private val alpha: Float,
    private val octaveGuardCents: Float = 600f,
    private val guardStreak: Int = 2,
) {

    /** Smoothed estimate of the last non-silent frames. */
    private var smoothed: Float? = null

    /** Consecutive frames rejected by the octave guard. */
    private var outlierStreak = 0

    /** Whether the smoother currently holds a valid pitch estimate. */
    val hasPitch: Boolean get() = smoothed != null

    /**
     * Smoothes the given frame and returns the smoothed estimate; a `null`
     * frame (silence or unvoiced) resets the state, so a new tone always
     * starts from a fresh estimate instead of drifting from the old one.
     */
    fun smooth(measured: Float?): Float? {
        if (measured == null) {
            reset()
            return null
        }
        val previous = smoothed
        val result = when {
            previous == null -> measured
            abs(centsBetween(measured, previous)) > octaveGuardCents -> {
                outlierStreak += 1
                if (outlierStreak >= guardStreak) {
                    // Re-seed: the new pitch wins and the guard restarts
                    // from a clean streak, so the next single outlier in
                    // either direction is frozen out again.
                    outlierStreak = 0
                    measured
                } else {
                    previous
                }
            }

            else -> {
                outlierStreak = 0
                alpha * measured + (1f - alpha) * previous
            }
        }
        smoothed = result
        return result
    }

    /**
     * Clears the smoothed pitch and the outlier streak so the next frame is
     * accepted as-is.
     */
    fun reset() {
        smoothed = null
        outlierStreak = 0
    }
}
