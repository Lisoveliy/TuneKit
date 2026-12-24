package org.lisdev.tunekit.features.tuner

import org.lisdev.tunekit.core.dsp.FftPitchDetector
import org.lisdev.tunekit.core.dsp.PitchAlgorithm
import org.lisdev.tunekit.core.dsp.PitchDetector
import org.lisdev.tunekit.core.dsp.Yin
import org.lisdev.tunekit.core.dsp.YinPitchDetector
import org.lisdev.tunekit.testing.loadPcmFixture
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Regression tests on real microphone recordings of tuned instruments.
 *
 * The fixtures are silence-trimmed cycles from one 44.1 kHz mono 16-bit
 * capture on the device:
 * - `c1_*` — first cycle with shorter sustain
 * - `c2_*` — second cycle with longer sustain
 * - `*_e_standard` — guitar E Standard, strings 6 to 1: E2, A2, D3, G3, B3, E4
 * - `*_csharp_standard` — guitar C# Standard, strings 6 to 1: C#2, F#2, B2,
 *   E3, G#3, C#4
 * - `*_bass_standard` — bass E Standard, strings 4 to 1: E1, A1, D2, G2
 *   (`c2_bass_standard` contains three E1 attacks from the recording)
 *
 * Notes are separated by 0.25 s of silence; FFT ground truth for every note
 * is recorded in `session10_manifest.csv`.
 */
class RealRecordingTunerTest {

    @Test
    fun detectsShortEStandardCycle() {
        assertTuningDetected("c1_e_standard.pcm", E_STANDARD_NOTES)
    }

    @Test
    fun detectsShortCSharpStandardCycle() {
        assertTuningDetected("c1_csharp_standard.pcm", C_SHARP_STANDARD_NOTES)
    }

    @Test
    fun detectsShortBassStandardCycle() {
        assertTuningDetected("c1_bass_standard.pcm", BASS_STANDARD_NOTES)
    }

    @Test
    fun detectsLongEStandardCycle() {
        assertTuningDetected("c2_e_standard.pcm", E_STANDARD_NOTES)
    }

    @Test
    fun detectsLongCSharpStandardCycle() {
        assertTuningDetected("c2_csharp_standard.pcm", C_SHARP_STANDARD_NOTES)
    }

    @Test
    fun detectsLongBassStandardCycle() {
        assertTuningDetected("c2_bass_standard.pcm", BASS_STANDARD_NOTES)
    }

    @Test
    fun longEStandardDoesNotJumpOctaveUpOnDecayingG3() {
        assertOctaveJumpAbsent("c2_e_standard.pcm", G4_HZ)
    }

    @Test
    fun longCSharpStandardDoesNotJumpOctaveUpOnDecayingCSharp4() {
        assertOctaveJumpAbsent("c2_csharp_standard.pcm", C_SHARP5_HZ)
    }

    @Test
    fun fftDetectsAllNotesInRealRecordings() {
        assertTuningDetected("c1_e_standard.pcm", E_STANDARD_NOTES, PitchAlgorithm.Fft)
        assertTuningDetected("c1_csharp_standard.pcm", C_SHARP_STANDARD_NOTES, PitchAlgorithm.Fft)
        assertTuningDetected("c1_bass_standard.pcm", BASS_STANDARD_NOTES, PitchAlgorithm.Fft)
        assertTuningDetected("c2_e_standard.pcm", E_STANDARD_NOTES, PitchAlgorithm.Fft)
        assertTuningDetected("c2_csharp_standard.pcm", C_SHARP_STANDARD_NOTES, PitchAlgorithm.Fft)
        assertTuningDetected("c2_bass_standard.pcm", BASS_STANDARD_NOTES, PitchAlgorithm.Fft)
    }

    @Test
    fun fftDoesNotJumpOctaveUpOnDecayingNotes() {
        assertOctaveJumpAbsent("c2_e_standard.pcm", G4_HZ, PitchAlgorithm.Fft)
        assertOctaveJumpAbsent("c2_csharp_standard.pcm", C_SHARP5_HZ, PitchAlgorithm.Fft)
    }

    @Test
    fun decayingNoteTailsDoNotTwitchBeforeFading() {
        for (algorithm in PitchAlgorithm.entries) {
            for (fixture in ALL_FIXTURES) {
                assertDecayTailsSmooth(fixture, algorithm)
            }
        }
    }

