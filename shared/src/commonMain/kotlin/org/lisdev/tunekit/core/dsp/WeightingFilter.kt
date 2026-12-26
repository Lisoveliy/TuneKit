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
 * in the digital domain for the fixed 44.1 kHz sample rate of
 * [org.lisdev.tunekit.core.audio.AudioFormatSpec] and fitted to the
 * IEC 61672-1 analog weighting curves with exactly 0 dB at 1 kHz:
 *
 * - [FrequencyWeighting.A] is a three-section cascade (four zeros at DC and
 *   two fitted zeros; deviation from the IEC curve ≤ 0.01 dB in the
 *   20 Hz – 16 kHz band and about 0.5 dB at 20 kHz near Nyquist);
 * - [FrequencyWeighting.C] is a two-section cascade with the same accuracy;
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
            Biquad(
                b0 = 0.638395312021,
                b1 = -1.276790624042,
                b2 = 0.638395312021,
                a1 = -1.994139652569,
                a2 = 0.994148245931,
            ),
            Biquad(
                b0 = 1.0,
                b1 = -2.0,
                b2 = 1.0,
                a1 = -1.885010798383,
                a2 = 0.886529729579,
            ),
            Biquad(
                b0 = 1.0,
                b1 = 0.020256248901,
                b2 = -0.108514134818,
                a1 = -0.602668128800,
                a2 = 0.095023027728,
            ),
        )

        FrequencyWeighting.C -> arrayOf(
            Biquad(
                b0 = 0.542168284450,
                b1 = -1.084336568900,
                b2 = 0.542168284450,
                a1 = -1.994138833704,
                a2 = 0.994147428123,
            ),
            Biquad(
                b0 = 1.0,
                b1 = 0.033509128759,
                b2 = -0.103837294640,
                a1 = -0.589464221443,
                a2 = 0.091423858885,
            ),
        )

        FrequencyWeighting.Z -> arrayOf(
            Biquad(
                b0 = 0.998993050865,
                b1 = -1.997986101730,
                b2 = 0.998993050865,
                a1 = -1.997985087784,
                a2 = 0.997987115677,
            ),
        )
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

        fun process(x: Double): Double {
            val y = b0 * x + s1
            s1 = b1 * x - a1 * y + s2
            s2 = b2 * x - a2 * y
            return y
        }
    }
}
