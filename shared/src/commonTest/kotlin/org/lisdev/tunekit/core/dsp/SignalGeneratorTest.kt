package org.lisdev.tunekit.core.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tests of the streaming [SignalGenerator]: frequency accuracy, fixed
 * amplitude, fades, band-limited waveforms and seamless live changes.
 */
class SignalGeneratorTest {

    private val sampleRate = 44_100

    /** Number of samples covered by the 15 ms fade. */
    private val fadeSamples = (SignalGenerator.FADE_DURATION_MS / 1000.0 * sampleRate).toInt() + 2

    private fun SignalGenerator.renderChunks(totalSamples: Int, chunk: Int = 512): FloatArray {
        val result = FloatArray(totalSamples)
        val buffer = FloatArray(chunk)
        var offset = 0
        while (offset < totalSamples) {
            val count = minOf(chunk, totalSamples - offset)
            render(buffer, count)
            buffer.copyInto(result, destinationOffset = offset, startIndex = 0, endIndex = count)
            offset += count
        }
        return result
    }

    @Test
    fun generatorIsSilentUntilPlaying() {
        val generator = SignalGenerator(sampleRate)
        val samples = generator.renderChunks(2048)

        assertTrue(samples.all { it == 0f })
    }

    @Test
    fun sineHasExpectedFrequencyPhaseAndFixedAmplitude() {
        val generator = SignalGenerator(sampleRate, initialFrequencyHz = 440.0, initialWaveform = Waveform.Sine)
        generator.setPlaying(true)
        val samples = generator.renderChunks(fadeSamples + 4096)

        // After the fade the sine matches the continuous phase accumulator
        // starting at phase zero, scaled to the fixed -6 dBFS amplitude.
        for (index in fadeSamples until samples.size) {
            val expected = (0.5 * sin(2.0 * PI * 440.0 * index / sampleRate)).toFloat()
            assertEquals(expected, samples[index], 2e-4f, "Sample $index differs from the ideal sine")
        }
        val tail = samples.copyOfRange(fadeSamples, samples.size)
        val peak = tail.maxOf { abs(it) }
        assertEquals(0.5f, peak, 0.005f)
        val rms = sqrt(tail.sumOf { (it * it).toDouble() } / tail.size).toFloat()
        assertEquals(0.5f / sqrt(2f), rms, 0.01f)
        assertTrue(samples.all { abs(it) <= 0.5f + 1e-6f }, "Output must never exceed the fixed amplitude")
    }

    @Test
    fun fadeInStartsFromSilenceAndFadeOutEndsInSilence() {
        val generator = SignalGenerator(sampleRate, initialFrequencyHz = 440.0, initialWaveform = Waveform.Sine)
        generator.setPlaying(true)
        val fadeIn = generator.renderChunks(fadeSamples)
        val fadeInPeak = fadeIn.copyOfRange(0, 100).maxOf { abs(it) }
        assertTrue(fadeInPeak < 0.1f, "The start of the fade-in must stay quiet, peak=$fadeInPeak")
        val settledPeak = fadeIn.copyOfRange(fadeSamples - 100, fadeSamples).maxOf { abs(it) }
        assertTrue(settledPeak > 0.4f, "The fade-in must reach full amplitude, peak=$settledPeak")

        generator.renderChunks(1024)
        generator.setPlaying(false)
        val fadeOut = generator.renderChunks(fadeSamples + 64)
        val earlyPeak = fadeOut.copyOfRange(0, 100).maxOf { abs(it) }
        assertTrue(earlyPeak > 0.05f, "The fade-out must not cut the tone abruptly, peak=$earlyPeak")
        assertTrue(
            fadeOut.copyOfRange(fadeSamples, fadeOut.size).all { it == 0f },
            "Tail after fade-out must be silent",
        )
    }

    @Test
    fun squareIsBandLimitedAndBounded() {
        val generator = SignalGenerator(sampleRate, initialFrequencyHz = 440.0, initialWaveform = Waveform.Square)
        generator.setPlaying(true)
        val samples = generator.renderChunks(fadeSamples + 8_820)
        val tail = samples.copyOfRange(fadeSamples, samples.size)

        val maxDelta = maxAdjacentDelta(tail)
        // A naive square at this frequency jumps by the full 1.0 peak-to-peak
        // amplitude; polyBLEP spreads the edge and keeps the step below it.
        assertTrue(maxDelta < 0.85f, "Square edge is too steep: maxDelta=$maxDelta")
        val peak = tail.maxOf { abs(it) }
        assertTrue(peak in 0.45f..0.55f, "Square amplitude out of range: $peak")
        val rms = sqrt(tail.sumOf { (it * it).toDouble() } / tail.size).toFloat()
        assertEquals(0.5f, rms, 0.03f)
        assertTrue(tail.all { it.isFinite() })
    }

