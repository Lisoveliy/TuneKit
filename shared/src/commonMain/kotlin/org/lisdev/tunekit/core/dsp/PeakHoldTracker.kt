package org.lisdev.tunekit.core.dsp

/**
 * Per-bin peak hold with a configurable hold time and linear decay.
 *
 * Every incoming frame compares its bin levels against the currently
 * displayed held peaks at the frame time. A bin whose new level is higher
 * updates its held peak and restarts the hold timer; otherwise the held peak
 * stays at its maximum for [holdSeconds] after the last update, then decays
 * at [decayDbPerSecond] down to [floorDb]. An infinite hold (`holdSeconds`
 * `null`) never decays until [reset] is called.
 *
 * The displayed level is computed analytically from the stored peak and the
 * hold deadline, so the UI can sample the decayed curve at any display frame
 * between analysis frames without mutating the tracker.
 *
 * @param binCount Number of spectrum bins.
 * @param holdSeconds Hold time after the last update in seconds; `null`
 * holds peaks until [reset].
 * @param decayDbPerSecond Decay rate after the hold time, default 20 dB/s.
 * @param floorDb Lower bound of the displayed level in dBFS.
 * @param ceilingDb Upper bound of the incoming levels in dBFS.
 */
class PeakHoldTracker(
    val binCount: Int,
    val holdSeconds: Float?,
    val decayDbPerSecond: Float = DEFAULT_DECAY_DB_PER_SECOND,
    private val floorDb: Float = SPECTRUM_FLOOR_DB,
    private val ceilingDb: Float = SPECTRUM_CEILING_DB,
) {

    init {
        require(binCount > 0) { "Bin count must be positive: $binCount" }
        require(holdSeconds == null || holdSeconds >= 0f) {
            "Hold time must be non-negative: $holdSeconds"
        }
        require(decayDbPerSecond > 0f) {
            "Decay rate must be positive: $decayDbPerSecond"
        }
        require(ceilingDb > floorDb) { "Ceiling must exceed floor" }
    }

    /** Peak level recorded per bin before decay. */
    private val heldPeakDb = FloatArray(binCount) { floorDb }

    /** Time at which the decay of the peak of each bin starts. */
    private val decayStartSeconds = DoubleArray(binCount) { Double.NEGATIVE_INFINITY }

    /**
     * Resets all held peaks to the floor so nothing is displayed until the
     * next frame arrives.
     */
    fun reset() {
        for (bin in 0 until binCount) {
            heldPeakDb[bin] = floorDb
            decayStartSeconds[bin] = Double.NEGATIVE_INFINITY
        }
    }

    /**
     * Feeds one spectrum frame and updates the held peaks.
     *
     * @param levelsDb Levels of the frame in dBFS, at least [binCount]
     * entries.
     * @param timeSeconds Monotonic frame time in seconds.
     */
    fun update(levelsDb: FloatArray, timeSeconds: Double) {
        require(levelsDb.size >= binCount) {
            "Frame has ${levelsDb.size} bins, expected $binCount"
        }
        require(timeSeconds.isFinite()) { "Frame time must be finite: $timeSeconds" }
        for (bin in 0 until binCount) {
            val level = levelsDb[bin].let { if (it.isFinite()) it else floorDb }
                .coerceIn(floorDb, ceilingDb)
            val displayed = displayedAt(bin, timeSeconds)
            if (level > displayed) {
                heldPeakDb[bin] = level
                decayStartSeconds[bin] = holdSeconds?.let { timeSeconds + it } ?: Double.POSITIVE_INFINITY
            }
        }
    }

    /**
     * Fills [outputDb] with the held peak levels at the given time,
     * applying the decay after each bin's hold deadline.
     *
     * @param timeSeconds Monotonic time in seconds, normally the current
     * display time.
     * @param outputDb Destination array of at least [binCount] entries.
     */
    fun sample(timeSeconds: Double, outputDb: FloatArray) {
        require(outputDb.size >= binCount) {
            "Output has ${outputDb.size} bins, expected $binCount"
        }
        for (bin in 0 until binCount) {
            outputDb[bin] = displayedAt(bin, timeSeconds)
        }
    }

    /**
     * Returns the held peak level of one bin at the given time.
     *
     * @param bin Bin index.
     * @param timeSeconds Monotonic time in seconds.
     */
    fun levelAt(bin: Int, timeSeconds: Double): Float {
        require(bin in 0 until binCount) { "Bin out of range: $bin" }
        return displayedAt(bin, timeSeconds)
    }

    /** Held peak after applying the decay up to [timeSeconds]. */
    private fun displayedAt(bin: Int, timeSeconds: Double): Float {
        val peak = heldPeakDb[bin]
        val decayStart = decayStartSeconds[bin]
        if (timeSeconds <= decayStart) return peak
        val elapsed = timeSeconds - decayStart
        if (!elapsed.isFinite()) return floorDb
        val decayed = (peak - decayDbPerSecond * elapsed).toFloat()
        return if (decayed < floorDb) floorDb else decayed
    }

    companion object {
        /** Default post-hold decay rate in dB per second. */
        const val DEFAULT_DECAY_DB_PER_SECOND = 20f
    }
}
