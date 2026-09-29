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
    fun faintDecayedTailKeepsTrackingBelowTheGate() {
        val engine = engine()
        val cutoff = CHUNK_SIZE * 3
        val source = SineSource(440f) { sample -> if (sample < cutoff) SINE_AMPLITUDE else TAIL_AMPLITUDE }
        val frames = mutableListOf<PitchFrame>()
        repeat(8) { frames += engine.process(source.chunk()) }

        // Six frames: the last two sit entirely in the faint tail, far below
        // the silence gate, yet the hold keeps them tracked instead of
        // tearing the smoothing apart.
        val tail = frames.takeLast(3)
        for (frame in tail) {
            val frequency = assertNotNull(frame.frequencyHz, "Faint tail frame must stay tracked")
            assertEquals(440f, frequency, 440f * TAIL_MAX_RELATIVE_ERROR)
        }
    }

    @Test
    fun faintTailEventuallyExpiresIntoSilence() {
        val engine = engine()
        val cutoff = CHUNK_SIZE * 3
        val source = SineSource(440f) { sample -> if (sample < cutoff) SINE_AMPLITUDE else TAIL_AMPLITUDE }
        val frames = mutableListOf<PitchFrame>()
        repeat(8) { frames += engine.process(source.chunk()) }
        val tail = mutableListOf<PitchFrame>()
        repeat(HOLD_BUDGET_CHECK) { tail += engine.process(source.chunk()) }

        // After the hold budget the faint frames must drop to silence even
        // though the sine is still analytically present: the hold is a
        // grace period, not a permanent amplifier of the gate floor.
        assertTrue(tail.drop(HEAD_HELD_FRAMES).any { it.frequencyHz == null })
    }

    @Test
    fun quietToneTracksOnAFreshEngine() {
        val engine = engine()
        val source = SineSource(440f) { QUIET_AMPLITUDE }
        repeat(3) { engine.process(source.chunk()) }
        val frame = engine.process(source.chunk()).single().frequencyHz

        // The tone sits between the fixed gate and the stretched gate of a
        // learned noise floor: on a fresh engine (floor unlearned) it must
        // be tracked, not gated.
        val frequency = assertNotNull(frame)
        assertEquals(440f, frequency, 440f * TAIL_MAX_RELATIVE_ERROR)
    }

    @Test
    fun learnedNoiseFloorGatesTheSameQuietToneOut() {
        val engine = engine()
        val noise = NoiseSource(AMBIENT_NOISE_AMPLITUDE)
        repeat(NOISE_LEARN_CHUNKS) { engine.process(noise.chunk()) }
        val source = SineSource(440f) { QUIET_AMPLITUDE }
        repeat(3) { engine.process(source.chunk()) }
        val frame = engine.process(source.chunk()).single().frequencyHz

        // The same quiet tone measured in a scene with a learned noise floor
        // must be gated: the floor stretched the gate above the tone level.
        assertNull(frame)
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
     * Continuous sine fed to the engine chunk by chunk. The phase is carried
     * across the chunks, so the stream is a single uninterrupted sine instead
     * of concatenated phase-restarting pieces; the amplitude may follow an
     * absolute-sample envelope (a decayed tail below the gate, for example).
     */
    private class SineSource(
        private val frequencyHz: Float,
        private val amplitude: (Int) -> Float = { SINE_AMPLITUDE },
    ) {

        /** Absolute index of the next emitted sample. */
        private var nextSample = 0

        fun chunk(): FloatArray = FloatArray(CHUNK_SIZE) { index ->
            val sample = nextSample + index
            amplitude(sample) * sin(2.0 * PI * frequencyHz * sample / SAMPLE_RATE).toFloat()
        }.also { nextSample += CHUNK_SIZE }
    }

    /** Seeded uniform noise fed to the engine, an ambient noise floor. */
    private class NoiseSource(private val amplitude: Float) {

        /** Deterministic realization shared by all frames. */
        private val random = kotlin.random.Random(AMBIENT_SEED)

        fun chunk(): FloatArray = FloatArray(CHUNK_SIZE) { (random.nextFloat() * 2f - 1f) * amplitude }
    }

    /** A pure sine of the given length in samples. */
    private fun sine(frequencyHz: Float, length: Int): FloatArray = FloatArray(length) { index ->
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

        /** Amplitude of the faint tail below the gate, ~0.0014 RMS. */
        const val TAIL_AMPLITUDE = 0.002f

        /** Quiet tone above the fixed gate, below the stretched one. */
        const val QUIET_AMPLITUDE = 0.0085f

        /** Amplitude of the uniform ambient noise, ~0.004 RMS. */
        const val AMBIENT_NOISE_AMPLITUDE = 0.00693f

        /** Chunks of ambient noise fed before testing the stretched gate. */
        const val NOISE_LEARN_CHUNKS = 60

        /** Seed of the ambient noise realization. */
        const val AMBIENT_SEED = 7

        /** Chunks processed while waiting for the hold budget to expire. */
        const val HOLD_BUDGET_CHECK = 16

        /** Leading held frames skipped before expecting a null frame. */
        const val HEAD_HELD_FRAMES = 5

        /** Maximum accepted relative error of a faint tracked pitch. */
        const val TAIL_MAX_RELATIVE_ERROR = 0.002f

        /** Maximum accepted relative error of a tracked pitch. */
        const val MAX_RELATIVE_ERROR = 0.001f
    }
}
