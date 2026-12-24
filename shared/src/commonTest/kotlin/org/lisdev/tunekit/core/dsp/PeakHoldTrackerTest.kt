package org.lisdev.tunekit.core.dsp

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Tests for [PeakHoldTracker].
 */
class PeakHoldTrackerTest {

    /** A peak holds for T seconds, then decays at 40 dB/s to the floor. */
    @Test
    fun holdsThenDecaysAtFortyDbPerSecond() {
        val tracker = PeakHoldTracker(binCount = 2, holdSeconds = 5f)
        tracker.update(floatArrayOf(-20f, -40f), timeSeconds = 10.0)

        val output = FloatArray(2)
        tracker.sample(14.99, output)
        assertEquals(-20f, output[0], 0.01f)
        assertEquals(-40f, output[1], 0.01f)

        tracker.sample(16.0, output)
        assertEquals(-60f, output[0], 0.01f)
        assertEquals(-80f, output[1], 0.01f)

        tracker.sample(18.0, output)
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
        assertEquals(-50f, tracker.levelAt(0, 10.0), 0.01f)
    }

    /** After the decay a new peak above the decayed level takes over. */
    @Test
    fun decaysThenAcceptsNewPeak() {
        val tracker = PeakHoldTracker(binCount = 1, holdSeconds = 1f)
        tracker.update(floatArrayOf(-20f), timeSeconds = 0.0)

        tracker.update(floatArrayOf(-100f), timeSeconds = 2.5)
        assertEquals(-80f, tracker.levelAt(0, 2.5), 0.01f)

        tracker.update(floatArrayOf(-40f), timeSeconds = 2.5)
        assertEquals(-40f, tracker.levelAt(0, 2.5), 0.01f)
        assertEquals(-40f, tracker.levelAt(0, 3.5), 0.01f)
        assertEquals(-80f, tracker.levelAt(0, 4.5), 0.01f)
    }

    /** A steady level at the held peak refreshes the hold deadline. */
    @Test
    fun levelAtHeldPeakRefreshesHold() {
        val tracker = PeakHoldTracker(binCount = 1, holdSeconds = 1f)
        tracker.update(floatArrayOf(-20f), timeSeconds = 0.0)
        tracker.update(floatArrayOf(-20f), timeSeconds = 1.0)

        assertEquals(-20f, tracker.levelAt(0, 1.99), 0.01f)
        assertEquals(-20f, tracker.levelAt(0, 2.0), 0.01f)
        assertEquals(-40f, tracker.levelAt(0, 2.5), 0.01f)
        assertEquals(-60f, tracker.levelAt(0, 3.0), 0.01f)
    }

    /** Small fluctuations around the peak also keep the hold refreshed. */
    @Test
    fun nearPeakLevelRefreshesHoldWithoutLoweringPeak() {
        val tracker = PeakHoldTracker(binCount = 1, holdSeconds = 1f)
        tracker.update(floatArrayOf(-20f), timeSeconds = 0.0)
        tracker.update(floatArrayOf(-20.1f), timeSeconds = 1.0)

        assertEquals(-20f, tracker.levelAt(0, 1.9), 0.01f)
        assertEquals(-20f, tracker.levelAt(0, 2.0), 0.01f)
        assertEquals(-24f, tracker.levelAt(0, 2.1), 0.01f)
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

    /**
     * Peak hold lives on the real FFT bins without upsampling, so each bin
     * has its own peak time and the renderer interpolates between bins.
     */
    @Test
    fun smoothTrackerKeepsRealFftBinsAndTracksEachPeakTime() {
        val tracker = SmoothPeakHoldTracker(
            fftSize = 1024,
            sampleRate = 44_100,
            holdSeconds = 1f,
        )
        assertEquals(513, tracker.sourceBinCount)
        assertEquals(1024, tracker.effectiveFftSize)
        assertEquals(513, tracker.binCount)

        val first = FloatArray(513) { SPECTRUM_FLOOR_DB }
        first[23] = -20f
        tracker.update(first, timeSeconds = 0.0)

        val second = FloatArray(513) { SPECTRUM_FLOOR_DB }
        second[23] = -80f
        second[24] = -20f
        tracker.update(second, timeSeconds = 0.5)

        val snapshot = tracker.snapshot(timeSeconds = 0.5)
        // Bin 23 still holds its earlier peak until t = 1.0, then decays.
        assertEquals(-20f, snapshot.levelAt(23, 0.0), 0.01f)
        assertEquals(-20f, snapshot.levelAt(23, 0.5), 0.01f)
        assertEquals(-24f, snapshot.levelAt(23, 0.6), 0.01f)
        // Bin 24 reached its peak at t = 0.5 and holds until t = 1.5.
        assertEquals(-20f, snapshot.levelAt(24, 0.5), 0.01f)
        assertEquals(-20f, snapshot.levelAt(24, 1.0), 0.01f)
        assertEquals(-24f, snapshot.levelAt(24, 1.1), 0.01f)
        // Both bins decay at the same 40 dB/s rate once their hold expires.
        assertEquals(-28f, snapshot.levelAt(23, 0.7), 0.01f)
        assertEquals(-28f, snapshot.levelAt(24, 1.2), 0.01f)
    }

    /**
     * FFT windows larger than the control grid are max-pooled so the number
     * of independent hold timers stays bounded and narrow peaks survive.
     */
    @Test
    fun largeFftIsMaxPooledToControlGrid() {
        val tracker = SmoothPeakHoldTracker(
            fftSize = 8192,
            sampleRate = 44_100,
            holdSeconds = 1f,
        )
        assertEquals(4096, tracker.effectiveFftSize)
        assertEquals(2049, tracker.binCount)

        val levels = FloatArray(4097) { SPECTRUM_FLOOR_DB }
        // Narrow peak in an odd source bin (pooled together with bin 40).
        levels[41] = -15f
        tracker.update(levels, timeSeconds = 0.0)

        val snapshot = tracker.snapshot(timeSeconds = 0.0)
        assertEquals(-15f, snapshot.levelAt(20, 1.0), 0.01f)
        assertEquals(SPECTRUM_FLOOR_DB, snapshot.levelAt(21, 1.0), 0.01f)
    }

    /** A snapshot keeps decaying correctly in the consumer's local time. */
    @Test
    fun snapshotSamplesDecayFromSnapshotMoment() {
        val tracker = PeakHoldTracker(binCount = 2, holdSeconds = 5f)
        tracker.update(floatArrayOf(-20f, -30f), timeSeconds = 10.0)

        val snapshot = tracker.snapshot(timeSeconds = 14.0)

        assertEquals(-20f, snapshot.levelAt(0, 0.0), 0.01f)
        assertEquals(-20f, snapshot.levelAt(0, 1.0), 0.01f)
        assertEquals(-60f, snapshot.levelAt(0, 2.0), 0.01f)
        assertEquals(SPECTRUM_FLOOR_DB, snapshot.levelAt(0, 20.0))
        assertEquals(-30f, snapshot.levelAt(1, 0.5), 0.01f)
        assertEquals(-50f, snapshot.levelAt(1, 1.5), 0.01f)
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
