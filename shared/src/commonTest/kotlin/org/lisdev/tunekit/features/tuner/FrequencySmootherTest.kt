package org.lisdev.tunekit.features.tuner

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests for the pitch EMA with the octave guard ([FrequencySmoother]) fed
 * with synthetic frame sequences, where every tone change is a clean step
 * and the expected outcome of every frame is deterministic.
 */
class FrequencySmootherTest {

    private val smoother = FrequencySmoother(alpha = ALPHA)

    @Test
    fun firstFrameIsAcceptedAsIs() {
        assertEquals(440f, smoother.smooth(440f))
    }

    @Test
    fun nullFrameResetsSmoother() {
        smoother.smooth(440f)
        assertNull(smoother.smooth(null))
        assertEquals(880f, smoother.smooth(880f))
    }

    @Test
    fun smallStepIsMixedInGradually() {
        smoother.smooth(440f)
        val smoothed = smoother.smooth(441f)!!

        assertTrue(smoothed > 440f, "Expected a rise, got $smoothed")
        assertTrue(smoothed < 441f, "Expected a gradual mix, got $smoothed")
    }

    @Test
    fun singleOctaveOutlierIsFrozen() {
        smoother.smooth(440f)
        val frozen = smoother.smooth(880f)!!

        assertEquals(440f, frozen, "Single outlier must be frozen")
    }

    @Test
    fun sustainedOutliersReseedSmoother() {
        smoother.smooth(440f)
        smoother.smooth(880f) // First outlier: frozen.
        val reseeded = smoother.smooth(880f)!!

        assertEquals(880f, reseeded, "Second consecutive outlier must re-seed")
    }

    @Test
    fun singleOutlierRightAfterReseedIsFrozenAgain() {
        smoother.smooth(440f)
        smoother.smooth(880f) // First outlier: frozen.
        smoother.smooth(880f) // Re-seed at 880 Hz.

        // The guard must be re-armed by the re-seed: a lone 440 Hz frame
        // (an octave drop) is frozen out instead of being accepted.
        val frozen = smoother.smooth(440f)!!
        assertEquals(880f, frozen, "Single outlier after a re-seed must be frozen")

        // Only a second consecutive outlier re-seeds back to the old pitch.
        val reseeded = smoother.smooth(440f)!!
        assertEquals(440f, reseeded, "Second consecutive outlier must re-seed back")
    }

    @Test
    fun inRangeFramesAfterReseedReArmTheGuardToo() {
        smoother.smooth(440f)
        smoother.smooth(880f) // First outlier: frozen.
        smoother.smooth(880f) // Re-seed at 880 Hz.
        smoother.smooth(881f) // In-range: normal EMA.

        // The in-range frame reset the streak just like the re-seed does.
        val frozen = smoother.smooth(440f)!!
        assertTrue(abs(frozen - 880f) < 40f, "Single outlier must be frozen, got $frozen")
    }

    private companion object {
        /** EMA factor of the tested smoother. */
        const val ALPHA = 0.21f
    }
}
