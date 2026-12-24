package org.lisdev.tunekit.core.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Tests for [Radix2Fft] and the Hann window helpers.
 */
class FftTest {

    /** Radix-2 transform matches the direct DFT definition. */
    @Test
    fun radix2MatchesDirectDft() {
        val sizes = listOf(2, 4, 8, 16, 64)
        for (size in sizes) {
            val real = DoubleArray(size) { i -> sin(0.37 * i + 0.2) + 0.5 * cos(1.9 * i) }
            val imag = DoubleArray(size) { i -> 0.3 * cos(0.11 * i) - sin(0.7 * i) }
            val originalReal = real.copyOf()
            val originalImag = imag.copyOf()

            Radix2Fft(size).transform(real, imag)

            for (k in 0 until size) {
                var expectedReal = 0.0
                var expectedImag = 0.0
                for (n in 0 until size) {
                    val angle = -2.0 * PI * k * n / size
                    expectedReal += originalReal[n] * cos(angle) - originalImag[n] * sin(angle)
                    expectedImag += originalReal[n] * sin(angle) + originalImag[n] * cos(angle)
                }
                assertEquals(expectedReal, real[k], 1e-9, "size=$size real[$k]")
                assertEquals(expectedImag, imag[k], 1e-9, "size=$size imag[$k]")
            }
        }
    }

    /** A single real impulse transforms into a flat unit spectrum. */
    @Test
    fun impulseHasFlatSpectrum() {
        val size = 32
        val real = DoubleArray(size).also { it[0] = 1.0 }
        val imag = DoubleArray(size)
        Radix2Fft(size).transform(real, imag)
        for (k in 0 until size) {
            assertEquals(1.0, real[k], 1e-9, "real[$k]")
            assertEquals(0.0, imag[k], 1e-9, "imag[$k]")
        }
    }

    /** Non-power-of-two and degenerate sizes are rejected. */
    @Test
    fun rejectsInvalidSizes() {
        assertFailsWith<IllegalArgumentException> { Radix2Fft(0) }
        assertFailsWith<IllegalArgumentException> { Radix2Fft(1) }
        assertFailsWith<IllegalArgumentException> { Radix2Fft(1000) }
    }

    /** Periodic Hann window sums to N/2 and peaks near one. */
    @Test
    fun hannWindowProperties() {
        val size = 1024
        val window = hannWindow(size)
        assertEquals(size, window.size)
        assertEquals(0f, window[0], 1e-6f)
        assertEquals(size / 2.0, windowSum(window), 1e-3)
        val max = window.max()
        assertTrue(abs(max - 1f) < 1e-3f, "Hann peak was $max")
        assertTrue(window.all { it >= 0f && it <= 1f })
    }
}
