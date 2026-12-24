package org.lisdev.tunekit.core.dsp

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Tests for [PeakHoldTracker].
 */
class PeakHoldTrackerTest {

    /** A peak holds for T seconds, then decays at 20 dB/s to the floor. */
    @Test
    fun holdsThenDecaysAtTwentyDbPerSecond() {
        val tracker = PeakHoldTracker(binCount = 2, holdSeconds = 5f)
        tracker.update(floatArrayOf(-20f, -40f), timeSeconds = 10.0)

        val output = FloatArray(2)
        tracker.sample(14.99, output)
        assertEquals(-20f, output[0], 0.01f)
        assertEquals(-40f, output[1], 0.01f)

        tracker.sample(16.0, output)
        assertEquals(-40f, output[0], 0.01f)
        assertEquals(-60f, output[1], 0.01f)

        tracker.sample(20.0, output)
        assertEquals(SPECTRUM_FLOOR_DB, output[0])
        assertEquals(SPECTRUM_FLOOR_DB, output[1])
    }

    /** Infinite hold never decays until reset. */
    @Test
    fun infiniteHoldNeverDecays() {
        val tracker = PeakHoldTracker(binCount = 1, holdSeconds = null)
        tracker.update(floatArrayOf(-10f), timeSeconds = 0.0)

        assertEquals(-10f, tracker.levelAt(0, 100_000.0), 1e-3f)

        tracker.update(floatArrayOf(-50f), timeSeconds = 100_001.0)
        assertEquals(-10f, tracker.levelAt(0, 100_001.0), 1e-3f)

        tracker.reset()
        assertEquals(SPECTRUM_FLOOR_DB, tracker.levelAt(0, 100_001.0))
    }

    /** A higher peak restarts the hold timer. */
    @Test
    fun higherPeakRestartsHold() {
        val tracker = PeakHoldTracker(binCount = 1, holdSeconds = 5f)
        tracker.update(floatArrayOf(-20f), timeSeconds = 0.0)
        tracker.sample(4.0, FloatArray(1))
        assertEquals(-20f, tracker.levelAt(0, 4.0), 0.01f)

        tracker.update(floatArrayOf(-10f), timeSeconds = 4.0)
        assertEquals(-10f, tracker.levelAt(0, 8.0), 0.01f)
        assertEquals(-30f, tracker.levelAt(0, 10.0), 0.01f)
    }

    /** After the decay a new peak above the decayed level takes over. */
    @Test
    fun decaysThenAcceptsNewPeak() {
        val tracker = PeakHoldTracker(binCount = 1, holdSeconds = 1f)
        tracker.update(floatArrayOf(-20f), timeSeconds = 0.0)

        tracker.update(floatArrayOf(-100f), timeSeconds = 2.5)
        assertEquals(-50f, tracker.levelAt(0, 2.5), 0.01f)

        tracker.update(floatArrayOf(-40f), timeSeconds = 2.5)
        assertEquals(-40f, tracker.levelAt(0, 2.5), 0.01f)
        assertEquals(-40f, tracker.levelAt(0, 3.5), 0.01f)
        assertEquals(-60f, tracker.levelAt(0, 4.5), 0.01f)
    }

    /** A steady level at the held peak refreshes the hold deadline. */
    @Test
    fun levelAtHeldPeakRefreshesHold() {
        val tracker = PeakHoldTracker(binCount = 1, holdSeconds = 1f)
        tracker.update(floatArrayOf(-20f), timeSeconds = 0.0)
        tracker.update(floatArrayOf(-20f), timeSeconds = 1.0)

        assertEquals(-20f, tracker.levelAt(0, 1.99), 0.01f)
        assertEquals(-20f, tracker.levelAt(0, 2.0), 0.01f)
        assertEquals(-30f, tracker.levelAt(0, 2.5), 0.01f)
        assertEquals(-40f, tracker.levelAt(0, 3.0), 0.01f)
    }

    /** Small fluctuations around the peak also keep the hold refreshed. */
    @Test
    fun nearPeakLevelRefreshesHoldWithoutLoweringPeak() {
        val tracker = PeakHoldTracker(binCount = 1, holdSeconds = 1f)
        tracker.update(floatArrayOf(-20f), timeSeconds = 0.0)
        tracker.update(floatArrayOf(-20.1f), timeSeconds = 1.0)

        assertEquals(-20f, tracker.levelAt(0, 1.9), 0.01f)
        assertEquals(-20f, tracker.levelAt(0, 2.0), 0.01f)
        assertEquals(-22f, tracker.levelAt(0, 2.1), 0.01f)
    }

