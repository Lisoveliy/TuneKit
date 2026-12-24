package org.lisdev.tunekit.core.dsp

import kotlin.math.roundToInt

/**
 * Digital path latency breakdown of one spectrum frame.
 *
 * The estimate covers only the digital processing path:
 * `latencyMs = (sampleDelay + fft + hop) / sampleRate * 1000 + averagingTauMs`.
 * Hardware microphone and driver latency are deliberately not included;
 * the UI prefixes the value with `~` to mark it as an estimate.
 *
 * @property sampleDelaySamples Samples already accepted but not covered by
 * the current window.
 * @property fftSamples FFT window length in samples.
 * @property hopSamples Samples between consecutive windows.
 * @property sampleRate Sample rate in hertz.
 * @property averagingTauMs Averaging time constant in milliseconds.
 */
data class LatencyBreakdown(
    val sampleDelaySamples: Int,
    val fftSamples: Int,
    val hopSamples: Int,
    val sampleRate: Int,
    val averagingTauMs: Int,
) {

    init {
        require(sampleDelaySamples >= 0) {
            "Sample delay must be non-negative: $sampleDelaySamples"
        }
        require(fftSamples > 0) { "FFT size must be positive: $fftSamples" }
        require(hopSamples > 0) { "Hop must be positive: $hopSamples" }
        require(sampleRate > 0) { "Sample rate must be positive: $sampleRate" }
        require(averagingTauMs >= 0) { "Averaging must be non-negative: $averagingTauMs" }
    }

    /** Latency contribution of the pending samples in milliseconds. */
    val sampleDelayMs: Double
        get() = sampleDelaySamples * 1000.0 / sampleRate

    /** Latency contribution of the FFT window in milliseconds. */
    val fftMs: Double
        get() = fftSamples * 1000.0 / sampleRate

    /** Latency contribution of the hop in milliseconds. */
    val hopMs: Double
        get() = hopSamples * 1000.0 / sampleRate

    /** Latency contribution of the averaging filter in milliseconds. */
    val averagingMs: Double
        get() = averagingTauMs.toDouble()

    /** Total estimated digital latency in milliseconds. */
    val latencyMs: Double
        get() = (sampleDelaySamples + fftSamples + hopSamples) * 1000.0 / sampleRate + averagingTauMs

    /** Total estimated digital latency rounded to whole milliseconds. */
    val latencyRoundedMs: Int
        get() = latencyMs.roundToInt()
}
