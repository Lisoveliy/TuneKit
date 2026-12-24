package org.lisdev.tunekit.core.settings

/**
 * Supported calibration range and stepping rules of the concert pitch `A4`.
 *
 * `A4` is the reference pitch shared by every tool: the tuner resolves
 * note-based targets by it, the spectrum analyzer labels the nearest note by
 * it and the generator tunes the synthesizer keyboard by it. It lives in the
 * application-level [AppSettings] and is persisted by [AppSettingsStore].
 */
object A4Reference {

    /** Lowest supported A4 reference pitch in hertz. */
    const val MIN_HZ = 415f

    /** Highest supported A4 reference pitch in hertz. */
    const val MAX_HZ = 466f

    /** Concert pitch of A4 in hertz. */
    const val DEFAULT_HZ = 440f

    /** Step of the A4 calibration buttons in hertz. */
    const val STEP_HZ = 1f

    /**
     * Coerces a raw reference pitch into the supported range. Non-finite
     * values (NaN or infinity) fall back to [DEFAULT_HZ] because `coerceIn`
     * returns them unchanged and would leak them into the domain model.
     *
     * @param hz Raw reference pitch in hertz.
     * @return Reference pitch inside [MIN_HZ]..[MAX_HZ].
     */
    fun sanitize(hz: Float): Float = if (hz.isFinite()) hz.coerceIn(MIN_HZ, MAX_HZ) else DEFAULT_HZ

    /**
     * Applies calibration steps to the reference pitch: positive [steps]
     * raise it, negative lower it, clamped to [MIN_HZ]..[MAX_HZ].
     *
     * @param hz Current reference pitch in hertz.
     * @param steps Number of [STEP_HZ] steps to apply.
     * @return Resulting reference pitch inside [MIN_HZ]..[MAX_HZ].
     */
    fun stepped(hz: Float, steps: Int): Float = sanitize(hz + steps * STEP_HZ)
}
