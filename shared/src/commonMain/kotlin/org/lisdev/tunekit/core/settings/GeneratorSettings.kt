package org.lisdev.tunekit.core.settings

import org.lisdev.tunekit.core.dsp.Waveform
import kotlin.math.roundToInt

/**
 * Persistent settings of the frequency generator tool.
 *
 * The frequency is kept within [MIN_FREQUENCY_HZ]..[MAX_FREQUENCY_HZ] and the
 * step must be one of [STEP_OPTIONS]; constructing settings outside of those
 * constraints throws [IllegalArgumentException], so the synthesizer and the
 * UI never have to deal with an unrepresentable state.
 *
 * @property frequencyHz Current frequency in hertz.
 * @property waveform Selected waveform.
 * @property stepHz Step of the minus/plus frequency buttons in hertz.
 */
data class GeneratorSettings(
    val frequencyHz: Float = DEFAULT_FREQUENCY_HZ,
    val waveform: Waveform = Waveform.Sine,
    val stepHz: Float = DEFAULT_STEP_HZ,
) {
    init {
        require(frequencyHz.isFinite() && frequencyHz in MIN_FREQUENCY_HZ..MAX_FREQUENCY_HZ) {
            "Frequency $frequencyHz Hz must be within $MIN_FREQUENCY_HZ..$MAX_FREQUENCY_HZ"
        }
        require(stepHz in STEP_OPTIONS) {
            "Step $stepHz Hz must be one of $STEP_OPTIONS"
        }
    }

    /**
     * Returns a copy with the frequency clamped to the supported range and
     * rounded to 0.1 Hz.
     *
     * @param value Requested frequency in hertz.
     */
    fun withFrequencyHz(value: Float): GeneratorSettings {
        val safe = if (value.isFinite()) value else DEFAULT_FREQUENCY_HZ
        val clamped = safe.coerceIn(MIN_FREQUENCY_HZ, MAX_FREQUENCY_HZ)
        val rounded = (clamped * 10f).roundToInt() / 10f
        return copy(frequencyHz = rounded.coerceIn(MIN_FREQUENCY_HZ, MAX_FREQUENCY_HZ))
    }

    companion object {
        /** Lowest supported frequency in hertz. */
        const val MIN_FREQUENCY_HZ = 20f

        /** Highest supported frequency in hertz. */
        const val MAX_FREQUENCY_HZ = 20_000f

        /** Default frequency in hertz. */
        const val DEFAULT_FREQUENCY_HZ = 440f

        /** Available steps of the minus/plus frequency buttons in hertz. */
        val STEP_OPTIONS: List<Float> = listOf(0.1f, 1f, 10f, 100f, 1_000f)

        /** Default frequency step in hertz. */
        const val DEFAULT_STEP_HZ = 1f
    }
}
