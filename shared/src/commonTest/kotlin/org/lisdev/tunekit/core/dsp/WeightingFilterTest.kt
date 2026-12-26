package org.lisdev.tunekit.core.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tests of [WeightingFilter] against the IEC 61672-1 third-octave table.
 */
class WeightingFilterTest {

    @Test
    fun aWeightingMatchesIecTable() {
        assertWeightingTable(
            weighting = FrequencyWeighting.A,
            expected = mapOf(
                31.5 to -39.4,
                63.0 to -26.2,
                125.0 to -16.1,
                250.0 to -8.6,
                500.0 to -3.2,
                1_000.0 to 0.0,
                2_000.0 to 1.2,
                4_000.0 to 1.0,
                8_000.0 to -1.1,
                12_500.0 to -4.3,
                16_000.0 to -6.6,
            ),
        )
    }

    @Test
    fun cWeightingMatchesIecTable() {
        assertWeightingTable(
            weighting = FrequencyWeighting.C,
            expected = mapOf(
                31.5 to -3.0,
                63.0 to -0.8,
                125.0 to -0.2,
                250.0 to 0.0,
                500.0 to 0.0,
                1_000.0 to 0.0,
                2_000.0 to -0.2,
                4_000.0 to -0.8,
                8_000.0 to -3.0,
                12_500.0 to -6.2,
                16_000.0 to -8.5,
            ),
        )
    }

    @Test
    fun zWeightingIsFlatInAudioBand() {
        for (frequency in listOf(31.5, 125.0, 1_000.0, 8_000.0, 16_000.0)) {
            val gain = steadyStateGainDb(FrequencyWeighting.Z, frequency)
            assertTrue(abs(gain) <= 0.1, "Z gain at $frequency Hz was $gain dB")
        }
        val at20 = steadyStateGainDb(FrequencyWeighting.Z, 20.0)
        assertTrue(at20 in -0.5..0.0, "Z gain at 20 Hz was $at20 dB")
    }

    @Test
    fun oneKilohertzIsZeroDecibelsForAllWeightings() {
        for (weighting in FrequencyWeighting.entries) {
            val gain = steadyStateGainDb(weighting, 1_000.0)
            assertTrue(abs(gain) <= 0.05, "$weighting gain at 1 kHz was $gain dB")
        }
    }

    @Test
    fun resetClearsFilterState() {
        val filter = WeightingFilter(FrequencyWeighting.Z)
        val sample = 0.5
        repeat(100) { filter.process(sample) }
        filter.reset()
        val first = filter.process(0.0)
        assertEquals(0.0, first, 1e-12)
    }

    private fun assertWeightingTable(weighting: FrequencyWeighting, expected: Map<Double, Double>) {
        for ((frequency, target) in expected) {
            val gain = steadyStateGainDb(weighting, frequency)
            assertTrue(
                abs(gain - target) <= 1.0,
                "$weighting at $frequency Hz: measured $gain dB, expected $target dB",
            )
        }
    }

    private fun steadyStateGainDb(weighting: FrequencyWeighting, frequencyHz: Double): Double {
        val sampleRate = 44_100.0
        val filter = WeightingFilter(weighting)
        val totalSamples = 44_100
        val settleSamples = totalSamples / 2
        val amplitude = 0.5
        var inputPower = 0.0
        var outputPower = 0.0
        for (index in 0 until totalSamples) {
            val sample = amplitude * sin(2.0 * PI * frequencyHz * index / sampleRate)
            val output = filter.process(sample)
            if (index >= settleSamples) {
                inputPower += sample * sample
                outputPower += output * output
            }
        }
        val inputRms = sqrt(inputPower / (totalSamples - settleSamples))
        val outputRms = sqrt(outputPower / (totalSamples - settleSamples))
        return 20.0 * log10(outputRms / inputRms)
    }
}
