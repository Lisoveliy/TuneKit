package org.lisdev.tunekit.core.dsp

import kotlin.math.sqrt

/**
 * Reusable windowed FFT transform of one spectrum frame.
 *
 * The transform owns the Hann window, the radix-2 FFT tables and the
 * working buffers for its FFT size, so feeding consecutive frames allocates
 * nothing. Input samples are multiplied by the window, transformed with the
 * real part as the signal and zero imaginary part, and converted to
 * normalized dBFS levels with amplitude `2 * |X[k]| / Σw`. The output holds
 * `fftSize / 2 + 1` bins from DC (bin 0) to Nyquist.
 *
 * @param fftSize FFT window length in samples; a power of two of at least 2.
 * @param sampleRate Sample rate in hertz.
 */
class SpectrumTransform(
    val fftSize: Int,
    val sampleRate: Int,
) {

    init {
        require(sampleRate > 0) { "Sample rate must be positive: $sampleRate" }
    }

    /** Number of spectrum bins produced per frame: `fftSize / 2 + 1`. */
    val binCount: Int = fftSize / 2 + 1

    /** Frequency spacing between adjacent bins in hertz. */
    val binWidthHz: Float = sampleRate.toFloat() / fftSize

    private val window = hannWindow(fftSize)
    private val windowSum = windowSum(window)
    private val fft = Radix2Fft(fftSize)
    private val real = DoubleArray(fftSize)
    private val imag = DoubleArray(fftSize)

    /**
     * Computes the dBFS spectrum of one window of samples.
     *
     * @param samples Input buffer containing at least [offset] + [fftSize]
     * samples.
     * @param offset Start index of the window inside [samples].
     * @param output Destination array of at least [binCount] entries;
     * overwritten with dBFS levels from -120 to 0.
     */
    fun computeDb(
        samples: FloatArray,
        offset: Int = 0,
        output: FloatArray,
    ) {
        require(offset >= 0 && offset + fftSize <= samples.size) {
            "Window [$offset, ${offset + fftSize}) does not fit in ${samples.size} samples"
        }
        require(output.size >= binCount) {
            "Output has ${output.size} entries, expected at least $binCount"
        }

        for (i in 0 until fftSize) {
            real[i] = (samples[offset + i] * window[i]).toDouble()
            imag[i] = 0.0
        }
        fft.transform(real, imag)
        for (bin in 0 until binCount) {
            val re = real[bin]
            val im = imag[bin]
            output[bin] = amplitudeToDbfs(sqrt(re * re + im * im), windowSum)
        }
    }
}
