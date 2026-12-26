package org.lisdev.tunekit.core.settings

import org.lisdev.tunekit.core.audio.AudioSourcePreference
import org.lisdev.tunekit.core.dsp.FrequencyWeighting
import org.lisdev.tunekit.core.dsp.TimeWeighting
import kotlin.math.roundToInt

/**
 * Persistent settings of the sound level meter tool.
 *
 * The calibration is a single additive offset `K` in dB added to every
 * dBFS level to obtain dB SPL; [calibrated] records whether the user has
 * applied a calibration (by measurement or manual entry) and drives the
 * "not calibrated" warning in the UI. [lastCalibrationReferenceDb] stores
 * the reference sound pressure level used by the calibration screen.
 *
 * @property weighting Frequency weighting curve (A/C/Z).
 * @property timeWeighting Time weighting (Fast/Slow/Impulse).
 * @property audioSource Preferred microphone audio source; [AudioSourcePreference.Auto]
 * keeps the automatic fallback order.
 * @property graphWindowSeconds Visible history window of the level graph in
 * seconds, within [GRAPH_WINDOW_MIN_SECONDS]..[GRAPH_WINDOW_MAX_SECONDS].
 * @property graphFloorDb Bottom of the graph's dB SPL scale within
 * [GRAPH_FLOOR_MIN_DB]..[GRAPH_FLOOR_MAX_DB] snapped to [GRAPH_FLOOR_STEP_DB];
 * the top of the scale is always [SPL_GRAPH_MAX_DB].
 * @property calibrationOffsetDb Calibration offset `K` in dB within
 * [MIN_CALIBRATION_OFFSET_DB]..[MAX_CALIBRATION_OFFSET_DB].
 * @property calibrated Whether a user calibration has been applied.
 * @property lastCalibrationReferenceDb Last reference level used for
 * calibration, dB SPL, within [MIN_REFERENCE_DB]..[MAX_REFERENCE_DB].
 */