    /** Lower levels never lower a held peak. */
    @Test
    fun lowerLevelDoesNotLowerPeak() {
        val tracker = PeakHoldTracker(binCount = 1, holdSeconds = 5f)
        tracker.update(floatArrayOf(-15f), timeSeconds = 0.0)
        tracker.update(floatArrayOf(-80f), timeSeconds = 1.0)
        assertEquals(-15f, tracker.levelAt(0, 1.0), 0.01f)
    }

    /** Sampling writes every bin into the destination buffer. */
    @Test
    fun sampleFillsAllBins() {
        val tracker = PeakHoldTracker(binCount = 3, holdSeconds = 2f)
        tracker.update(floatArrayOf(-10f, -30f, -60f), timeSeconds = 0.0)
        val output = FloatArray(3)
        tracker.sample(1.0, output)
        assertEquals(-10f, output[0], 0.01f)
        assertEquals(-30f, output[1], 0.01f)
        assertEquals(-60f, output[2], 0.01f)
    }

    /** Smooth peak hold tracks each interpolated point from its own peak time. */
    @Test
    fun smoothTrackerStartsHoldWhenInterpolatedPointReachesItsPeak() {
        val tracker = SmoothPeakHoldTracker(
            fftSize = 1024,
            sampleRate = 44_100,
            holdSeconds = 1f,
        )
        val first = FloatArray(513) { SPECTRUM_FLOOR_DB }
        first[23] = -20f
        tracker.update(first, timeSeconds = 0.0)

        val second = FloatArray(513) { SPECTRUM_FLOOR_DB }
        second[23] = -80f
        second[24] = -20f
        tracker.update(second, timeSeconds = 0.5)

        // Halfway between source bins 23 and 24 on the effective 8192 grid.
        val midpoint = 23 * (SmoothPeakHoldTracker.SMOOTH_FFT_SIZE / 1024) + 4
        val snapshot = tracker.snapshot(timeSeconds = 0.5)

        assertEquals(-50f, snapshot.levelAt(midpoint, 0.0), 0.1f)
        assertEquals(-50f, snapshot.levelAt(midpoint, 0.69), 0.1f)
        assertEquals(-50f, snapshot.levelAt(midpoint, 1.0), 0.1f)
        assertEquals(-52f, snapshot.levelAt(midpoint, 1.1), 0.1f)
    }

    /** A snapshot keeps decaying correctly in the consumer's local time. */
    @Test
    fun snapshotSamplesDecayFromSnapshotMoment() {
        val tracker = PeakHoldTracker(binCount = 2, holdSeconds = 5f)
        tracker.update(floatArrayOf(-20f, -30f), timeSeconds = 10.0)

        val snapshot = tracker.snapshot(timeSeconds = 14.0)

        assertEquals(-20f, snapshot.levelAt(0, 0.0), 0.01f)
        assertEquals(-20f, snapshot.levelAt(0, 1.0), 0.01f)
        assertEquals(-40f, snapshot.levelAt(0, 2.0), 0.01f)
        assertEquals(SPECTRUM_FLOOR_DB, snapshot.levelAt(0, 20.0))
        assertEquals(-30f, snapshot.levelAt(1, 0.5), 0.01f)
        assertEquals(-40f, snapshot.levelAt(1, 1.5), 0.01f)
    }

    /** Infinite holds and never-set bins survive the snapshot unchanged. */
    @Test
    fun snapshotHandlesInfiniteHoldAndUnsetBins() {
        val infinite = PeakHoldTracker(binCount = 2, holdSeconds = null)
        // Bin 0 gets a real peak, bin 1 only ever sees the floor.
        infinite.update(floatArrayOf(-15f, SPECTRUM_FLOOR_DB), timeSeconds = 0.0)
        val snapshot = infinite.snapshot(timeSeconds = 5.0)
        assertEquals(-15f, snapshot.levelAt(0, 100_000.0), 0.01f)
        assertEquals(SPECTRUM_FLOOR_DB, snapshot.levelAt(1, 100_000.0))

        val fresh = PeakHoldTracker(binCount = 2, holdSeconds = 5f)
        val empty = fresh.snapshot(0.0)
        assertEquals(SPECTRUM_FLOOR_DB, empty.levelAt(0, 0.0))
        assertEquals(SPECTRUM_FLOOR_DB, empty.levelAt(1, 10.0))
    }
}
