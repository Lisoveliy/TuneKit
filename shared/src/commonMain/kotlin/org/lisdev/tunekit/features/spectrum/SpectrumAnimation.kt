package org.lisdev.tunekit.features.spectrum

import org.lisdev.tunekit.core.dsp.PeakHoldSnapshot
import org.lisdev.tunekit.core.dsp.SPECTRUM_FLOOR_DB
import kotlin.math.min
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Immutable snapshot of the spectrum graph display at the moment it was
 * frozen by the Hold button. The waterfall map keeps using live frames.
 *
 * @property levelsDb Interpolated spectrum levels at the freeze moment.
 * @property peakFrequencyHz Displayed main peak frequency at the freeze moment.
 * @property peakLevelDb Displayed main peak level at the freeze moment.
 * @property peakHold Held-peak snapshot at the freeze moment, if peak hold is
 * enabled.
 * @property holdElapsedSeconds Local hold decay elapsed at the freeze moment.
 */
class FrozenSpectrumSnapshot(
    val levelsDb: FloatArray,
    val peakFrequencyHz: Float,
    val peakLevelDb: Float,
    val peakHold: PeakHoldSnapshot?,
    val holdElapsedSeconds: Double,
)

/**
 * Captures a homogeneous frozen graph snapshot from one real analysis frame,
 * so the frozen curve, peak marker and values all describe the same frame as
 * the newest waterfall row instead of an interpolated transition.
 *
 * @param fast Fast state of the frame to freeze.
 * @param holdElapsedSeconds Current local peak-hold elapsed time.
 * @return Frozen snapshot, or `null` when no frame has arrived yet.
 */
internal fun frozenSpectrumFromFrame(fast: SpectrumFastState, holdElapsedSeconds: Double): FrozenSpectrumSnapshot? {
    if (!fast.hasFrame) return null
    return FrozenSpectrumSnapshot(
        levelsDb = fast.levelsDb.copyOf(),
        peakFrequencyHz = fast.peakFrequencyHz,
        peakLevelDb = fast.peakLevelDb,
        peakHold = fast.peakHold,
        holdElapsedSeconds = holdElapsedSeconds,
    )
}

/**
 * Display-side interpolator between the two latest analysis frames.
 *
 * Analysis frames arrive much slower than the display refresh rate. The
 * holder keeps the previous and current frame snapshots and interpolates
 * their spectrum bins, main peak and waterfall scroll position by the
 * actual interval between frames, so the Canvas can redraw smoothly at the
 * display rate. It also keeps the latest peak-hold snapshot with its local
 * arrival time, letting the UI sample the post-hold decay without sharing
 * the ViewModel clock.
 *
 * The holder is intended to be owned and read on the UI thread only; it
 * performs no synchronization itself.
 */
internal class SpectrumAnimationHolder {

    private var hasFrame = false
    private var previousLevels: FloatArray? = null
    private var currentLevels: FloatArray = FloatArray(0)
    private var previousPeakFrequency = 0f
    private var currentPeakFrequency = 0f
    private var previousPeakLevel = SPECTRUM_FLOOR_DB
    private var currentPeakLevel = SPECTRUM_FLOOR_DB
    private var previousFrameTimestamp = 0.0
    private var currentFrameTimestamp = 0.0
    private var currentIntervalSeconds = 0.0
    private var transitionStart: TimeMark? = null
    private var transitionDurationSeconds = 0.0
    private var holdSnapshot: PeakHoldSnapshot? = null
    private var holdStart: TimeMark? = null
    private var holdAnimationEndSeconds = -1.0
    private var lastFrameIndex: Long = Long.MIN_VALUE

    /** Whether at least one frame has been received. */
    fun hasFrame(): Boolean = hasFrame

    /** Levels of the current frame. */
    fun currentLevels(): FloatArray = currentLevels

