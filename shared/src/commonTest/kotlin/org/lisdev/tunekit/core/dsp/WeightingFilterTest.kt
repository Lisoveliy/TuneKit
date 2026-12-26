package org.lisdev.tunekit.core.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Tests of [WeightingFilter] against the IEC 61672-1 analog weighting curves
 * normalized to 0 dB at 1 kHz.
 */
class WeightingFilterTest {

    @Test
    fun aWeightingMatchesIecTable() {
        assertWeightingTable(
            weighting = FrequencyWeighting.A,
            expected = mapOf(
                20.0 to -50.39,
                25.0 to -44.82,
                31.5 to -39.53,
                40.0 to -34.54,
                50.0 to -30.28,
                63.0 to -26.22,
                80.0 to -22.40,
                100.0 to -19.15,
                125.0 to -16.19,
                160.0 to -13.24,
                200.0 to -10.85,
                250.0 to -8.67,
                315.0 to -6.64,
                400.0 to -4.77,
                500.0 to -3.25,
                630.0 to -1.91,
                800.0 to -0.79,
                1_000.0 to 0.00,
                1_250.0 to 0.58,
                1_600.0 to 0.99,
                2_000.0 to 1.20,
                2_500.0 to 1.27,
                3_150.0 to 1.20,
                4_000.0 to 0.96,
                5_000.0 to 0.55,
                6_300.0 to -0.12,
                8_000.0 to -1.15,
                10_000.0 to -2.49,
                12_500.0 to -4.25,
                16_000.0 to -6.71,
                20_000.0 to -9.35,
            ),
        )
    }

    @Test
    fun cWeightingMatchesIecTable() {
        assertWeightingTable(
            weighting = FrequencyWeighting.C,
            expected = mapOf(
                20.0 to -6.22,
                25.0 to -4.44,
                31.5 to -3.03,
                40.0 to -1.98,
                50.0 to -1.30,
                63.0 to -0.82,
                80.0 to -0.50,
                100.0 to -0.30,
                125.0 to -0.17,
                160.0 to -0.08,
                200.0 to -0.03,
                250.0 to 0.00,
                315.0 to 0.02,
                400.0 to 0.03,
                500.0 to 0.03,
                630.0 to 0.03,
                800.0 to 0.02,
                1_000.0 to 0.00,
                1_250.0 to -0.03,
                1_600.0 to -0.09,
                2_000.0 to -0.17,
                2_500.0 to -0.30,
                3_150.0 to -0.50,
                4_000.0 to -0.83,
                5_000.0 to -1.29,
                6_300.0 to -1.99,
                8_000.0 to -3.05,
                10_000.0 to -4.41,
                12_500.0 to -6.18,
                16_000.0 to -8.63,
                20_000.0 to -11.28,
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
            assertTrue(abs(gain) <= 0.01, "$weighting gain at 1 kHz was $gain dB")
        }
    }

    private fun assertWeightingTable(weighting: FrequencyWeighting, expected: Map<Double, Double>) {
        for ((frequency, target) in expected) {
            val tolerance = if (frequency <= 16_000.0) 0.05 else 0.75
            val gain = steadyStateGainDb(weighting, frequency)
            assertTrue(
                abs(gain - target) <= tolerance,
                "$weighting at $frequency Hz: measured $gain dB, expected $target dB (±$tolerance)",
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
