package org.lisdev.tunekit.features.noisemeter

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Tests for [NoiseGraphFrameClock]: the axis lags one frame behind the newest
 * timestamp and sweeps smoothly to it over the frame interval, ignoring
 * repeated timestamps and resetting cleanly on timeline jumps.
 */
class NoiseMeterGraphClockTest {

    private var nowNanos = 0L
    private val clock = NoiseGraphFrameClock { nowNanos }

    @Test
    fun axisSweepsFromPreviousToCurrentTimestampOverOneInterval() {
        clock.onNewFrame(0.05)
        assertEquals(0.05, clock.displayAxisSeconds(), 1e-9)

        nowNanos = 1_000_000_000L
        clock.onNewFrame(0.10)
        // A new point starts outside the right edge; the axis begins at the
        // previous frame timestamp.
        assertEquals(0.05, clock.displayAxisSeconds(), 1e-9)

        nowNanos += 25_000_000L
        assertEquals(0.075, clock.displayAxisSeconds(), 1e-9)

        nowNanos += 25_000_000L
        assertEquals(0.10, clock.displayAxisSeconds(), 1e-9)

        // Without a new frame the axis holds at the newest timestamp.
        nowNanos += 200_000_000L
        assertEquals(0.10, clock.displayAxisSeconds(), 1e-9)
    }

    @Test
    fun consecutiveFramesJoinWithoutJump() {
        clock.onNewFrame(0.10)
        nowNanos = 100_000_000L
        clock.onNewFrame(0.15)
        nowNanos += 50_000_000L
        assertEquals(0.15, clock.displayAxisSeconds(), 1e-9)

        // The next frame starts exactly where the previous sweep ended.
        clock.onNewFrame(0.20)
        assertEquals(0.15, clock.displayAxisSeconds(), 1e-9)
        nowNanos += 25_000_000L
        assertEquals(0.175, clock.displayAxisSeconds(), 1e-9)
    }

    @Test
    fun repeatedTimestampDoesNotRestartSweep() {
        clock.onNewFrame(0.05)
        clock.onNewFrame(0.10)
        nowNanos += 25_000_000L
        assertEquals(0.075, clock.displayAxisSeconds(), 1e-9)

        // A recomposition with the same frame timestamp must not reset the mark.
        clock.onNewFrame(0.10)
        nowNanos += 5_000_000L
        assertEquals(0.080, clock.displayAxisSeconds(), 1e-9)
    }

    @Test
    fun earlierTimestampResetsClock() {
        clock.onNewFrame(5.0)
        clock.onNewFrame(5.05)
        nowNanos += 50_000_000L
        assertEquals(5.05, clock.displayAxisSeconds(), 1e-9)

        // Weighting change or a new capture session restarts the timeline.
        clock.onNewFrame(0.058)
        assertEquals(0.058, clock.displayAxisSeconds(), 1e-9)
        nowNanos += 10_000_000L
        clock.onNewFrame(0.116)
        assertEquals(0.058, clock.displayAxisSeconds(), 1e-9)
        nowNanos += 29_000_000L
        assertEquals(0.087, clock.displayAxisSeconds(), 1e-9)
    }

    @Test
    fun largeGapJumpsToNewestTimestamp() {
        clock.onNewFrame(1.0)
        clock.onNewFrame(1.05)
        nowNanos += 50_000_000L
        assertEquals(1.05, clock.displayAxisSeconds(), 1e-9)

        clock.onNewFrame(5.0)
        assertEquals(5.0, clock.displayAxisSeconds(), 1e-9)
    }
}
