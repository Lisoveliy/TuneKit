package org.lisdev.tunekit.core.dsp

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Tests for [SpectrumAnalyzer] and [LatencyBreakdown].
 */
class SpectrumAnalyzerTest {

    private val sampleRate = 44_100

    private fun sine(size: Int, frequencyHz: Double, amplitude: Double = 1.0): FloatArray =
        FloatArray(size) { n -> (amplitude * sin(2.0 * PI * frequencyHz * n / sampleRate)).toFloat() }

    /** A bin-centered sine produces the expected frequency and level. */
    @Test
    fun streamingSineProducesExpectedPeak() {
        val fftSize = 2048
        val hop = 1024
        val bin = 47
        val frequency = bin.toDouble() * sampleRate / fftSize
        val signal = sine(fftSize + hop, frequency, amplitude = 0.5)
        val analyzer = SpectrumAnalyzer(fftSize, sampleRate, hop, averagingTauMs = 0)

        val frames = ArrayList<SpectrumFrame>()
        var offset = 0
        while (offset < signal.size) {
            val count = minOf(512, signal.size - offset)
            frames += analyzer.feed(signal, offset, count)
            offset += count
        }

        assertEquals(2, frames.size)
        assertEquals(0L, frames[0].index)
        assertEquals(1L, frames[1].index)
        val peak = assertNotNull(frames[0].peak)
        assertEquals(frequency.toFloat(), peak.frequencyHz, 0.2f)
        assertEquals(-6.0206f, peak.levelDb, 0.1f)
        assertEquals(fftSize / 2 + 1, frames[0].levelsDb.size)
        assertEquals(fftSize.toDouble() / sampleRate, frames[0].timestampSeconds, 1e-6)
        assertEquals((fftSize + hop).toDouble() / sampleRate, frames[1].timestampSeconds, 1e-6)
        assertEquals(hop.toDouble() / sampleRate, frames[1].intervalSeconds.toDouble(), 1e-5)
        assertEquals(0, frames[0].sampleDelaySamples)
        assertEquals(0, frames[1].sampleDelaySamples)
        val latency = frames[0].latency
        assertEquals(fftSize, latency.fftSamples)
        assertEquals(hop, latency.hopSamples)
        assertEquals((fftSize + hop) * 1000.0 / sampleRate, latency.latencyMs, 1e-4)
    }

    /** Frames fire on hop boundaries and report trailing samples of the chunk. */
    @Test
    fun frameCadenceAndSampleDelay() {
        val analyzer = SpectrumAnalyzer(
            fftSize = 1024,
            sampleRate = sampleRate,
            hopSamples = 256,
            averagingTauMs = 0,
        )
        val frames = ArrayList<SpectrumFrame>()
        for (chunk in 0 until 4) {
            frames += analyzer.feed(FloatArray(512), offset = 0, count = 512)
        }

        assertEquals(5, frames.size)
        assertEquals(listOf(0, 1, 2, 3, 4), frames.map { it.index.toInt() })
        assertEquals(listOf(0, 256, 0, 256, 0), frames.map { it.sampleDelaySamples })
        assertEquals(listOf(0, 256, 0, 256, 0), frames.map { it.latency.sampleDelaySamples })
        assertEquals(
            (1024 + 256 + 256) * 1000.0 / sampleRate,
            frames[1].latency.latencyMs,
            1e-4,
        )
    }

    /** Explicit timestamps drive the actual frame interval and averaging. */
    @Test
    fun explicitTimestampsDriveAveragingInterval() {
        val fftSize = 1024
        val hop = 1024
        val bin = 47
        val frequency = bin.toDouble() * sampleRate / fftSize
        val analyzer = SpectrumAnalyzer(fftSize, sampleRate, hop, averagingTauMs = 100)
        val tone = sine(fftSize, frequency, amplitude = 1.0)

        val first = analyzer.feed(tone, timestampNanos = 10_000_000_000L)
        assertEquals(1, first.size)
        assertEquals(10.0, first[0].timestampSeconds, 1e-6)
        assertEquals(hop.toDouble() / sampleRate, first[0].intervalSeconds.toDouble(), 1e-5)

        val second = analyzer.feed(
            FloatArray(fftSize),
            timestampNanos = 10_100_000_000L,
        )
        assertEquals(1, second.size)
        assertEquals(10.1, second[0].timestampSeconds, 1e-6)
        assertEquals(0.1f, second[0].intervalSeconds, 1e-5f)

        // alpha = 1 - exp(-0.1/0.1), power kept = exp(-1) -> -4.343 dBFS.
        val expectedDb = -10.0 / kotlin.math.ln(10.0)
        assertEquals(expectedDb.toFloat(), second[0].levelsDb[bin], 0.15f)
    }

