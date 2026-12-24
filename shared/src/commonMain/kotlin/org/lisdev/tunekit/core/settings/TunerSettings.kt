package org.lisdev.tunekit.core.settings

import org.lisdev.tunekit.core.dsp.PitchAlgorithm
import org.lisdev.tunekit.core.music.TuningPreset

/**
 * Operating mode of the tuner.
 */
enum class TunerMode {
    /** The target is the nearest chromatic note tuned by the A4 reference. */
    Chromatic,

    /** The target is the nearest note of the selected tuning. */
    AutoByTuning,
}

/**
 * Persistent settings of the tuner tool.
 *
 * The threshold bounds are kept ordered ([thresholdMinCents] must not
 * exceed [thresholdMaxCents]); constructing the settings with inverted
 * bounds throws [IllegalArgumentException], so [isInTune] can never
 * silently reject every measurement.
 *
 * @property mode Target resolution mode.
 * @property soundOnHit Whether a short beep is played when entering the
 * in-tune status.
 * @property a4Reference Reference pitch of `A4` in hertz; affects only
 * note-based targets, note-based tunings follow it while explicit
 * frequencies in tunings do not.
 * @property thresholdMinCents Lower bound of the hit threshold in cents.
 * @property thresholdMaxCents Upper bound of the hit threshold in cents.
 * @property selectedTuningId Identifier of the tuning used in the
 * [TunerMode.AutoByTuning] mode.
 * @property pitchAlgorithm Selected pitch detection backend; defaults to
 * the YIN detector.
 */
data class TunerSettings(
    val mode: TunerMode = TunerMode.Chromatic,
    val soundOnHit: Boolean = false,
    val a4Reference: Float = DEFAULT_A4,
    val thresholdMinCents: Float = DEFAULT_THRESHOLD_MIN,
    val thresholdMaxCents: Float = DEFAULT_THRESHOLD_MAX,
    val selectedTuningId: String = TuningPreset.GUITAR_STANDARD.id,
    val pitchAlgorithm: PitchAlgorithm = PitchAlgorithm.Yin,
) {
    init {
        require(thresholdMinCents <= thresholdMaxCents) {
            "Threshold lower bound $thresholdMinCents must not exceed upper bound $thresholdMaxCents"
        }
    }

    /**
     * Whether the given cents deviation is inside the hit threshold.
     *
     * @param centsOffset Signed deviation in cents.
     */
    fun isInTune(centsOffset: Float): Boolean = centsOffset >= thresholdMinCents && centsOffset <= thresholdMaxCents

    /**
     * Whether the given cents deviation stays inside the hit threshold
     * widened by [HYSTERESIS_CENTS] on both sides. Used after the tuner has
     * already entered InTune, so small measurement jitter near the boundary
     * does not toggle the green highlight every frame.
     *
     * @param centsOffset Signed deviation in cents.
     */
    fun isWithinHysteresis(centsOffset: Float): Boolean =
        centsOffset >= thresholdMinCents - HYSTERESIS_CENTS &&
            centsOffset <= thresholdMaxCents + HYSTERESIS_CENTS

    /**
     * Increases the A4 reference by [A4_STEP], clamped to [A4_MIN]..[A4_MAX].
     */
    fun increaseA4(): TunerSettings = copy(a4Reference = (a4Reference + A4_STEP).coerceAtMost(A4_MAX))

    /**
     * Decreases the A4 reference by [A4_STEP], clamped to [A4_MIN]..[A4_MAX].
     */
    fun decreaseA4(): TunerSettings = copy(a4Reference = (a4Reference - A4_STEP).coerceAtLeast(A4_MIN))

    /**
     * Increases the lower threshold bound by [THRESHOLD_STEP]; the bound
     * cannot exceed the upper bound or [THRESHOLD_LIMIT].
     */
    fun increaseMinThreshold(): TunerSettings = copy(
        thresholdMinCents = (thresholdMinCents + THRESHOLD_STEP)
            .coerceAtMost(minOf(THRESHOLD_LIMIT, thresholdMaxCents)),
    )

    /**
     * Decreases the lower threshold bound by [THRESHOLD_STEP]; the bound
     * cannot go below `-`[THRESHOLD_LIMIT].
     */
    fun decreaseMinThreshold(): TunerSettings = copy(
        thresholdMinCents = (thresholdMinCents - THRESHOLD_STEP)
            .coerceAtLeast(-THRESHOLD_LIMIT),
    )

    /**
     * Increases the upper threshold bound by [THRESHOLD_STEP]; the bound
     * cannot exceed [THRESHOLD_LIMIT].
     */
    fun increaseMaxThreshold(): TunerSettings = copy(
        thresholdMaxCents = (thresholdMaxCents + THRESHOLD_STEP)
            .coerceAtMost(THRESHOLD_LIMIT),
    )

    /**
     * Decreases the upper threshold bound by [THRESHOLD_STEP]; the bound
     * cannot go below the lower bound or `-`[THRESHOLD_LIMIT].
     */
    fun decreaseMaxThreshold(): TunerSettings = copy(
        thresholdMaxCents = (thresholdMaxCents - THRESHOLD_STEP)
            .coerceAtLeast(maxOf(-THRESHOLD_LIMIT, thresholdMinCents)),
    )

    companion object {
        /** Lowest supported A4 reference pitch in hertz. */
        const val A4_MIN = 415f

        /** Highest supported A4 reference pitch in hertz. */
        const val A4_MAX = 466f

        /** Concert pitch of A4 in hertz. */
        const val DEFAULT_A4 = 440f

        /** Step of the A4 calibration buttons in hertz. */
        const val A4_STEP = 1f

        /** Absolute limit of both threshold bounds in cents. */
        const val THRESHOLD_LIMIT = 50f

        /** Step of the threshold steppers in cents. */
        const val THRESHOLD_STEP = 1f

        /** Default lower bound of the hit threshold in cents. */
        const val DEFAULT_THRESHOLD_MIN = -5f

        /** Default upper bound of the hit threshold in cents. */
        const val DEFAULT_THRESHOLD_MAX = 5f

        /** Extra margin in cents that keeps an already lit InTune stable. */
        const val HYSTERESIS_CENTS = 1.5f
    }
}
