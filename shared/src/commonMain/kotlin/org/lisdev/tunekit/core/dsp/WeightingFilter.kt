package org.lisdev.tunekit.core.dsp

/**
 * Frequency weighting curve of a sound level meter according to IEC 61672-1.
 */
enum class FrequencyWeighting {
    /** A-weighting: approximates the frequency response of the human ear at low and medium levels. */
    A,

    /** C-weighting: flatter curve with roll-off at both ends, used for low-frequency and loud events. */
    C,

    /** Z-weighting: nominally flat response with DC and infrasonic content removed. */
    Z,
}

/**
 * Time-domain frequency weighting filter of the sound level meter.
 *
 * The filter is a cascade of second-order sections implemented in transposed
 * direct form II with double-precision state. Its coefficients are designed
 * for the fixed 44.1 kHz sample rate of [org.lisdev.tunekit.core.audio.AudioFormatSpec]
 * and fitted to the IEC 61672-1 third-octave magnitude table with 0 dB at
 * 1 kHz:
 *
 * - [FrequencyWeighting.A] is a three-section cascade (four zeros at DC and
 *   two additional zeros fitted for the 44.1 kHz digital domain);
 * - [FrequencyWeighting.C] is a two-section cascade;
 * - [FrequencyWeighting.Z] is a second-order Butterworth high-pass at 10 Hz
 *   that removes the DC offset and infrasonic rumble while staying flat in
 *   the 20 Hz – 20 kHz band.
 *
 * One instance must not be shared between channels: each captured channel
 * owns its own filter state. The class is not thread-safe.
 *
 * @param weighting Selected frequency weighting curve.
 */
class WeightingFilter(val weighting: FrequencyWeighting) {

    /** Cascaded second-order sections configured for [weighting]. */
    private val sections: Array<Biquad> = when (weighting) {
        FrequencyWeighting.A -> arrayOf(
            Biquad(0.597036557143, -1.194073114286, 0.597036557143, -1.994862444665, 0.994869043283),
            Biquad(1.0, -2.0, 1.0, -1.891620702640, 0.893203476539),
            Biquad(1.0, 0.996838130935, 0.248421564822, 0.161759561994, 0.006541538974),
        )

        FrequencyWeighting.C -> arrayOf(
            Biquad(0.542158957254, -1.084317914509, 0.542158957254, -1.994143420291, 0.994151995173),
            Biquad(1.0, 0.360613675419, 0.032510555725, -0.265041631224, 0.017561766570),
        )

        FrequencyWeighting.Z -> arrayOf(
            Biquad(0.998993050865, -1.997986101730, 0.998993050865, -1.997985087784, 0.997987115677),
        )
    }

    /** Clears the filter state so the next sample starts from silence. */
    fun reset() {
        for (section in sections) {
            section.reset()
        }
    }

    /**
     * Filters one input sample.
     *
     * @param sample Input sample normalized to `-1..1`.
     * @return Frequency-weighted sample.
     */
    fun process(sample: Double): Double {
        var value = sample
        for (section in sections) {
            value = section.process(value)
        }
        return value
    }

    /**
     * Transposed direct form II biquad section with unity leading
     * denominator coefficient.
     *
     * @param b0 Feed-forward coefficient of the current input.
     * @param b1 Feed-forward coefficient of the previous input.
     * @param b2 Feed-forward coefficient of the input two samples ago.
     * @param a1 Feedback coefficient of the previous output.
     * @param a2 Feedback coefficient of the output two samples ago.
     */
    private class Biquad(
        private val b0: Double,
        private val b1: Double,
        private val b2: Double,
        private val a1: Double,
        private val a2: Double,
    ) {
        private var s1: Double = 0.0
        private var s2: Double = 0.0

        fun reset() {
            s1 = 0.0
            s2 = 0.0
        }

        fun process(x: Double): Double {
            val y = b0 * x + s1
            s1 = b1 * x - a1 * y + s2
            s2 = b2 * x - a2 * y
            return y
        }
    }
}