    /** Back-to-back backlog chunks must not make the frame clock go backwards. */
    @Test
    fun frameTimestampsStayMonotonicWhenChunksAreDrainedBackToBack() {
        val analyzer = SpectrumAnalyzer(
            fftSize = 1024,
            sampleRate = sampleRate,
            hopSamples = 256,
            averagingTauMs = 100,
        )
        // The first window fills after two 512-sample chunks; the same
        // arrival timestamp models queued chunks delivered together.
        assertTrue(analyzer.feed(FloatArray(512), timestampNanos = 10_000_000_000L).isEmpty())
        val frames = ArrayList<SpectrumFrame>()
        frames += analyzer.feed(FloatArray(512), timestampNanos = 10_000_000_000L)
        frames += analyzer.feed(FloatArray(512), timestampNanos = 10_000_000_000L)
        frames += analyzer.feed(FloatArray(512), timestampNanos = 10_000_000_000L)

        assertTrue(frames.size >= 4)
        for (i in 1 until frames.size) {
            assertTrue(
                frames[i].timestampSeconds > frames[i - 1].timestampSeconds,
                "Frame $i went backwards: ${frames[i - 1].timestampSeconds} -> ${frames[i].timestampSeconds}",
            )
            assertTrue(frames[i].intervalSeconds > 0f)
        }
    }

    /** Reset clears samples, averaging and frame numbering. */
    @Test
    fun resetRestartsAnalysis() {
        val analyzer = SpectrumAnalyzer(1024, sampleRate, 512, averagingTauMs = 300)
        val first = analyzer.feed(FloatArray(1024))
        assertEquals(1, first.size)
        assertEquals(0L, first[0].index)

        analyzer.reset()
        val second = analyzer.feed(FloatArray(1024))
        assertEquals(1, second.size)
        assertEquals(0L, second[0].index)
        assertEquals(1024.0 / sampleRate, second[0].timestampSeconds, 1e-6)
        assertEquals(512.0 / sampleRate, second[0].intervalSeconds.toDouble(), 1e-5)
    }

    /** Chunks shorter than a window produce no frames yet. */
    @Test
    fun shortInputProducesNoFrames() {
        val analyzer = SpectrumAnalyzer(1024, sampleRate, 512, averagingTauMs = 0)
        assertTrue(analyzer.feed(FloatArray(512)).isEmpty())
        assertTrue(analyzer.feed(FloatArray(10), offset = 0, count = 0).isEmpty())
        assertEquals(1, analyzer.feed(FloatArray(512)).size)
    }

    /** Invalid geometry is rejected. */
    @Test
    fun rejectsInvalidGeometry() {
        assertFailsWith<IllegalArgumentException> {
            SpectrumAnalyzer(fftSize = 1000, sampleRate = sampleRate, hopSamples = 500, averagingTauMs = 0)
        }
        assertFailsWith<IllegalArgumentException> {
            SpectrumAnalyzer(fftSize = 1024, sampleRate = sampleRate, hopSamples = 0, averagingTauMs = 0)
        }
        assertFailsWith<IllegalArgumentException> {
            SpectrumAnalyzer(fftSize = 1024, sampleRate = sampleRate, hopSamples = 2048, averagingTauMs = 0)
        }
    }

    /** Latency breakdown matches the documented formula. */
    @Test
    fun latencyFormula() {
        val latency = LatencyBreakdown(
            sampleDelaySamples = 1024,
            fftSamples = 4096,
            hopSamples = 2048,
            sampleRate = 44_100,
            averagingTauMs = 300,
        )
        val expected = (1024 + 4096 + 2048) / 44_100.0 * 1000.0 + 300.0
        assertEquals(expected, latency.latencyMs, 1e-9)
        assertEquals(
            latency.sampleDelayMs + latency.fftMs + latency.hopMs + latency.averagingMs,
            latency.latencyMs,
            1e-9,
        )
        assertEquals(463, latency.latencyRoundedMs)

        val defaultFrame = LatencyBreakdown(0, 4096, 2048, 44_100, 300)
        assertEquals(439.32, defaultFrame.latencyMs, 0.01)
        assertEquals(439, defaultFrame.latencyRoundedMs)
    }
}
