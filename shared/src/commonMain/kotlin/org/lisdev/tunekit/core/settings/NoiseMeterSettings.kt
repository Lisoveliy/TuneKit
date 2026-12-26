package org.lisdev.tunekit.core.settings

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
 * @property graphWindowSeconds Visible history window of the level graph;
 * one of [GRAPH_WINDOW_OPTIONS].
 * @property calibrationOffsetDb Calibration offset `K` in dB within
 * [MIN_CALIBRATION_OFFSET_DB]..[MAX_CALIBRATION_OFFSET_DB].
 * @property calibrated Whether a user calibration has been applied.
 * @property lastCalibrationReferenceDb Last reference level used for
 * calibration, dB SPL, within [MIN_REFERENCE_DB]..[MAX_REFERENCE_DB].
 */
data class NoiseMeterSettings(
    val weighting: FrequencyWeighting = FrequencyWeighting.A,
    val timeWeighting: TimeWeighting = TimeWeighting.Fast,
    val graphWindowSeconds: Int = DEFAULT_GRAPH_WINDOW_SECONDS,
    val calibrationOffsetDb: Float = DEFAULT_CALIBRATION_OFFSET_DB,
    val calibrated: Boolean = false,
    val lastCalibrationReferenceDb: Float = DEFAULT_CALIBRATION_REFERENCE_DB,
) {
    init {
        require(graphWindowSeconds in GRAPH_WINDOW_OPTIONS) {
            "Graph window $graphWindowSeconds s must be one of $GRAPH_WINDOW_OPTIONS"
        }
        require(calibrationOffsetDb.isFinite() && calibrationOffsetDb in OFFSET_RANGE) {
            "Calibration offset $calibrationOffsetDb dB must be within $OFFSET_RANGE"
        }
        require(lastCalibrationReferenceDb.isFinite() && lastCalibrationReferenceDb in REFERENCE_RANGE) {
            "Calibration reference $lastCalibrationReferenceDb dB must be within $REFERENCE_RANGE"
        }
    }

    /**
     * Returns a copy with a supported graph window; an unsupported value
     * falls back to [DEFAULT_GRAPH_WINDOW_SECONDS].
     *
     * @param seconds Requested history window in seconds.
     */
    fun withGraphWindowSeconds(seconds: Int): NoiseMeterSettings =
        copy(graphWindowSeconds = if (seconds in GRAPH_WINDOW_OPTIONS) seconds else DEFAULT_GRAPH_WINDOW_SECONDS)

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
        /** Supported graph history windows in seconds. */
        val GRAPH_WINDOW_OPTIONS: Set<Int> = setOf(30, 60, 120)

        /** Default graph history window in seconds. */
        const val DEFAULT_GRAPH_WINDOW_SECONDS: Int = 60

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
