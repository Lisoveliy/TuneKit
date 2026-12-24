package org.lisdev.tunekit.features.tuner

import org.lisdev.tunekit.core.audio.AudioFormatSpec
import org.lisdev.tunekit.core.dsp.PitchDetector
import org.lisdev.tunekit.core.dsp.YinPitchDetector
import org.lisdev.tunekit.core.telemetry.DebugTelemetry
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt
import kotlin.time.TimeSource

/**
 * Outcome of analyzing one full window of the captured audio.
 *
 * @property frequencyHz Smoothed pitch estimate in hertz, or `null` when
 * the frame is silent or carries no detectable pitch.
 */
data class PitchFrame(val frequencyHz: Float?)

/**
 * Streaming measurement pipeline of the tuner. PCM chunks are integrated
 * into a sliding window sized by the configured [PitchDetector]; every time
 * the window is full the frame is analyzed and the window advances by [hop]
 * samples, giving a frame rate of ~43 Hz with the default parameters (23 ms
 * per frame). Raw estimates are smoothed by an exponential moving average
 * whose per-frame factor is derived from [smoothingTauSeconds], so the
 * ~0.3 s response to a pitch change stays the same regardless of the frame
 * rate; single octave outliers are frozen and a sustained jump re-seeds the
 * smoother (see [FrequencySmoother]).
 *
 * While a pitch is tracked, the detector first checks a narrow band around
 * the tracked frequency and verifies the fundamental support of that pitch,
 * which keeps a decaying note through noisy frames and rejects subharmonic
 * or octave errors. If the band does not hold, the full search acquires a
 * new note, except for candidates that are a subharmonic of a tracked pitch
 * that is still spectrally present (or below the idle gate) or a harmonic of
 * a note that is still spectrally present.
 *
 * The silence gate is hysteretic: while a pitch is tracked the lower
 * [trackingRmsThreshold] keeps the decaying tail in analysis, but below the
 * idle [silenceRmsThreshold] only the tracked pitch itself (a continuation
 * or a primary estimate near it) may be accepted, so tonal background noise
 * cannot acquire a new note and keep the tracker alive. Idle frames stay
 * behind [silenceRmsThreshold] so background noise never loads the analyzer.
 * A short hold bridges brief losses before silence is reported.
 * To keep the decaying tail steady, a continuation whose normalized
 * difference is above [stableContinuationThreshold] does not update the
 * smoothing: the engine keeps tracking and emits the last stable pitch until
 * the detector actually loses the period. As SNR drops the continuation dip
 * flattens and its parabolic lag estimate drifts by tens of cents, which
 * used to show up as a small twitch frozen at the end of the sustain.
 *
 * The engine is pure Kotlin (no Android, no coroutines): the caller pushes
 * chunks with [process] and consumes the returned [PitchFrame]s, which
 * makes the whole pipeline unit-testable on the host.
 *
 * @param detector Pitch detection backend; its [PitchDetector.windowSize]
 * sets the analysis window, defaults to the YIN detector covering the
 * detection floor.
 * @param sampleRate Sample rate of the input in hertz.
 * @param hop Sliding window hop in samples; defines the frame rate.
 * @param smoothingTauSeconds Time constant of the pitch EMA in seconds.
 * @param silenceRmsThreshold RMS gate used while idle and for acquiring a
 * new pitch while tracking: windows below this level stay silent unless a
 * tracked pitch is still present in them, keeping background noise from
 * loading the analyzer or replacing the tracked note.
 * @param trackingRmsThreshold Lower RMS gate used while a pitch is being
 * tracked: the decaying tail of a plucked note stays above it long after it
 * crossed the idle gate, so the note is not dropped while the detector
 * still sees a clear period. Once the detector loses the pitch (or the
 * level falls below this gate) the engine returns to the idle gate.
 * @param holdSeconds How long the last tracked pitch survives frames that
 * lose the pitch (or fall below the tracking gate) before silence is
 * declared. A short hold bridges noise bursts and momentary detector misses
 * without turning into a long stale reading.
 * @param stableContinuationThreshold Upper bound of the continuation dip
 * normalized difference accepted for updating the smoothed pitch. A decaying
 * tail whose dip is flatter than this keeps tracking at the last stable
 * pitch instead of polluting the smoother with a drifted lag.
 */