    /**
     * Checks that the last quarter second of every tracked note in a fixture
     * does not twitch: near the end of the sustain the continuation estimate
     * used to drift by several cents when its dip flattened and the smoother
     * pulled the reading away just before the hold froze it. Consecutive
     * frames of the tail must stay within [MAX_TAIL_STEP_CENTS].
     */
    private fun assertDecayTailsSmooth(fixture: String, algorithm: PitchAlgorithm) {
        val frames = analyze(decodePcm(loadPcmFixture(fixture)), algorithm)
        val tailFrameCount = ceil(TAIL_WINDOW_SECONDS * SAMPLE_RATE / TunerMeasurementEngine.ANALYSIS_HOP)
            .toInt()
        var index = 0
        while (index < frames.size) {
            if (frames[index].frequencyHz == null) {
                index++
                continue
            }
            val start = index
            while (index < frames.size && frames[index].frequencyHz != null) index++
            val end = index - 1
            if (end - start + 1 < tailFrameCount) continue
            var previous = frames[maxOf(start, end - tailFrameCount + 1)].frequencyHz!!
            for (frameIndex in maxOf(start, end - tailFrameCount + 1) + 1..end) {
                val current = frames[frameIndex].frequencyHz!!
                val step = abs(cents(current, previous))
                assertTrue(
                    step <= MAX_TAIL_STEP_CENTS,
                    "$fixture ($algorithm): tail step ${step} cents at ${frames[frameIndex].timeSeconds} s",
                )
                previous = current
            }
        }
    }

    /**
     * Checks that a decaying note does not switch to its octave harmonic
     * while its fundamental is still present.
     */
    private fun assertOctaveJumpAbsent(
        fixture: String,
        octaveHz: Float,
        algorithm: PitchAlgorithm = PitchAlgorithm.Yin,
    ) {
        val frames = analyze(decodePcm(loadPcmFixture(fixture)), algorithm)
        val matching = frames.filter { frame ->
            val frequency = frame.frequencyHz ?: return@filter false
            abs(cents(frequency, octaveHz)) <= MAX_CENTS_ERROR
        }
        assertTrue(
            matching.size <= MAX_OCTAVE_ERROR_FRAMES,
            "$fixture: ${matching.size} frames near $octaveHz Hz (octave jump)",
        )
    }

    /**
     * Runs the measurement engine over a fixture and checks that every
     * expected note is stably detected inside its trimmed cycle.
     */
    private fun assertTuningDetected(
        fixture: String,
        notes: List<ExpectedNote>,
        algorithm: PitchAlgorithm = PitchAlgorithm.Yin,
    ) {
        val frames = analyze(decodePcm(loadPcmFixture(fixture)), algorithm)
        for (note in notes) {
            val matching = frames.filter { frame ->
                val frequency = frame.frequencyHz ?: return@filter false
                abs(cents(frequency, note.frequencyHz)) <= MAX_CENTS_ERROR
            }
            assertTrue(
                matching.size >= MIN_MATCHING_FRAMES,
                "${note.label}: only ${matching.size} frames near ${note.frequencyHz} Hz in $fixture",
            )
            val deviations = matching.map { cents(it.frequencyHz!!, note.frequencyHz) }.sorted()
            val median = deviations[deviations.size / 2]
            assertTrue(
                abs(median) <= MAX_MEDIAN_CENTS,
                "${note.label}: median deviation ${median} cents in $fixture",
            )
        }
    }

    /** Decodes little-endian 16-bit PCM bytes into normalized float samples. */
    private fun decodePcm(bytes: ByteArray): FloatArray {
        val sampleCount = bytes.size / 2
        return FloatArray(sampleCount) { index ->
            val low = bytes[index * 2].toInt() and 0xFF
            val high = bytes[index * 2 + 1].toInt()
            val signed = (high shl 8) or low
            signed.toShort() / 32768f
        }
    }

