package org.lisdev.tunekit.core.dsp

/**
 * Selectable pitch detection backend of the tuner.
 *
 * The algorithm only affects how a single analysis window is analyzed; the
 * streaming pipeline, smoothing, gating and UI stay the same for every
 * backend.
 */
enum class PitchAlgorithm {
    /** YIN time-domain period estimator. */
    Yin,

    /** Autocorrelation through the radix-2 FFT with CMNDF picking. */
    Fft,
}

/**
 * One pitch candidate of an analysis window.
 *
 * @property frequencyHz Estimated fundamental frequency in hertz.
 * @property quality Confidence from `0` to `1` (higher is better); equals
 * one minus the normalized difference of the selected period, so both
 * detectors use the same confidence scale.
 */
data class PitchCandidate(
    val frequencyHz: Float,
    val quality: Float,
)

/**
 * Outcome of analyzing one full window with a [PitchDetector].
 *
 * @property primary Candidate found by the full search, or `null` when no
 * confident period exists or the continuation search already succeeded.
 * @property continuation Candidate found in the narrow lag band around the
 * expected tracked pitch, or `null` when no continuation was requested or
 * no confident period was found there.
 * @property expectedPitchPresent Whether the spectral fundamental of the
 * expected pitch is present strongly enough to treat the tracked note as
 * still sounding; `false` when no expected pitch was requested.
 */
data class PitchAnalysis(
    val primary: PitchCandidate? = null,
    val continuation: PitchCandidate? = null,
    val expectedPitchPresent: Boolean = false,
)

/**
 * Backend of fundamental frequency estimation for one analysis window.
 *
 * Implementations are stateful scratch-buffer owners and are not
 * thread-safe: one instance belongs to one measurement pipeline. The
 * engine supplies the currently tracked pitch as [analyze]'s
 * [expectedFrequencyHz] hint so a detector may search near that period
 * first and report whether the expected fundamental is still present.
 */
interface PitchDetector {

    /** Analysis window length in samples required by this detector. */
    val windowSize: Int

    /**
     * Analyzes one window of audio.
     *
     * @param samples Mono PCM samples normalized to `-1f..1f`; at most
     * [windowSize] samples are analyzed.
     * @param sampleRate Sample rate of the signal in hertz.
     * @param expectedFrequencyHz Currently tracked pitch to look for near
     * its period, or `null` when no note is tracked.
     * @return Analysis result; empty when the input has no usable pitch.
     */
    fun analyze(
        samples: FloatArray,
        sampleRate: Int,
        expectedFrequencyHz: Float? = null,
    ): PitchAnalysis
}

/**
 * Creates the detector backend selected in the tuner settings.
 *
 * @param algorithm Selected pitch detection algorithm.
 * @return A fresh detector instance owned by the caller's measurement
 * pipeline.
 */
fun createPitchDetector(algorithm: PitchAlgorithm): PitchDetector = when (algorithm) {
    PitchAlgorithm.Yin -> YinPitchDetector()
    PitchAlgorithm.Fft -> FftPitchDetector()
}