data class NoiseMeterSettings(
    val weighting: FrequencyWeighting = FrequencyWeighting.A,
    val timeWeighting: TimeWeighting = TimeWeighting.Fast,
    val audioSource: AudioSourcePreference = AudioSourcePreference.Auto,
    val graphWindowSeconds: Int = DEFAULT_GRAPH_WINDOW_SECONDS,
    val graphFloorDb: Float = DEFAULT_GRAPH_FLOOR_DB,
    val calibrationOffsetDb: Float = DEFAULT_CALIBRATION_OFFSET_DB,
    val calibrated: Boolean = false,
    val lastCalibrationReferenceDb: Float = DEFAULT_CALIBRATION_REFERENCE_DB,
) {
    init {
        require(graphWindowSeconds in GRAPH_WINDOW_MIN_SECONDS..GRAPH_WINDOW_MAX_SECONDS) {
            "Graph window $graphWindowSeconds s must be within " +
                "$GRAPH_WINDOW_MIN_SECONDS..$GRAPH_WINDOW_MAX_SECONDS"
        }
        require(graphFloorDb.isFinite() && graphFloorDb in GRAPH_FLOOR_RANGE) {
            "Graph floor $graphFloorDb dB must be within $GRAPH_FLOOR_RANGE"
        }
        require(calibrationOffsetDb.isFinite() && calibrationOffsetDb in OFFSET_RANGE) {
            "Calibration offset $calibrationOffsetDb dB must be within $OFFSET_RANGE"
        }
        require(lastCalibrationReferenceDb.isFinite() && lastCalibrationReferenceDb in REFERENCE_RANGE) {
            "Calibration reference $lastCalibrationReferenceDb dB must be within $REFERENCE_RANGE"
        }
    }

    /**
     * Returns a copy with the graph window clamped to the supported slider
     * range [GRAPH_WINDOW_MIN_SECONDS]..[GRAPH_WINDOW_MAX_SECONDS].
     *
     * @param seconds Requested history window in seconds.
     */
    fun withGraphWindowSeconds(seconds: Int): NoiseMeterSettings =
        copy(graphWindowSeconds = seconds.coerceIn(GRAPH_WINDOW_MIN_SECONDS, GRAPH_WINDOW_MAX_SECONDS))

    /**
     * Returns a copy with the graph scale floor clamped to [GRAPH_FLOOR_MIN_DB]
     *..[GRAPH_FLOOR_MAX_DB] and snapped to [GRAPH_FLOOR_STEP_DB].
     *
     * @param value Requested floor in dB SPL.
     */
    fun withGraphFloorDb(value: Float): NoiseMeterSettings {
        val safe = if (value.isFinite()) value else DEFAULT_GRAPH_FLOOR_DB
        val clamped = safe.coerceIn(GRAPH_FLOOR_MIN_DB, GRAPH_FLOOR_MAX_DB)
        val steps = ((clamped - GRAPH_FLOOR_MIN_DB) / GRAPH_FLOOR_STEP_DB).roundToInt()
        val snapped = (GRAPH_FLOOR_MIN_DB + steps * GRAPH_FLOOR_STEP_DB)
            .coerceIn(GRAPH_FLOOR_MIN_DB, GRAPH_FLOOR_MAX_DB)
        return copy(graphFloorDb = snapped)
    }

    /**
     * Returns a copy with the calibration offset clamped to
     * [OFFSET_RANGE] and rounded to 0.1 dB; non-finite input falls back to
     * [DEFAULT_CALIBRATION_OFFSET_DB].
     *
     * @param value Requested offset `K` in dB.
     */
    fun withCalibrationOffsetDb(value: Float): NoiseMeterSettings {
        val sanitized = sanitizeOffset(value)
        return copy(calibrationOffsetDb = sanitized)
    }

    /**
     * Returns a copy with the last calibration reference clamped to
     * [REFERENCE_RANGE] and rounded to 0.1 dB.
     *
     * @param value Requested reference level in dB SPL.
     */
    fun withLastCalibrationReferenceDb(value: Float): NoiseMeterSettings =
        copy(lastCalibrationReferenceDb = sanitizeReference(value))

    companion object {
        /** Lowest supported graph history window (slider bottom), seconds. */
        const val GRAPH_WINDOW_MIN_SECONDS: Int = 5

        /** Highest supported graph history window (slider top), seconds. */
        const val GRAPH_WINDOW_MAX_SECONDS: Int = 120

        /** Default graph history window in seconds. */
        const val DEFAULT_GRAPH_WINDOW_SECONDS: Int = 60

        /** Lowest supported bottom of the graph dB SPL scale. */
        const val GRAPH_FLOOR_MIN_DB: Float = 20f

        /** Highest supported bottom of the graph dB SPL scale (20 dB span). */
        const val GRAPH_FLOOR_MAX_DB: Float = 100f

        /** Step of the graph floor slider and of the snapped floor value, dB. */
        const val GRAPH_FLOOR_STEP_DB: Float = 5f

        /** Default bottom of the graph dB SPL scale. */
        const val DEFAULT_GRAPH_FLOOR_DB: Float = GRAPH_FLOOR_MIN_DB

        /** Fixed top of the graph dB SPL scale. */
        const val SPL_GRAPH_MAX_DB: Float = 120f

        /** Allowed range of the graph scale floor in dB SPL. */
        val GRAPH_FLOOR_RANGE: ClosedFloatingPointRange<Float> =
            GRAPH_FLOOR_MIN_DB..GRAPH_FLOOR_MAX_DB

        /** Default uncalibrated offset `K` in dB. */
        const val DEFAULT_CALIBRATION_OFFSET_DB: Float = 120f

        /** Minimum manually or automatically applied calibration offset in dB. */
        const val MIN_CALIBRATION_OFFSET_DB: Float = 80f

        /** Maximum manually or automatically applied calibration offset in dB. */
        const val MAX_CALIBRATION_OFFSET_DB: Float = 160f

        /** Default reference level of the calibration screen in dB SPL. */
        const val DEFAULT_CALIBRATION_REFERENCE_DB: Float = 94f

        /** Minimum supported calibration reference level in dB SPL. */
        const val MIN_REFERENCE_DB: Float = 40f

        /** Maximum supported calibration reference level in dB SPL. */
        const val MAX_REFERENCE_DB: Float = 140f

        /** Allowed range of the calibration offset `K` in dB. */
        val OFFSET_RANGE: ClosedFloatingPointRange<Float> =
            MIN_CALIBRATION_OFFSET_DB..MAX_CALIBRATION_OFFSET_DB

        /** Allowed range of the calibration reference level in dB SPL. */
        val REFERENCE_RANGE: ClosedFloatingPointRange<Float> = MIN_REFERENCE_DB..MAX_REFERENCE_DB

        /**
         * Clamps and rounds an offset to the supported range and 0.1 dB step.
         *
         * @param value Requested offset in dB.
         * @return Sanitized offset in dB.
         */
        fun sanitizeOffset(value: Float): Float {
            if (!value.isFinite()) return DEFAULT_CALIBRATION_OFFSET_DB
            val clamped = value.coerceIn(MIN_CALIBRATION_OFFSET_DB, MAX_CALIBRATION_OFFSET_DB)
            return roundToTenth(clamped)
        }

        /**
         * Clamps and rounds a calibration reference level to the supported
         * range and 0.1 dB step.
         *
         * @param value Requested reference level in dB SPL.
         * @return Sanitized reference level in dB SPL.
         */
        fun sanitizeReference(value: Float): Float {
            if (!value.isFinite()) return DEFAULT_CALIBRATION_REFERENCE_DB
            val clamped = value.coerceIn(MIN_REFERENCE_DB, MAX_REFERENCE_DB)
            return roundToTenth(clamped)
        }

        /** Rounds a finite value to one decimal place. */
        private fun roundToTenth(value: Float): Float = (value * 10f).roundToInt() / 10f
    }
}