    /** Levels of the previous frame, or the current frame on the first one. */
    fun previousLevels(): FloatArray? = previousLevels

    /** Current peak-hold snapshot, if hold is enabled. */
    fun peakHoldSnapshot(): PeakHoldSnapshot? = holdSnapshot

    /** Current interval between frames in seconds. */
    fun currentIntervalSeconds(): Double = currentIntervalSeconds

    /** Timestamp of the current frame on the VM clock. */
    fun currentTimestampSeconds(): Double = currentFrameTimestamp

    /** Timestamp of the previous frame on the VM clock. */
    fun previousTimestampSeconds(): Double = previousFrameTimestamp

    /**
     * Feeds a new analysis frame snapshot. Must be called once per new
     * [SpectrumFastState.frameIndex]. Calls repeating the current frame index
     * (for example cursor-only state updates) do not restart the frame
     * transition or scroll clock; they only propagate a cleared or replaced
     * peak-hold snapshot.
     *
     * @param fast New fast state.
     */
    fun onNewFrame(fast: SpectrumFastState) {
        val mark = TimeSource.Monotonic.markNow()
        if (hasFrame && fast.frameIndex == lastFrameIndex) {
            val incomingHold = fast.peakHold
            if (incomingHold == null) {
                if (holdSnapshot != null) {
                    holdSnapshot = null
                    holdStart = null
                    holdAnimationEndSeconds = -1.0
                }
            } else if (incomingHold !== holdSnapshot) {
                holdSnapshot = incomingHold
                holdStart = mark
                holdAnimationEndSeconds = computeHoldAnimationEnd(incomingHold)
            }
            return
        }
        lastFrameIndex = fast.frameIndex
        if (!hasFrame || currentLevels.size != fast.levelsDb.size) {
            previousLevels = fast.levelsDb
            previousPeakFrequency = fast.peakFrequencyHz
            previousPeakLevel = fast.peakLevelDb
            previousFrameTimestamp = fast.timestampSeconds
        } else {
            previousLevels = currentLevels
            previousPeakFrequency = currentPeakFrequency
            previousPeakLevel = currentPeakLevel
            previousFrameTimestamp = currentFrameTimestamp
        }
        currentLevels = fast.levelsDb
        currentPeakFrequency = fast.peakFrequencyHz
        currentPeakLevel = fast.peakLevelDb
        currentFrameTimestamp = fast.timestampSeconds
        currentIntervalSeconds = fast.intervalSeconds.toDouble().let {
            if (it.isFinite() && it > 0.0) it else 0.0
        }
        transitionStart = mark
        transitionDurationSeconds = currentIntervalSeconds
        holdSnapshot = fast.peakHold
        holdStart = mark
        holdAnimationEndSeconds = computeHoldAnimationEnd(fast.peakHold)
        hasFrame = true
    }

    /** Clears the holder, e.g. after an FFT change reset. */
    fun clear() {
        hasFrame = false
        previousLevels = null
        currentLevels = FloatArray(0)
        previousPeakFrequency = 0f
        currentPeakFrequency = 0f
        previousPeakLevel = SPECTRUM_FLOOR_DB
        currentPeakLevel = SPECTRUM_FLOOR_DB
        previousFrameTimestamp = 0.0
        currentFrameTimestamp = 0.0
        currentIntervalSeconds = 0.0
        transitionStart = null
        transitionDurationSeconds = 0.0
        holdSnapshot = null
        holdStart = null
        holdAnimationEndSeconds = -1.0
        lastFrameIndex = Long.MIN_VALUE
    }

    /**
     * Returns the interpolation progress from the previous frame to the
     * current one, from 0 to 1.
     */
    fun interpolationAlpha(): Float {
        if (!hasFrame) return 1f
        if (transitionDurationSeconds <= 0.0) return 1f
        val mark = transitionStart ?: return 1f
        val elapsed = mark.elapsedNow().inWholeNanoseconds / NANOS_PER_SECOND
        return (elapsed / transitionDurationSeconds).toFloat().coerceIn(0f, 1f)
    }

