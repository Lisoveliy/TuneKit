package org.lisdev.tunekit.features.tuner

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt
import org.lisdev.tunekit.core.dsp.Yin
import org.lisdev.tunekit.core.music.centsBetween

/**
 * Outcome of analyzing one full window of the captured audio.
 *
 * @property frequencyHz Smoothed pitch estimate in hertz, or `null` when
 * the frame is silent or carries no detectable pitch.
 */
data class PitchFrame(val frequencyHz: Float?)

/**
 * Streaming measurement pipeline of the tuner. PCM chunks are integrated
 * into a sliding [Yin] window; every time the window is full the frame is
 * analyzed and the window advances by [hop] samples, giving a frame rate
 * of ~43 Hz with the default parameters (23 ms per frame). Raw estimates
 * are smoothed by an exponential moving average whose per-frame factor is
 * derived from [smoothingTauSeconds], so the ~0.3 s response to a pitch
 * change stays the same regardless of the frame rate; single octave
 * outliers are frozen and a sustained jump re-seeds the smoother (see
 * [smooth]).
 *
 * The engine is pure Kotlin (no Android, no coroutines): the caller pushes
 * chunks with [process] and consumes the returned [PitchFrame]s, which
 * makes the whole pipeline unit-testable on the host.
 *
 * @param sampleRate Sample rate of the input in hertz.
 * @param windowSize Analysis window in samples; defaults to the YIN window
 * covering the detection floor.
 * @param hop Sliding window hop in samples; defines the frame rate.
 * @param smoothingTauSeconds Time constant of the pitch EMA in seconds.
 * @param silenceRmsThreshold RMS gate: frames below this level are silent.
 */
class TunerMeasurementEngine(
    private val sampleRate: Int = SAMPLE_RATE,
    private val windowSize: Int = Yin.DEFAULT_WINDOW_SIZE,
    private val hop: Int = ANALYSIS_HOP,
    smoothingTauSeconds: Float = SMOOTHING_TAU_SECONDS,
    private val silenceRmsThreshold: Float = SILENCE_RMS_THRESHOLD,
) {

    private val extractor = Yin(windowSize)

    private val window = FloatArray(windowSize)

    init {
        require(hop > 0 && hop < windowSize) {
            "Hop must fit into the window: hop=$hop, windowSize=$windowSize"
        }
    }

    /** Number of valid samples at the tail of [window]. */
    private var fill = 0

    /** Smoothed estimate of the last non-silent frames; see [smooth]. */
    private var smoothedFrequency: Float? = null

    /** Consecutive frames rejected by the octave guard. */
    private var outlierStreak = 0

    /** Per-frame EMA factor derived from the frame duration and the tau. */
    private val smoothingAlpha = 1f - exp(-(hop.toFloat() / sampleRate) / smoothingTauSeconds)

    /**
     * Pushes PCM samples into the pipeline.
     *
     * @param input Mono PCM chunk normalized to `-1f..1f`.
     * @return Pitch frames produced by this chunk; empty until the window
     * has been filled for the first time. A chunk longer than the hop may
     * produce several frames.
     */
    fun process(input: FloatArray): List<PitchFrame> {
        if (input.isEmpty()) return emptyList()
        val frames = mutableListOf<PitchFrame>()
        var cursor = 0
        while (true) {
            val room = windowSize - fill
            val take = minOf(room, input.size - cursor)
            if (take > 0) {
                input.copyInto(window, fill, cursor, cursor + take)
                cursor += take
                fill += take
            }
            if (fill < windowSize) return frames
            frames += analyze()
            window.copyInto(window, 0, hop, windowSize)
            fill = windowSize - hop
        }
    }

    /**
     * Analyzes the current full window: silent and unvoiced frames return
     * a `null` frame and reset the smoothing state, so a new tone always
     * starts from a fresh estimate instead of drifting from the old one.
     */
    private fun analyze(): PitchFrame {
        val frequency = if (rms(window) < silenceRmsThreshold) {
            null
        } else {
            extractor.findPitch(window, sampleRate)
        }
        if (frequency == null) {
            smoothedFrequency = null
            outlierStreak = 0
            return PitchFrame(null)
        }
        return PitchFrame(smooth(frequency))
    }

    /**
     * Smooths a raw YIN estimate with the time-based exponential moving
     * average. A typical YIN octave error shows up as a sudden jump of
     * about `1200` cents in both directions: a single outlier farther than
     * [OCTAVE_GUARD_CENTS] from the smoothed pitch is frozen out, and a
     * sustained jump (e.g. the player moved to another string) re-seeds
     * the smoother after [OCTAVE_GUARD_STREAK] consecutive outliers.
     *
     * @param measured Frequency estimated for the current frame in hertz.
     * @return Smoothed frequency in hertz.
     */
    private fun smooth(measured: Float): Float {
        val previous = smoothedFrequency
        val smoothed = when {
            previous == null -> measured
            abs(centsBetween(measured, previous)) > OCTAVE_GUARD_CENTS -> {
                outlierStreak += 1
                if (outlierStreak >= OCTAVE_GUARD_STREAK) measured else previous
            }

            else -> {
                outlierStreak = 0
                smoothingAlpha * measured + (1f - smoothingAlpha) * previous
            }
        }
        smoothedFrequency = smoothed
        return smoothed
    }

    /** Root mean square of the samples, the silence/level gate. */
    private fun rms(samples: FloatArray): Float {
        var sum = 0.0
        for (sample in samples) {
            sum += sample.toDouble() * sample
        }
        return sqrt(sum / samples.size).toFloat()
    }

    companion object {
        /** Capture sample rate of the tuner in hertz. */
        const val SAMPLE_RATE = 44_100

        /**
         * Sliding window hop in samples: ~23 ms at [SAMPLE_RATE], giving a
         * frame rate of ~43 Hz. Twice the detection floor of 21 Hz fits
         * into that rate, and YIN stays far below the audio real-time
         * budget at ~43 windows per second.
         */
        const val ANALYSIS_HOP = 1024

        /**
         * Time constant of the pitch EMA in seconds. Reaching a new pitch
         * takes ~0.3 s at any frame rate, matching the tuning of the
         * previous frame-rate-based smoothing.
         */
        const val SMOOTHING_TAU_SECONDS = 0.1f

        /** RMS gate: windows below this level are treated as silence. */
        const val SILENCE_RMS_THRESHOLD = 0.005f

        /**
         * Octave guard in cents: a raw estimate farther than half an
         * octave from the smoothed pitch is treated as a YIN octave error
         * and frozen out instead of being mixed in.
         */
        const val OCTAVE_GUARD_CENTS = 600f

        /** Consecutive guarded outliers after which a new pitch wins. */
        const val OCTAVE_GUARD_STREAK = 2
    }
}