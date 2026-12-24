package org.lisdev.tunekit.features.tuner

import org.lisdev.tunekit.core.dsp.PitchAnalysis
import org.lisdev.tunekit.core.dsp.PitchCandidate
import org.lisdev.tunekit.core.dsp.PitchDetector
import org.lisdev.tunekit.core.dsp.YinPitchDetector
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
            val frequency = assertNotNull(frame.frequencyHz)
            assertEquals(440f, frequency, 440f * MAX_RELATIVE_ERROR)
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
        repeat(SILENCE_CHUNKS) { engine.process(FloatArray(CHUNK_SIZE)) }
        val newTone = engine.process(SineSource(880f).chunk()).single().frequencyHz!!

        // After silence the smoother starts from a fresh estimate instead of
        // dragging the 880 Hz tone down towards the remembered 440 Hz.
        assertEquals(880f, newTone, 880f * MAX_RELATIVE_ERROR)
    }

    @Test
    fun briefLossHoldsLastPitchThenGoesSilent() {
        val engine = engine()
        val source = SineSource(440f)
        repeat(4) { engine.process(source.chunk()) }

        val firstHold = assertNotNull(engine.process(FloatArray(CHUNK_SIZE)).single().frequencyHz)
        val secondHold = assertNotNull(engine.process(FloatArray(CHUNK_SIZE)).single().frequencyHz)
        assertEquals(440f, firstHold, 440f * MAX_RELATIVE_ERROR)
        assertEquals(440f, secondHold, 440f * MAX_RELATIVE_ERROR)

        val tail = mutableListOf<PitchFrame>()
        repeat(SILENCE_CHUNKS) { tail += engine.process(FloatArray(CHUNK_SIZE)) }
        assertTrue(tail.last().frequencyHz == null, "Hold must expire into silence")
    }

    @Test
    fun oversizedChunkSlidesWindowByHop() {
        val engine = engine()
        val bigChunk = sine(440f, CHUNK_SIZE * 4)
        val frames = engine.process(bigChunk)

        // One analysis per hop: (4096 − 2048) / 1024 + 1 = 3 frames.
        assertEquals(3, frames.size)
    }

    @Test
    fun acquiresNewNoteThreeTimesHigher() {
        val engine = engine()
        val lower = SineSource(110f)
        repeat(5) { engine.process(lower.chunk()) }
        val higher = SineSource(330f)
        val frames = mutableListOf<PitchFrame>()
        repeat(6) { frames += engine.process(higher.chunk()) }
        val last = assertNotNull(frames.last().frequencyHz)
        assertEquals(330f, last, 330f * MAX_RELATIVE_ERROR)
    }

    @Test
    fun downwardPitchChangesAcquireWithoutHold() {
        for (factor in DOWNWARD_FACTORS) {
            val engine = engine()
            val high = SineSource(TRACKED_HIGH_HZ)
            repeat(5) { engine.process(high.chunk()) }
            val expected = TRACKED_HIGH_HZ * factor
            val low = SineSource(expected)
            val frames = mutableListOf<PitchFrame>()
            repeat(4) { frames += engine.process(low.chunk()) }
            val last = assertNotNull(frames.last().frequencyHz)
            assertEquals(expected, last, expected * MAX_RELATIVE_ERROR)
        }
    }

    @Test
    fun subIdleSubharmonicDoesNotReplaceTrackedPitch() {
        val engine = engine()
        val tone = SineSource(440f)
        repeat(5) { engine.process(tone.chunk()) }
        val subharmonic = SineSource(220f, amplitude = SUB_IDLE_HUM_AMPLITUDE)
        val frames = mutableListOf<PitchFrame>()
        repeat(15) { frames += engine.process(subharmonic.chunk()) }

        assertNull(frames.last().frequencyHz, "Sub-idle subharmonic must expire to silence")
        assertTrue(
            frames.none { frame -> frame.frequencyHz?.let { abs(it - 220f) < 1f } == true },
            "Engine acquired sub-idle subharmonic: $frames",
        )
    }

    @Test
    fun softToneAboveIdleGateIsAcquired() {
        val engine = engine()
        val source = SineSource(92.5f, amplitude = SOFT_TONE_AMPLITUDE)
        val frames = mutableListOf<PitchFrame>()
        repeat(6) { frames += engine.process(source.chunk()) }

        val frequency = assertNotNull(frames.last().frequencyHz)
        assertEquals(92.5f, frequency, 92.5f * MAX_RELATIVE_ERROR)
    }

    @Test
    fun tonalFloorBelowIdleGateDoesNotReplaceTrackedPitch() {
        val engine = engine()
        val tone = SineSource(440f)
        repeat(5) { engine.process(tone.chunk()) }
        val hum = SineSource(50f, amplitude = SUB_IDLE_HUM_AMPLITUDE)
        val frames = mutableListOf<PitchFrame>()
        repeat(15) { frames += engine.process(hum.chunk()) }

        assertNull(frames.last().frequencyHz, "Sub-idle tonal floor must expire to silence")
        assertTrue(
            frames.none { frame -> frame.frequencyHz?.let { abs(it - 50f) < 1f } == true },
            "Engine acquired sub-idle 50 Hz hum: $frames",
        )
    }

    @Test
    fun quietToneBelowIdleGateStaysSilent() {
        val engine = engine()
        val source = SineSource(440f, amplitude = QUIET_TAIL_AMPLITUDE)
        val frames = mutableListOf<PitchFrame>()
        repeat(6) { frames += engine.process(source.chunk()) }

        // RMS of the quiet sine (~0.0021) is above the tracking gate but
        // below the idle gate: with no note tracked yet the engine must not
        // open the analyzer on room-level signal.
        assertEquals(5, frames.size)
        for (frame in frames) {
            assertNull(frame.frequencyHz)
        }
    }

    @Test
    fun quietTailStaysTrackedAfterLoudTone() {
        val engine = engine()
        val source = SineSource(440f)
        repeat(4) { engine.process(source.chunk()) }

        source.amplitude = QUIET_TAIL_AMPLITUDE
        engine.process(source.chunk())
        val tail = assertNotNull(engine.process(source.chunk()).single().frequencyHz)

        // The full quiet window (~0.0021 RMS) sits below the idle gate but
        // above the tracking gate: the decaying note must keep tracking
        // instead of being cut off by the silence gate.
        assertEquals(440f, tail, 440f * MAX_RELATIVE_ERROR)
    }

    @Test
    fun lowQualityContinuationKeepsSustainAtLastStablePitch() {
        val results = buildList {
            repeat(2) { add(PitchAnalysis(primary = PitchCandidate(440f, quality = 0.98f))) }
            repeat(12) {
                add(
                    PitchAnalysis(
                        continuation = PitchCandidate(450f, quality = 0.80f),
                        expectedPitchPresent = true,
                    ),
                )
            }
        }
        val engine = TunerMeasurementEngine(
            detector = ScriptedPitchDetector(results),
            hop = HOP,
        )
        val signal = FloatArray(CHUNK_SIZE) { 0.1f }
        val frames = mutableListOf<PitchFrame>()
        repeat(24) { frames += engine.process(signal) }

        assertEquals(23, frames.size)
        assertEquals(440f, frames[0].frequencyHz)
        assertEquals(440f, frames[1].frequencyHz)
        // A continuation below the stable-quality bound must keep tracking at
        // the last stable pitch for its whole duration instead of expiring
        // through the short hold and cutting the sustain.
        for (index in 2..13) {
            assertEquals(440f, frames[index].frequencyHz, "Frame $index dropped: ${frames[index]}")
        }
        assertNull(frames.last().frequencyHz)
    }

    /** Detector returning pre-scripted analysis results in order. */
    private class ScriptedPitchDetector(
        private val results: List<PitchAnalysis>,
    ) : PitchDetector {

        override val windowSize: Int = WINDOW_SIZE

        private var nextIndex = 0

        override fun analyze(
            samples: FloatArray,
            sampleRate: Int,
            expectedFrequencyHz: Float?,
        ): PitchAnalysis = results.getOrElse(nextIndex++) { PitchAnalysis() }
    }

    /** Creates the engine with the compact window used by the tests. */
    private fun engine() = TunerMeasurementEngine(
        detector = YinPitchDetector(windowSize = WINDOW_SIZE),
        hop = HOP,
    )

    /**
     * Continuous pure sine fed to the engine chunk by chunk. The phase is
     * carried across the chunks, so the stream is a single uninterrupted
     * sine instead of concatenated phase-restarting pieces.
     */
    private class SineSource(
        private val frequencyHz: Float,
        var amplitude: Float = SINE_AMPLITUDE,
    ) {

        /** Absolute index of the next emitted sample. */
        private var nextSample = 0

        fun chunk(): FloatArray = FloatArray(CHUNK_SIZE) { index ->
            amplitude * sin(2.0 * PI * frequencyHz * (nextSample + index) / SAMPLE_RATE).toFloat()
        }.also { nextSample += CHUNK_SIZE }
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

        /**
         * Amplitude of the decaying tail: its RMS (~0.0021) is below the
         * idle silence gate (0.003) but above the tracking gate (0.0004).
         */
        const val QUIET_TAIL_AMPLITUDE = 0.003f

        /** Amplitude of the sub-idle hum; RMS is roughly 0.0021. */
        const val SUB_IDLE_HUM_AMPLITUDE = 0.003f

        /**
         * Amplitude of a soft plucked low string; its RMS (~0.0042) is
         * above the idle gate but well below normal loud notes.
         */
        const val SOFT_TONE_AMPLITUDE = 0.006f

        /** High note of the downward transition test in hertz. */
        const val TRACKED_HIGH_HZ = 880f

        /** Downward ratios that used to be rejected through the hold. */
        val DOWNWARD_FACTORS = floatArrayOf(0.5f, 1f / 3f, 0.25f)

        /** Enough silent chunks to expire the hold and reset the smoothing. */
        const val SILENCE_CHUNKS = 10

        /** Maximum accepted relative error of a tracked pitch. */
        const val MAX_RELATIVE_ERROR = 0.001f
    }
}