    /** Interpolated main peak frequency in hertz. */
    fun displayPeakFrequency(alpha: Float): Float =
        previousPeakFrequency + (currentPeakFrequency - previousPeakFrequency) * alpha

    /** Interpolated main peak level in dBFS. */
    fun displayPeakLevel(alpha: Float): Float = previousPeakLevel + (currentPeakLevel - previousPeakLevel) * alpha

    /** Whether the frame-to-frame interpolation is still running. */
    fun isTransitionActive(): Boolean = hasFrame && transitionDurationSeconds > 0.0 && interpolationAlpha() < 1f

    /** Elapsed seconds since the latest frame snapshot arrived. */
    fun holdElapsedSeconds(): Double {
        val mark = holdStart ?: return 0.0
        return mark.elapsedNow().inWholeNanoseconds / NANOS_PER_SECOND
    }

    /** Whether the peak-hold decay still needs display redraws. */
    fun isHoldAnimationActive(): Boolean {
        if (holdSnapshot == null) return false
        if (holdAnimationEndSeconds <= 0.0) return false
        return holdElapsedSeconds() < holdAnimationEndSeconds
    }

    /**
     * Virtual display time on the VM frame clock: the latest frame timestamp
     * plus the elapsed time towards the next frame, clamped to the actual
     * frame interval. Gives the waterfall a fractional scroll offset between
     * rows.
     */
    fun displayNowSeconds(): Double {
        if (!hasFrame) return 0.0
        val mark = transitionStart ?: return currentFrameTimestamp
        val elapsed = mark.elapsedNow().inWholeNanoseconds / NANOS_PER_SECOND
        return currentFrameTimestamp + min(elapsed.coerceAtLeast(0.0), currentIntervalSeconds)
    }

    /**
     * Virtual display time for a scrolling history view lagging one frame
     * behind the analysis: when a new frame arrives it starts at the previous
     * frame timestamp and sweeps to the current timestamp over one frame
     * interval (clamped). The newest row or segment therefore enters from the
     * scrolling edge and is revealed progressively instead of leaving an
     * empty gap ahead of it that snaps shut on the next frame. Holds at the
     * current timestamp when no transition is active or the frame interval
     * exceeds [maxLagSeconds] (a stalled stream jumps straight to the newest
     * frame instead of stretching the lag).
     *
     * @param maxLagSeconds Largest frame interval that is still animated,
     * seconds.
     */
    fun displayLaggingNowSeconds(maxLagSeconds: Double): Double {
        if (!hasFrame) return 0.0
        val interval = currentIntervalSeconds
        if (interval <= 0.0 || interval > maxLagSeconds) return currentFrameTimestamp
        val mark = transitionStart ?: return currentFrameTimestamp
        val elapsed = mark.elapsedNow().inWholeNanoseconds / NANOS_PER_SECOND
        return currentFrameTimestamp - interval + elapsed.coerceIn(0.0, interval)
    }

    /** Computes when the slowest finite peak-hold decay reaches the floor. */
    private fun computeHoldAnimationEnd(snapshot: PeakHoldSnapshot?): Double {
        if (snapshot == null) return -1.0
        var maxEnd = -1.0
        val rate = snapshot.decayDbPerSecond
        for (bin in 0 until snapshot.binCount) {
            val peak = snapshot.peakDb[bin]
            if (!peak.isFinite() || peak <= snapshot.floorDb + 0.001f) continue
            val remaining = snapshot.holdRemainingSeconds[bin]
            if (!remaining.isFinite()) continue
            val end = remaining + (peak - snapshot.floorDb) / rate
            if (end > maxEnd) maxEnd = end
        }
        return maxEnd
    }

    private companion object {
        const val NANOS_PER_SECOND = 1_000_000_000.0
    }
}