class TunerMeasurementEngine(
    private val detector: PitchDetector = YinPitchDetector(),
    private val sampleRate: Int = AudioFormatSpec.SAMPLE_RATE,
    private val hop: Int = ANALYSIS_HOP,
    smoothingTauSeconds: Float = SMOOTHING_TAU_SECONDS,
    private val silenceRmsThreshold: Float = SILENCE_RMS_THRESHOLD,
    private val trackingRmsThreshold: Float = TRACKING_RMS_THRESHOLD,
    holdSeconds: Float = SILENCE_HOLD_SECONDS,
    private val stableContinuationThreshold: Float = STABLE_CONTINUATION_THRESHOLD,
) {

    /** Sliding window that assembles the analysis frames from PCM chunks. */
    private val captureWindow = CaptureWindow(windowSize = detector.windowSize, hop = hop)

    /** Per-frame EMA factor derived from the frame duration and the tau. */
    private val smoothingAlpha = 1f - exp(-(hop.toFloat() / sampleRate) / smoothingTauSeconds)

    /** Smoother of the raw detector estimates with the octave guard. */
    private val smoother = FrequencySmoother(
        alpha = smoothingAlpha,
        octaveGuardCents = OCTAVE_GUARD_CENTS,
        guardStreak = OCTAVE_GUARD_STREAK,
    )

    /** Monotonic clock used only for the debug analysis timing. */
    private val timeSource = TimeSource.Monotonic

    /** Number of analyzed windows, used to correlate telemetry frames. */
    private var frameCount = 0L

    /**
     * Whether a pitch is currently being tracked, i.e. the lower
     * [trackingRmsThreshold] gate is in effect instead of the idle
     * [silenceRmsThreshold] one. Set only by an accepted pitch and cleared
     * as soon as the pitch is lost or the tail falls below the tracking
     * gate.
     */
    private var tracking = false

    /** Smoothed pitch of the last accepted frame, held during the hold. */
    private var lastTrackedHz: Float? = null

    /** Frames elapsed since the last accepted pitch while holding it. */
    private var holdFrames = 0

    /** Frames the hold lasts before the tracked pitch is dropped. */
    private val maxHoldFrames = (holdSeconds * sampleRate / hop).toInt()

    /**
     * Pushes PCM samples into the pipeline.
     *
     * @param input Mono PCM chunk normalized to `-1f..1f`.
     * @return Pitch frames produced by this chunk; empty until the window
     * has been filled for the first time. A chunk longer than the hop may
     * produce several frames.
     */
    fun process(input: FloatArray): List<PitchFrame> {
        val frames = mutableListOf<PitchFrame>()
        captureWindow.appendChunk(input) { window ->
            frames += analyze(window)
        }
        return frames
    }

    /**
     * Analyzes the current full window. The gate is evaluated on the raw
     * level; while tracking, the detector first looks near the tracked pitch
     * and only falls back to the full search for a genuinely new note.
     * Below the idle gate a tracked note may only be continued (or confirmed
     * by a primary estimate near the tracked pitch), while a distant new
     * pitch requires the idle gate. Below-gate or unresolved frames are held
     * for up to [maxHoldFrames] frames before the pitch is dropped and the
     * smoothing state is reset.
     *
     * @param window Full analysis window owned by [CaptureWindow]; it must
     * not be retained by this function.
     */
    private fun analyze(window: FloatArray): PitchFrame {
        val started = timeSource.markNow()
        val level = rms(window)
        val belowIdleGate = level < silenceRmsThreshold
        val gateThreshold = if (tracking) trackingRmsThreshold else silenceRmsThreshold
        val gated = level < gateThreshold
        val expected = if (tracking) lastTrackedHz else null
        val analysis = if (gated) {
            null
        } else {
            detector.analyze(
                samples = window,
                sampleRate = sampleRate,
                expectedFrequencyHz = expected,
            )
        }
        val primary = analysis?.primary?.frequencyHz
        val primaryQuality = analysis?.primary?.quality
        val continuation = analysis?.continuation?.frequencyHz
        val continuationQuality = analysis?.continuation?.quality
        val expectedPitchPresent = analysis?.expectedPitchPresent == true
        val stableContinuation = continuation != null &&
            continuationQuality != null &&
            continuationQuality >= 1f - stableContinuationThreshold
        val harmonicRejected = primary != null &&
            expected != null &&
            continuation == null &&
            isHarmonicMismatch(primary, expected, expectedPitchPresent, belowIdleGate)
        val nearTracked = primary != null && expected != null && isNearTrackedPitch(primary, expected)
        val primaryAccepted = primary != null &&
            !harmonicRejected &&
            (!tracking || !belowIdleGate || nearTracked)
        val rawFrequency = when {
            continuation != null -> continuation
            primaryAccepted -> primary
            else -> null
        }
        val stableUpdate = continuation == null || stableContinuation
        val smoothed: Float?
        val gate: String
        if (rawFrequency != null) {
            tracking = true
            holdFrames = 0
            if (stableUpdate || lastTrackedHz == null) {
                val filtered = smoother.smooth(rawFrequency) ?: rawFrequency
                lastTrackedHz = filtered
                smoothed = filtered
                gate = if (continuation != null) "cont" else "ok"
            } else {
                // Noisy continuation still carries the decaying note: keep
                // tracking but freeze the smoother at the last stable pitch.
                smoothed = lastTrackedHz
                gate = "cont_hold"
            }
        } else if (tracking && holdFrames < maxHoldFrames) {
            holdFrames += 1
            smoothed = lastTrackedHz
            gate = if (gated) "hold_silence" else "hold"
        } else {
            tracking = false
            holdFrames = 0
            lastTrackedHz = null
            smoother.smooth(null)
            smoothed = null
            gate = when {
                gated -> "silence"
                analysis == null -> "invalid"
                harmonicRejected -> "harmonic"
                primary != null && !primaryAccepted -> "below_idle"
                analysis.primary == null && analysis.continuation == null -> "nodip"
                else -> "range"
            }
        }
        val elapsedMicros = started.elapsedNow().inWholeMicroseconds
        frameCount += 1
        if (DebugTelemetry.isEnabled) {
            DebugTelemetry.log("engine") {
                "f=$frameCount gate=$gate rms=$level " +
                    "prim=${primary ?: "-"} primQ=${primaryQuality ?: "-"} " +
                    "cont=${continuation ?: "-"} contQ=${continuationQuality ?: "-"} " +
                    "fund=$expectedPitchPresent raw=${rawFrequency ?: "-"} " +
                    "out=${smoothed ?: "-"} trk=$tracking hold=$holdFrames " +
                    "rej=${if (harmonicRejected) "harmonic" else "-"} us=$elapsedMicros"
            }
        }
        return PitchFrame(smoothed)
    }

    /**
     * Whether [measured] is harmonically related to the tracked [reference]
     * and therefore likely a pitch detector subharmonic/octave error rather
     * than a new note. A subharmonic is rejected while the tracked pitch is still
     * spectrally present or while the level is below the idle gate, where a
     * genuine new note is not acquired anyway; a loud downward interval after
     * the old note faded is therefore accepted without waiting out the hold.
     * A harmonic is rejected only while the tracked fundamental is still
     * spectrally present, so a genuine change to a higher note after the old
     * one faded is still acquired while octave-up jumps on a decaying note
     * are suppressed.
     */
    private fun isHarmonicMismatch(
        measured: Float,
        reference: Float,
        expectedPitchPresent: Boolean,
        belowIdleGate: Boolean,
    ): Boolean {
        val ratio = measured / reference
        if (SUBHARMONIC_RATIOS.any { abs(ratio / it - 1f) <= HARMONIC_TOLERANCE }) {
            return expectedPitchPresent || belowIdleGate
        }
        if (HARMONIC_RATIOS.any { abs(ratio / it - 1f) <= HARMONIC_TOLERANCE }) {
            return expectedPitchPresent
        }
        return false
    }

    /**
     * Whether [measured] is close enough to the tracked [reference] to be
     * the same decaying note below the idle gate.
     */
    private fun isNearTrackedPitch(measured: Float, reference: Float): Boolean =
        abs(measured / reference - 1f) <= NEAR_TRACKED_TOLERANCE

    /** Root mean square of the samples, the silence/level gate input. */
    private fun rms(samples: FloatArray): Float {
        var sum = 0.0
        for (sample in samples) {
            sum += sample.toDouble() * sample
        }
        return sqrt(sum / samples.size).toFloat()
    }

    companion object {
        /**
         * Sliding window hop in samples: ~23 ms at
         * [AudioFormatSpec.SAMPLE_RATE], giving a frame rate of ~43 Hz.
         * Twice the detection floor of 21 Hz fits into that rate, and the
         * detectors stay within the audio real-time budget at ~43 windows
         * per second.
         */
        const val ANALYSIS_HOP = 1024

        /**
         * Time constant of the pitch EMA in seconds. Reaching a new pitch
         * takes ~0.3 s at any frame rate, matching the tuning of the
         * previous frame-rate-based smoothing.
         */
        const val SMOOTHING_TAU_SECONDS = 0.1f

        /**
         * Idle RMS gate: windows below this level are treated as silence and
         * the detector is not invoked, so the background noise floor never
         * loads pitch analysis. Sits above the observed room noise floor and
         * below the quietest soft plucked low guitar strings (soft F#2
         * reaches roughly 0.003-0.0047 RMS).
         */
        const val SILENCE_RMS_THRESHOLD = 0.003f

        /**
         * Tracking RMS gate: while a pitch is being followed, the decaying
         * tail of the note is analyzed down to this level. It sits well
         * below the typical device noise floor, so the tail is tracked until
         * the detector itself loses the period instead of being cut by the
         * gate while the period is still clearly visible in the normalized
         * difference.
         */
        const val TRACKING_RMS_THRESHOLD = 0.0004f

        /**
         * Silence hold in seconds: after the pitch is lost the last value
         * survives this long, bridging noise bursts and single missed
         * detector frames before the engine reports silence.
         */
        const val SILENCE_HOLD_SECONDS = 0.15f

        /**
         * Normalized-difference bound for a continuation estimate to update
         * the smoothed pitch. The continuation search accepts flatter dips
         * (up to 0.30 in both current backends) so a decaying note is not
         * dropped early, but near that edge the lag estimate drifts; frames
         * above this bound are held at the last stable pitch instead.
         */
        const val STABLE_CONTINUATION_THRESHOLD = 0.10f

        /**
         * Octave guard in cents: a raw estimate farther than half an
         * octave from the smoothed pitch is treated as a detector octave
         * error and frozen out instead of being mixed in.
         */
        const val OCTAVE_GUARD_CENTS = 600f

        /** Consecutive guarded outliers after which a new pitch wins. */
        const val OCTAVE_GUARD_STREAK = 2

        /** Relative tolerance of the harmonic ratio check (about 100 cents). */
        private const val HARMONIC_TOLERANCE = 0.06f

        /**
         * Relative tolerance for treating a primary estimate below the idle
         * gate as the still-decaying tracked pitch (about ±100 cents).
         */
        private const val NEAR_TRACKED_TOLERANCE = 0.06f

        /** Frequency ratios treated as a subharmonic of the tracked note. */
        private val SUBHARMONIC_RATIOS = floatArrayOf(0.25f, 1f / 3f, 0.5f)

        /** Frequency ratios treated as a harmonic of the tracked note. */
        private val HARMONIC_RATIOS = floatArrayOf(2f, 3f, 4f)
    }
}
