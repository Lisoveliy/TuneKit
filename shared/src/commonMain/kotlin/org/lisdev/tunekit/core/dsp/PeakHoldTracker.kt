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
 * @param decayDbPerSecond Decay rate after the hold time, default 40 dB/s.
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
            val currentPeak = heldPeakDb[bin]
            val displayed = displayedAt(bin, timeSeconds)
            when {
                level > currentPeak || level > displayed -> {
                    heldPeakDb[bin] = level
                    decayStartSeconds[bin] = holdSeconds?.let { timeSeconds + it } ?: Double.POSITIVE_INFINITY
                }

                currentPeak > floorDb && level >= currentPeak - PEAK_REFRESH_TOLERANCE_DB -> {
                    // The signal is still at the held peak (within a small
                    // tolerance). Refresh the hold deadline without lowering
                    // the stored peak, so a steady tone never lets bins
                    // expire and restart at different phases.
                    decayStartSeconds[bin] = holdSeconds?.let { timeSeconds + it } ?: Double.POSITIVE_INFINITY
                }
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

    /**
     * Captures the current held peaks for display interpolation on another
     * thread.
     *
     * The snapshot stores the peak levels together with the remaining hold
     * time relative to [timeSeconds], so a consumer can sample the decayed
     * curve at any later local elapsed time with [PeakHoldSnapshot.levelAt]
     * without touching the tracker and without sharing its clock.
     *
     * @param timeSeconds Monotonic snapshot time in seconds.
     * @return Immutable copy of the held peaks at [timeSeconds].
     */
    fun snapshot(timeSeconds: Double): PeakHoldSnapshot {
        require(timeSeconds.isFinite()) { "Snapshot time must be finite: $timeSeconds" }
        val peaks = heldPeakDb.copyOf()
        val remaining = DoubleArray(binCount) { bin ->
            val start = decayStartSeconds[bin]
            if (start == Double.POSITIVE_INFINITY || start == Double.NEGATIVE_INFINITY) {
                start
            } else {
                start - timeSeconds
            }
        }
        return PeakHoldSnapshot(
            peakDb = peaks,
            holdRemainingSeconds = remaining,
            decayDbPerSecond = decayDbPerSecond,
            floorDb = floorDb,
        )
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
        const val DEFAULT_DECAY_DB_PER_SECOND = 40f

        /**
         * Tolerance within which an incoming level still counts as sitting
         * on the held peak and refreshes the hold deadline.
         */
        private const val PEAK_REFRESH_TOLERANCE_DB = 0.25f
    }
}

/**
 * Immutable snapshot of held peaks with hold deadlines relative to the
 * moment the snapshot was taken.
 *
 * @property peakDb Peak level per bin before decay, at snapshot time.
 * @property holdRemainingSeconds Time until the decay of each bin starts,
 * measured from the snapshot moment; positive infinity means infinite hold,
 * negative infinity means the bin was never set.
 * @property decayDbPerSecond Decay rate after the hold time.
 * @property floorDb Lower bound of the displayed level.
 */
class PeakHoldSnapshot(
    val peakDb: FloatArray,
    val holdRemainingSeconds: DoubleArray,
    val decayDbPerSecond: Float = PeakHoldTracker.DEFAULT_DECAY_DB_PER_SECOND,
    val floorDb: Float = SPECTRUM_FLOOR_DB,
) {

    init {
        require(peakDb.isNotEmpty()) { "Snapshot must have at least one bin" }
        require(peakDb.size == holdRemainingSeconds.size) {
            "Peak and hold arrays must have the same size"
        }
        require(decayDbPerSecond > 0f) { "Decay rate must be positive: $decayDbPerSecond" }
    }

    /** Number of bins in the snapshot. */
    val binCount: Int
        get() = peakDb.size

    /**
     * Held peak level of one bin at the given time elapsed since the
     * snapshot was taken.
     *
     * @param bin Bin index.
     * @param elapsedSeconds Non-negative elapsed time in seconds since the
     * snapshot.
     * @return Held level in dBFS.
     */
    fun levelAt(bin: Int, elapsedSeconds: Double): Float {
        require(bin in 0 until binCount) { "Bin out of range: $bin" }
        val peak = peakDb[bin]
        val remaining = holdRemainingSeconds[bin]
        if (remaining == Double.POSITIVE_INFINITY) return peak
        val clampedElapsed = if (elapsedSeconds > 0.0) elapsedSeconds else 0.0
        val decayElapsed = clampedElapsed - remaining
        if (!(decayElapsed > 0.0)) return peak
        if (!decayElapsed.isFinite()) return floorDb
        val decayed = (peak - decayDbPerSecond * decayElapsed).toFloat()
        return if (decayed < floorDb) floorDb else decayed
    }
}
