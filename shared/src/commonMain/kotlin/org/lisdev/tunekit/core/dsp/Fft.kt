package org.lisdev.tunekit.core.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Iterative radix-2 Cooley-Tukey FFT with cached trigonometric tables and
 * scratch buffers, used to compute correlations on the analysis window in
 * `O(N log N)` instead of the naive `O(N^2)` sum.
 *
 * The class is stateful and **not thread-safe**: a single instance is meant
 * to be owned and driven by one analysis pipeline. Each [correlation] call
 * zero-pads the input to the smallest power-of-two transform covering at
 * least twice the input length (so the computed autocorrelation is linear,
 * not circular, for every lag below the input size), runs the pair of
 * transforms and writes the requested lag prefix into the caller-provided
 * target array.
 *
 * @param requiredSize Upper bound of the input length; the internal buffers
 * are sized to the next power of two covering at least `2 * requiredSize - 1`
 * points so that the zero-padded correlation never wraps around.
 */
class Fft(requiredSize: Int) {

    /** Transform size: next power of two covering `2 * requiredSize - 1`. */
    private val capacity = nextPowerOfTwo((2L * requiredSize - 1).coerceAtLeast(2))

    /** Real part of the working frame, reused across calls. */
    private val real = DoubleArray(capacity)

    /** Imaginary part of the working frame, reused across calls. */
    private val imag = DoubleArray(capacity)

    /** Bit-reversal permutation indices of the last prepared size. */
    private val bitReverse = IntArray(capacity)

    /** `cos(-2 pi j / size)` twiddles of the last prepared size. */
    private val cosTable = DoubleArray(capacity / 2)

    /** `sin(-2 pi j / size)` twiddles of the last prepared size. */
    private val sinTable = DoubleArray(capacity / 2)

    /** Size for which the tables are currently prepared. */
    private var preparedSize = 0

    /**
     * Computes the linear autocorrelation of the first [size] samples of
     * [source] for lags `0..maxLag` and writes it into [target].
     *
     * @param source Input samples; only the first [size] are read.
     * @param size Number of samples taken from [source].
     * @param maxLag Largest lag to return, strictly below [size].
     * @param target Output array of at least `maxLag + 1` doubles.
     */
    fun correlation(source: FloatArray, size: Int, maxLag: Int, target: DoubleArray) {
        require(size in 1..capacity) { "Size $size must fit into capacity $capacity" }
        require(maxLag in 0 until size) { "Lag $maxLag must stay below the size $size" }
        require(target.size > maxLag) { "Target is too small for lag $maxLag" }
        val fftSize = nextPowerOfTwo((2L * size - 1).coerceAtLeast(2))
        prepare(fftSize)
        var index = 0
        while (index < size) {
            real[index] = source[index].toDouble()
            imag[index] = 0.0
            index += 1
        }
        while (index < fftSize) {
            real[index] = 0.0
            imag[index] = 0.0
            index += 1
        }
        transform(fftSize, inverse = false)
        index = 0
        while (index < fftSize) {
            val re = real[index]
            val im = imag[index]
            real[index] = re * re + im * im
            imag[index] = 0.0
            index += 1
        }
        transform(fftSize, inverse = true)
        index = 0
        while (index <= maxLag) {
            target[index] = real[index]
            index += 1
        }
    }

    /**
     * Rebuilds the bit-reversal permutation and the twiddle tables for the
     * given size; a no-op when the tables are already prepared.
     */
    private fun prepare(size: Int) {
        if (preparedSize == size) return
        preparedSize = size
        val half = size / 2
        val bits = 31 - Integer.numberOfLeadingZeros(size)
        for (index in 0 until size) {
            bitReverse[index] = Integer.reverse(index) ushr (32 - bits)
        }
        for (index in 0 until half) {
            val angle = -2.0 * PI * index / size
            cosTable[index] = cos(angle)
            sinTable[index] = sin(angle)
        }
    }

    /**
     * In-place decimation-in-time butterfly transform of the working
     * frame. The forward transform produces the spectrum, the inverse one
     * applies the conjugated twiddles and the `1/size` normalization, so
     * the pair reconstructs the input up to floating point rounding.
     */
    private fun transform(size: Int, inverse: Boolean) {
        for (index in 0 until size) {
            val partner = bitReverse[index]
            if (index < partner) {
                swap(index, partner)
            }
        }
        var length = 2
        while (length <= size) {
            val step = length / 2
            val tableStep = size / length
            var blockStart = 0
            while (blockStart < size) {
                var offset = 0
                while (offset < step) {
                    val tableIndex = offset * tableStep
                    val twiddleReal = cosTable[tableIndex]
                    val twiddleImag = if (inverse) -sinTable[tableIndex] else sinTable[tableIndex]
                    val upper = blockStart + offset + step
                    val lower = blockStart + offset
                    val upperReal = real[upper]
                    val upperImag = imag[upper]
                    val productReal = twiddleReal * upperReal - twiddleImag * upperImag
                    val productImag = twiddleReal * upperImag + twiddleImag * upperReal
                    real[upper] = real[lower] - productReal
                    imag[upper] = imag[lower] - productImag
                    real[lower] += productReal
                    imag[lower] += productImag
                    offset += 1
                }
                blockStart += length
            }
            length *= 2
        }
        if (inverse) {
            val scale = 1.0 / size
            var index = 0
            while (index < size) {
                real[index] *= scale
                imag[index] *= scale
                index += 1
            }
        }
    }

    /** Swaps the real and imaginary samples at the given indices. */
    private fun swap(first: Int, second: Int) {
        val realTmp = real[first]
        val imagTmp = imag[first]
        real[first] = real[second]
        imag[first] = imag[second]
        real[second] = realTmp
        imag[second] = imagTmp
    }

    companion object {
        /** Smallest power of two not smaller than the given value. */
        internal fun nextPowerOfTwo(value: Long): Int {
            var power = 1
            while (power < value) {
                power = power shl 1
            }
            return power
        }
    }
}