    /**
     * Feeds the decoded samples through the production measurement engine
     * and records every pitch frame with its window end time.
     */
    private fun analyze(
        samples: FloatArray,
        algorithm: PitchAlgorithm = PitchAlgorithm.Yin,
    ): List<FrameAt> {
        val detector = createTestDetector(algorithm)
        val windowSize = detector.windowSize
        val engine = TunerMeasurementEngine(
            detector = detector,
            sampleRate = SAMPLE_RATE,
            hop = TunerMeasurementEngine.ANALYSIS_HOP,
        )
        val frames = mutableListOf<FrameAt>()
        var offset = 0
        var frameIndex = 0
        while (offset < samples.size) {
            val end = minOf(offset + TunerMeasurementEngine.ANALYSIS_HOP, samples.size)
            val produced = engine.process(samples.copyOfRange(offset, end))
            for (frame in produced) {
                val endSample = windowSize + frameIndex * TunerMeasurementEngine.ANALYSIS_HOP
                frames += FrameAt(endSample.toFloat() / SAMPLE_RATE, frame.frequencyHz)
                frameIndex += 1
            }
            offset = end
        }
        return frames
    }

    /** Creates the detector under test for the given algorithm. */
    private fun createTestDetector(algorithm: PitchAlgorithm): PitchDetector = when (algorithm) {
        PitchAlgorithm.Yin -> YinPitchDetector(windowSize = Yin.DEFAULT_WINDOW_SIZE)
        PitchAlgorithm.Fft -> FftPitchDetector()
    }

    /** Signed cents deviation between [measured] and [reference] in hertz. */
    private fun cents(measured: Float, reference: Float): Float =
        (1200.0 * ln(measured.toDouble() / reference)).toFloat()

    /** Pitch frame paired with the end time of its analysis window. */
    private data class FrameAt(val timeSeconds: Float, val frequencyHz: Float?)

    /** Expected instrument note inside a fixture. */
    private data class ExpectedNote(val label: String, val frequencyHz: Float)

    private companion object {
        /** Sample rate of the real recordings in hertz. */
        const val SAMPLE_RATE = 44_100

        /** Maximum accepted distance from the expected note in cents. */
        const val MAX_CENTS_ERROR = 30f

        /** Maximum accepted median tuning error in cents. */
        const val MAX_MEDIAN_CENTS = 15f

        /** Minimum number of frames near the expected frequency. */
        const val MIN_MATCHING_FRAMES = 12

        /** Maximum tolerated frames near an unwanted octave harmonic. */
        const val MAX_OCTAVE_ERROR_FRAMES = 0

        /** Length of the decaying tail checked for twitches, in seconds. */
        const val TAIL_WINDOW_SECONDS = 0.25f

        /** Maximum accepted frame-to-frame step in the decaying tail, in cents. */
        const val MAX_TAIL_STEP_CENTS = 1.5f

        /** All real-recording fixtures bundled with the tests. */
        val ALL_FIXTURES = listOf(
            "c1_e_standard.pcm",
            "c1_csharp_standard.pcm",
            "c1_bass_standard.pcm",
            "c2_e_standard.pcm",
            "c2_csharp_standard.pcm",
            "c2_bass_standard.pcm",
        )

        /** G4 frequency in hertz, the octave above G3. */
        const val G4_HZ = 391.9954f

        /** C#5 frequency in hertz, the octave above C#4. */
        const val C_SHARP5_HZ = 554.3653f

        /** Frets 6 to 1 of a guitar in E Standard. */
        val E_STANDARD_NOTES = listOf(
            ExpectedNote("E2", 82.4069f),
            ExpectedNote("A2", 110f),
            ExpectedNote("D3", 146.8324f),
            ExpectedNote("G3", 195.9977f),
            ExpectedNote("B3", 246.9417f),
            ExpectedNote("E4", 329.6276f),
        )

        /** Frets 6 to 1 of a guitar in C# Standard. */
        val C_SHARP_STANDARD_NOTES = listOf(
            ExpectedNote("C#2", 69.2957f),
            ExpectedNote("F#2", 92.4986f),
            ExpectedNote("B2", 123.4708f),
            ExpectedNote("E3", 164.8138f),
            ExpectedNote("G#3", 207.6523f),
            ExpectedNote("C#4", 277.1826f),
        )

        /** Frets 4 to 1 of a bass in E Standard. */
        val BASS_STANDARD_NOTES = listOf(
            ExpectedNote("E1", 41.2034f),
            ExpectedNote("A1", 55f),
            ExpectedNote("D2", 73.4162f),
            ExpectedNote("G2", 97.9989f),
        )
    }
}
