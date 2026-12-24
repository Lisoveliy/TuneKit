package org.lisdev.tunekit.core.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * In-place radix-2 Cooley-Tukey fast Fourier transform of a power-of-two
 * size.
 *
 * Bit-reversal indices and twiddle factors are precomputed once in the
 * constructor, so repeated transforms of the same size reuse all tables and
 * allocate nothing. The transform operates on split real and imaginary
 * arrays, each of length [size]; the caller keeps the buffers between
 * frames and zeroes the imaginary part for real-valued input.
 *
 * @param size Transform length in complex samples; must be a power of two
 * greater than or equal to 2.
 */
class Radix2Fft(val size: Int) {

    init {
        require(size >= 2 && (size and (size - 1)) == 0) {
            "FFT size must be a power of two >= 2: $size"
        }
    }

    /** Number of bits needed to address one of [size] inputs. */
    private val bits: Int = run {
        var count = 0
        while ((1 shl count) < size) count++
        count
    }

    /** Bit-reversed index permutation applied before the butterflies. */
    private val bitReverse = IntArray(size) { index ->
        var value = index
        var reversed = 0
        repeat(bits) {
            reversed = (reversed shl 1) or (value and 1)
            value = value shr 1
        }
        reversed
    }

    /** Real part of the forward twiddle factors `e^(-2πik/size)`. */
    private val cosTable = DoubleArray(size / 2) { k ->
        cos(-2.0 * PI * k / size)
    }

    /** Imaginary part of the forward twiddle factors `e^(-2πik/size)`. */
    private val sinTable = DoubleArray(size / 2) { k ->
        sin(-2.0 * PI * k / size)
    }

    /**
     * Transforms the first [size] samples of [real] and [imag] in place.
     *
     * @param real Real part of the signal; overwritten with the real part
     * of the spectrum.
     * @param imag Imaginary part of the signal; overwritten with the
     * imaginary part of the spectrum.
     */
    fun transform(real: DoubleArray, imag: DoubleArray) {
        require(real.size >= size) { "Real buffer is shorter than $size" }
        require(imag.size >= size) { "Imaginary buffer is shorter than $size" }

        for (i in 0 until size) {
            val j = bitReverse[i]
            if (j > i) {
                val tmpReal = real[i]
                real[i] = real[j]
                real[j] = tmpReal
                val tmpImag = imag[i]
                imag[i] = imag[j]
                imag[j] = tmpImag
            }
        }

        var length = 2
        while (length <= size) {
            val half = length / 2
            val twiddleStep = size / length
            var start = 0
            while (start < size) {
                var twiddleIndex = 0
                for (j in start until start + half) {
                    val odd = j + half
                    val wr = cosTable[twiddleIndex]
                    val wi = sinTable[twiddleIndex]
                    val oddReal = real[odd]
                    val oddImag = imag[odd]
                    val productReal = oddReal * wr - oddImag * wi
                    val productImag = oddReal * wi + oddImag * wr
                    real[odd] = real[j] - productReal
                    imag[odd] = imag[j] - productImag
                    real[j] += productReal
                    imag[j] += productImag
                    twiddleIndex += twiddleStep
                }
                start += length
            }
            length = length shl 1
        }
    }
}

/**
 * Periodic Hann window used by the spectrum analyzer.
 *
 * The periodic form `0.5 * (1 - cos(2πn/N))` has its sum equal to `N / 2`
 * and keeps the spectral leakage of a bin-centered tone at zero, which makes
 * it the standard choice for continuous overlap-add analysis. The returned
 * array is intended to be created once per FFT size and reused.
 *
 * @param size Window length in samples; must be at least 2.
 * @return Window coefficients of length [size].
 */
fun hannWindow(size: Int): FloatArray {
    require(size >= 2) { "Hann window size must be >= 2: $size" }
    return FloatArray(size) { n ->
        (0.5 * (1.0 - cos(2.0 * PI * n / size))).toFloat()
    }
}

/**
 * Sum of the window coefficients, used to normalize spectral amplitudes so
 * a full-scale sine reads 0 dBFS regardless of the window shape.
 *
 * @param window Window coefficients.
 * @return Sum of all coefficients as a double.
 */
fun windowSum(window: FloatArray): Double {
    var sum = 0.0
    for (sample in window) {
        sum += sample.toDouble()
    }
    return sum
}