    @Test
    fun sawIsBandLimitedAndBounded() {
        val generator = SignalGenerator(sampleRate, initialFrequencyHz = 440.0, initialWaveform = Waveform.Saw)
        generator.setPlaying(true)
        val samples = generator.renderChunks(fadeSamples + 8_820)
        val tail = samples.copyOfRange(fadeSamples, samples.size)

        val maxDelta = maxAdjacentDelta(tail)
        assertTrue(maxDelta < 0.85f, "Saw wrap is too steep: maxDelta=$maxDelta")
        val peak = tail.maxOf { abs(it) }
        assertTrue(peak in 0.45f..0.55f, "Saw amplitude out of range: $peak")
        val rms = sqrt(tail.sumOf { (it * it).toDouble() } / tail.size).toFloat()
        assertEquals(0.5f / sqrt(3f), rms, 0.03f)
        assertTrue(tail.all { it.isFinite() })
    }

    @Test
    fun triangleIsSmoothAndBounded() {
        val generator = SignalGenerator(sampleRate, initialFrequencyHz = 440.0, initialWaveform = Waveform.Triangle)
        generator.setPlaying(true)
        val samples = generator.renderChunks(fadeSamples + 8_820)
        val tail = samples.copyOfRange(fadeSamples, samples.size)

        val maxDelta = maxAdjacentDelta(tail)
        assertTrue(maxDelta < 0.05f, "Triangle must be smooth: maxDelta=$maxDelta")
        val peak = tail.maxOf { abs(it) }
        assertTrue(peak in 0.38f..0.55f, "Triangle amplitude out of range: $peak")
        val rms = sqrt(tail.sumOf { (it * it).toDouble() } / tail.size).toFloat()
        assertEquals(0.5f / sqrt(3f), rms, 0.03f)
        assertTrue(tail.all { it.isFinite() })
    }

    @Test
    fun frequencyChangeKeepsPhaseContinuous() {
        val generator = SignalGenerator(sampleRate, initialFrequencyHz = 440.0, initialWaveform = Waveform.Sine)
        generator.setPlaying(true)
        val before = generator.renderChunks(fadeSamples + 2_000)
        generator.setFrequencyHz(880.0)
        val after = generator.renderChunks(4_410)
        val lastBefore = before.last()
        assertEquals(lastBefore, after.first(), 0.05f, "No jump is allowed on a frequency change")

        // Zero-crossing rate of the tail doubles relative to 440 Hz.
        val crossings = countRisingZeroCrossings(after)
        assertTrue(crossings in 80..96, "Expected about 88 rising crossings at 880 Hz, got $crossings")
        assertTrue(maxAdjacentDelta(after) < 0.09f)
    }

    @Test
    fun waveformChangeCrossfadesWithoutClick() {
        val generator = SignalGenerator(sampleRate, initialFrequencyHz = 440.0, initialWaveform = Waveform.Sine)
        generator.setPlaying(true)
        val before = generator.renderChunks(fadeSamples + 1_000)
        val lastBefore = before.last()
        generator.setWaveform(Waveform.Square)
        val after = generator.renderChunks(2_048)
        assertEquals(lastBefore, after.first(), 0.05f, "The waveform crossfade must start smoothly")
        assertTrue(maxAdjacentDelta(after) < 0.85f, "The waveform crossfade must not click")
        assertTrue(after.all { it.isFinite() })
    }

    @Test
    fun invalidFrequencyUpdatesAreIgnored() {
        val generator = SignalGenerator(sampleRate, initialFrequencyHz = 440.0, initialWaveform = Waveform.Sine)
        generator.setPlaying(true)
        generator.setFrequencyHz(Double.NaN)
        generator.setFrequencyHz(-100.0)
        generator.setFrequencyHz(0.0)
        val samples = generator.renderChunks(fadeSamples + 2_000)
        for (index in fadeSamples until samples.size) {
            val expected = (0.5 * sin(2.0 * PI * 440.0 * index / sampleRate)).toFloat()
            assertEquals(expected, samples[index], 2e-4f)
        }
    }

    @Test
    fun resetStartsAFreshStream() {
        val generator = SignalGenerator(sampleRate, initialFrequencyHz = 440.0, initialWaveform = Waveform.Saw)
        generator.setPlaying(true)
        generator.renderChunks(fadeSamples + 1_000)
        generator.reset()
        val afterReset = generator.renderChunks(512)
        assertTrue(afterReset.all { it == 0f }, "Reset stops playback and clears the envelope")
        generator.setPlaying(true)
        val restarted = generator.renderChunks(fadeSamples + 500)
        assertTrue(restarted.copyOfRange(fadeSamples, restarted.size).any { abs(it) > 0.1f })
    }

    /** Maximum absolute difference between neighboring samples. */
    private fun maxAdjacentDelta(samples: FloatArray): Float {
        var maxDelta = 0f
        for (index in 1 until samples.size) {
            maxDelta = max(maxDelta, abs(samples[index] - samples[index - 1]))
        }
        return maxDelta
    }

    /** Counts rising zero crossings, ignoring the first sample. */
    private fun countRisingZeroCrossings(samples: FloatArray): Int {
        var count = 0
        for (index in 1 until samples.size) {
            if (samples[index - 1] <= 0f && samples[index] > 0f) count += 1
        }
        return count
    }
}
