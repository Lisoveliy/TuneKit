package org.lisdev.tunekit.core.dsp

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tests for the frame-wise automatic gain control on synthetic frames with
 * well-known levels.
 */
class AutomaticGainControlTest {

    private val control = AutomaticGainControl()

    @Test
    fun quietFramesRiseTowardsTargetLevel() {
        val frame = sine(QUIET_AMPLITUDE, FRAME_SIZE)
        repeat(FRAMES) { control.process(frame, FRAME_DURATION_SECONDS) }

        val processed = control.process(frame, FRAME_DURATION_SECONDS)
        val rms = rms(processed)
        assertEquals(AutomaticGainControl.TARGET_RMS, rms, TARGET_TOLERANCE)
    }

    @Test
    fun fadeInStartsImmediately() {
        val frame = sine(QUIET_AMPLITUDE, FRAME_SIZE)
        assertEquals(AutomaticGainControl.MINIMUM_GAIN, control.gain)

        val processed = control.process(frame, FRAME_DURATION_SECONDS)
        assertTrue(rms(processed) > rms(frame), "The first frame must already be scaled up")
        assertTrue(control.gain < AutomaticGainControl.MAXIMUM_GAIN)
    }

    @Test
    fun loudFramesKeepUnityGain() {
        val frame = sine(LOUD_AMPLITUDE, FRAME_SIZE)
        repeat(FRAMES) { control.process(frame, FRAME_DURATION_SECONDS) }

        assertEquals(AutomaticGainControl.MINIMUM_GAIN, control.gain)
    }

    @Test
    fun gainNeverExceedsMaximum() {
        val frame = sine(FAINT_AMPLITUDE, FRAME_SIZE)
        repeat(FRAMES) { control.process(frame, FRAME_DURATION_SECONDS) }

        assertTrue(control.gain <= AutomaticGainControl.MAXIMUM_GAIN + FLOAT_EPSILON)
    }

    @Test
    fun silenceDoesNotMoveTheGain() {
        val frame = sine(QUIET_AMPLITUDE, FRAME_SIZE)
        repeat(FRAMES) { control.process(frame, FRAME_DURATION_SECONDS) }
        val heldGain = control.gain

        val processed = control.process(FloatArray(FRAME_SIZE), FRAME_DURATION_SECONDS)
        assertEquals(heldGain, control.gain, "Silent frame must freeze the gain")
        assertTrue(processed.all { it == 0f }, "Silent frame must stay silent")
    }

    /** Root mean square of a frame. */
    private fun rms(samples: FloatArray): Float {
        var sum = 0.0
        for (sample in samples) {
            sum += sample.toDouble() * sample
        }
        return kotlin.math.sqrt(sum / samples.size).toFloat()
    }

    /** Sine frame of the given amplitude. */
    private fun sine(amplitude: Float, size: Int): FloatArray = FloatArray(size) { index ->
        (amplitude * sin(2.0 * PI * FREQUENCY_HZ * index / SAMPLE_RATE)).toFloat()
    }

    private companion object {
        /** Sample rate of the synthetic frames in hertz. */
        const val SAMPLE_RATE = 44_100

        /** Tone frequency of the synthetic frames in hertz. */
        const val FREQUENCY_HZ = 220f

        /** Frame size in samples. */
        const val FRAME_SIZE = 4410

        /** Frames processed before asserting steady-state behavior. */
        const val FRAMES = 200

        /** Duration of one analysis frame at the engine hop, seconds. */
        const val FRAME_DURATION_SECONDS = 1024f / SAMPLE_RATE

        /** RMS of a sine of [QUIET_AMPLITUDE], far below the AGC target. */
        const val QUIET_AMPLITUDE = 0.01f

        /** RMS far above the AGC target; the gain must stay at unity. */
        const val LOUD_AMPLITUDE = 0.5f

        /** RMS so low that the desired gain exceeds the maximum. */
        const val FAINT_AMPLITUDE = 0.0001f

        /** Accepted deviation of the settled RMS from the target. */
        const val TARGET_TOLERANCE = 0.02f

        /** Fuzz for float comparisons on the gain bounds. */
        const val FLOAT_EPSILON = 1e-4f
    }
}
