package org.lisdev.tunekit.features.tuner

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests for the streaming measurement pipeline of the tuner on synthetic
 * chunked signals with well-known ground truth. The engine is driven with
 * a compact test window (`2048` samples, hop `1024`) so every chunk after
 * the initial fill produces exactly one frame; the window is still large
 * enough for the parabolic YIN interpolation to stay inside `0.1%`. The
 * sine sources keep a continuous phase across the chunk boundaries.
 */
class TunerMeasurementEngineTest {

    @Test
    fun tracksPitchFromChunkedSine() {
        val engine = engine()
        val source = SineSource(440f)
        val frames = mutableListOf<PitchFrame>()
        repeat(6) { frames += engine.process(source.chunk()) }

        // The first two chunks only fill the window: five frames in total.
        assertEquals(5, frames.size)
        for (frame in frames) {
            assertNotNull(frame.frequencyHz)
            assertEquals(440f, frame.frequencyHz!!, 440f * MAX_RELATIVE_ERROR)
        }
    }

    @Test
    fun silenceProducesNullFrames() {
        val engine = engine()
        val frames = mutableListOf<PitchFrame>()
        repeat(4) { frames += engine.process(FloatArray(CHUNK_SIZE)) }

        assertEquals(3, frames.size)
        for (frame in frames) {
            assertNull(frame.frequencyHz)
        }
    }

    @Test
    fun smoothingApproachesSmallStepGradually() {
        val engine = engine()
        val source = SineSource(440f)
        repeat(3) { engine.process(source.chunk()) }
        val frame = engine.process(SineSource(466.16f).chunk()).single()
        val frequency = assertNotNull(frame.frequencyHz)

        // One frame after the +100 cent step the EMA must stay much closer
        // to the old pitch (α ≈ 0.21 at the 1024-sample hop) than to the new.
        assertTrue(frequency > 440f, "Expected rise, got $frequency")
        assertTrue(frequency < 452f, "Expected slow rise, got $frequency")
    }

    @Test
    fun singleOctaveOutlierIsFrozen() {
        val engine = engine()
        val steady = SineSource(440f)
        val jump = SineSource(880f)
        repeat(5) { engine.process(steady.chunk()) }
        // The first jump chunk lands in a window that still contains half
        // of the old tone and is smoothed normally; the second one is the
        // first full-880 window and must be frozen instead of mixed in.
        val mixed = engine.process(jump.chunk()).single().frequencyHz!!
        val frozen = engine.process(jump.chunk()).single().frequencyHz!!

        assertEquals(mixed, frozen)
        assertTrue(abs(frozen - 440f) < 0.5f, "Outlier dragged the pitch: $frozen")
    }

    @Test
    fun sustainedJumpReseedsSmoothing() {
        val engine = engine()
        val steady = SineSource(440f)
        val jump = SineSource(880f)
        repeat(5) { engine.process(steady.chunk()) }
        engine.process(jump.chunk()).single() // Transition window: mixed.
        engine.process(jump.chunk()).single() // First full-880 window: frozen.
        val reseeded = engine.process(jump.chunk()).single().frequencyHz!!

        assertEquals(880f, reseeded, 880f * MAX_RELATIVE_ERROR)
    }

    @Test
    fun silenceResetsSmoothing() {
        val engine = engine()
        val source = SineSource(440f)
        repeat(3) { engine.process(source.chunk()) }
        repeat(2) { engine.process(FloatArray(CHUNK_SIZE)) }
        val newTone = engine.process(SineSource(880f).chunk()).single().frequencyHz!!

        // After silence the smoother starts from a fresh estimate instead of
        // dragging the 880 Hz tone down towards the remembered 440 Hz.
        assertEquals(880f, newTone, 880f * MAX_RELATIVE_ERROR)
    }

    @Test
    fun oversizedChunkSlidesWindowByHop() {
        val engine = engine()
        val bigChunk = sine(440f, CHUNK_SIZE * 4)
        val frames = engine.process(bigChunk)

        // One analysis per hop: (4096 − 2048) / 1024 + 1 = 3 frames.
        assertEquals(3, frames.size)
    }

    /** Creates the engine with the compact window used by the tests. */
    private fun engine() = TunerMeasurementEngine(
        windowSize = WINDOW_SIZE,
        hop = HOP,
    )

    /**
     * Continuous pure sine fed to the engine chunk by chunk. The phase is
     * carried across the chunks, so the stream is a single uninterrupted
     * sine instead of concatenated phase-restarting pieces.
     */
    private class SineSource(private val frequencyHz: Float) {

        /** Absolute index of the next emitted sample. */
        private var nextSample = 0

        fun chunk(): FloatArray = FloatArray(CHUNK_SIZE) { index ->
            SINE_AMPLITUDE * sin(2.0 * PI * frequencyHz * (nextSample + index) / SAMPLE_RATE).toFloat()
        }.also { nextSample += CHUNK_SIZE }
    }

    /** A pure sine of the given length in samples. */
    private fun sine(frequencyHz: Float, length: Int): FloatArray =
        FloatArray(length) { index ->
            SINE_AMPLITUDE * sin(2.0 * PI * frequencyHz * index / SAMPLE_RATE).toFloat()
        }

    private companion object {
        /** Sample rate of the synthetic signals in hertz. */
        const val SAMPLE_RATE = 44_100

        /** Analysis window of the test engine in samples. */
        const val WINDOW_SIZE = 2048

        /** Sliding window hop of the test engine in samples. */
        const val HOP = 1024

        /** Frames per chunk fed to the engine. */
        const val CHUNK_SIZE = 1024

        /** Amplitude of the test sines, far above the silence gate. */
        const val SINE_AMPLITUDE = 0.5f

        /** Maximum accepted relative error of a tracked pitch. */
        const val MAX_RELATIVE_ERROR = 0.001f
    }
}