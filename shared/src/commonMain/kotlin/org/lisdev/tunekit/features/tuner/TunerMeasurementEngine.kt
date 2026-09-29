package org.lisdev.tunekit.features.tuner

import org.lisdev.tunekit.core.dsp.AutomaticGainControl
import org.lisdev.tunekit.core.dsp.Yin
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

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
 * of ~43 Hz with the default parameters (23 ms per frame). Before the
 * extractor runs, [AutomaticGainControl] lifts the window to a healthy
 * level, so faint tones are measured far above the quantization noise.
 * Raw estimates are smoothed by an exponential moving average whose
 * per-frame factor is derived from [smoothingTauSeconds], so the ~0.3 s
 * response to a pitch change stays the same regardless of the frame rate;
 * single octave outliers are frozen and a sustained jump re-seeds the
 * smoother (see [FrequencySmoother]).
 *
 * The silence gate compares the raw (pre-gain) level against
 * [silenceRmsThreshold] stretched by the learned noise floor: frames below
 * the gate are silent unless a pitch was tracked recently, in which case
 * the engine keeps measuring for up to [holdSeconds] before declaring
 * silence. The hold prevents the gate from flapping on the decaying tail
 * of a bass note — the tracker would otherwise reset and re-seed on every
 * frame, reading as "the tuner does not hear the note".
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
 * @param holdSeconds How long a recently tracked pitch survives below the
 * gate before silence is declared, in seconds.
 */
class TunerMeasurementEngine(
    private val sampleRate: Int = SAMPLE_RATE,
    private val windowSize: Int = Yin.DEFAULT_WINDOW_SIZE,
    private val hop: Int = ANALYSIS_HOP,
    smoothingTauSeconds: Float = SMOOTHING_TAU_SECONDS,
    private val silenceRmsThreshold: Float = SILENCE_RMS_THRESHOLD,
    holdSeconds: Float = SILENCE_HOLD_SECONDS,
) {

    private val extractor = Yin(windowSize)

    private val window = FloatArray(windowSize)

    private val gainControl = AutomaticGainControl()

    init {
        require(hop > 0 && hop < windowSize) {
            "Hop must fit into the window: hop=$hop, windowSize=$windowSize"
        }
    }

    /** Number of valid samples at the tail of [window]. */
    private var fill = 0

    /** Per-frame EMA factor derived from the frame duration and the tau. */
    private val smoothingAlpha = 1f - exp(-(hop.toFloat() / sampleRate) / smoothingTauSeconds)

    /** Duration between consecutive frames; drives the AGC time constants. */
    private val frameDurationSeconds = hop.toFloat() / sampleRate

    /** Smoother of the raw YIN estimates with the octave guard. */
    private val smoother = FrequencySmoother(
        alpha = smoothingAlpha,
        octaveGuardCents = OCTAVE_GUARD_CENTS,
        guardStreak = OCTAVE_GUARD_STREAK,
    )

    /**
     * Learned ambient noise RMS observed on gated (silent) frames. Starts
     * at [silenceRmsThreshold] / [NOISE_RMS_FACTOR], so the effective gate
     * equals the fixed threshold until quieter noise is observed.
     */
    private var noiseFloor = silenceRmsThreshold / NOISE_RMS_FACTOR

    /** Consecutive gated frames counted against the silence hold. */
    private var silentFrames = 0

    /** Gated frames after which the tracked pitch is dropped despite hold. */
    private val maxSilentFrames = (holdSeconds * sampleRate / hop).toInt()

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
     * Analyzes the current full window. The gate is evaluated on the raw
     * level so the AGC can never pump noise over it; while the hold lasts,
     * below-gate frames are still measured instead of resetting the
     * smoother, so a decaying note keeps tracking. Truly silent frames
     * return a `null` frame and reset the smoothing state, so a new tone
     * always starts from a fresh estimate instead of drifting from the
     * old one.
     */
    private fun analyze(): PitchFrame {
        val level = rms(window)
        val gate = max(silenceRmsThreshold, NOISE_RMS_FACTOR * noiseFloor)
        val frequency = if (level < gate) {
            adaptNoiseFloor(level)
            if (smoother.hasPitch && silentFrames < maxSilentFrames) {
                silentFrames += 1
                measure()
            } else {
                null
            }
        } else {
            silentFrames = 0
            measure()
        }
        return PitchFrame(smoother.smooth(frequency))
    }

    /**
     * Runs the gain control and the extractor on the current window.
     *
     * @return The AGC-boosted pitch estimate; `null` when the window is
     * silent (the boost of a truly silent frame does not matter) or carries
     * no detectable pitch.
     */
    private fun measure(): Float? {
        val boosted = gainControl.process(window, frameDurationSeconds)
        return extractor.findPitch(boosted, sampleRate)
    }

    /**
     * Updates the noise floor from a gated frame: the floor follows the
     * quietest level seen instantly downwards and drifts up slowly
     * [NOISE_FLOOR_RISE_PER_FRAME]-wise towards the observed level, never
     * past it. The slow rise recovers the gate when the environment gets
     * noisier, while the instant fall keeps the floor from sticking above
     * true silence and gating out quiet tones.
     *
     * @param level Raw RMS of the gated frame, below the current gate.
     */
    private fun adaptNoiseFloor(level: Float) {
        noiseFloor = if (level < noiseFloor) {
            level
        } else {
            min(noiseFloor * (1f + NOISE_FLOOR_RISE_PER_FRAME), level)
        }
    }

    /** Root mean square of the samples, the silence/level gate input. */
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
         * Silence hold in seconds: a tracked pitch survives this long below
         * the gate, so the decaying tail of a note does not tear the
         * tracking apart.
         */
        const val SILENCE_HOLD_SECONDS = 0.3f

        /** Gate stretch over the learned noise floor. */
        const val NOISE_RMS_FACTOR = 3f

        /** Per-frame upward drift of the noise floor while gated. */
        const val NOISE_FLOOR_RISE_PER_FRAME = 0.02f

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
