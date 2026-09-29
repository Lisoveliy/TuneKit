package org.lisdev.tunekit.core.dsp

import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Frame-wise automatic gain control for the analysis pipeline.
 *
 * Faint tones suffer from PCM quantization (few effective bits) which
 * shallows the dips of the YIN normalized difference and degrades the
 * estimate. The controller lifts each frame towards [targetRms] so that the
 * extractor always works on a well-scaled signal: the desired gain is the
 * ratio of the target level to the measured frame RMS, clamped to
 * `minimumGain..maximumGain`, and it is smoothed across frames with a fast
 * attack and a slow release (the asymmetry keeps the gain steady during a
 * sustained note while still snapping up quickly for a quiet one).
 *
 * A silent frame (zero RMS) does not move the gain, so background noise is
 * never pumped up while nothing is played. The caller is expected to stop
 * feeding the controller during silence; the gain then simply holds its
 * last value and the controller keeps being reproducible and testable
 * without any audio dependency.
 *
 * @param targetRms RMS level the output is scaled towards.
 * @param maximumGain Upper bound of the applied gain; caps how far silent
 * passages can drive the gain up.
 * @param minimumGain Lower bound of the applied gain (unity by default —
 * loud signals are never attenuated).
 * @param attackTauSeconds Time constant of the gain rise in seconds.
 * @param releaseTauSeconds Time constant of the gain fall in seconds.
 */
class AutomaticGainControl(
    private val targetRms: Float = TARGET_RMS,
    private val maximumGain: Float = MAXIMUM_GAIN,
    private val minimumGain: Float = MINIMUM_GAIN,
    private val attackTauSeconds: Float = ATTACK_TAU_SECONDS,
    private val releaseTauSeconds: Float = RELEASE_TAU_SECONDS,
) {

    /** Gain applied to the last processed frame; starts at [minimumGain]. */
    var gain: Float = minimumGain
        private set

    /**
     * Scales the given frame towards [targetRms] and returns it.
     *
     * @param samples Mono PCM frame normalized to `-1f..1f`.
     * @param frameDurationSeconds Duration of one analysis frame in seconds,
     * converting the attack/release time constants into per-frame smoothing
     * factors.
     * @return The scaled frame. When unity gain is applied the input array
     * is returned as-is; the caller must copy it if the buffer is reused.
     */
    fun process(samples: FloatArray, frameDurationSeconds: Float): FloatArray {
        val level = rms(samples)
        if (level > 0f) {
            val desired = (targetRms / level).coerceIn(minimumGain, maximumGain)
            val tau = if (desired > gain) attackTauSeconds else releaseTauSeconds
            val alpha = 1f - exp(-frameDurationSeconds / tau)
            gain = alpha * desired + (1f - alpha) * gain
        }
        if (gain == minimumGain) return samples
        return FloatArray(samples.size) { samples[it] * gain }
    }

    /** Root mean square of the frame, the input level estimate. */
    private fun rms(samples: FloatArray): Float {
        var sum = 0.0
        for (sample in samples) {
            sum += sample.toDouble() * sample
        }
        return sqrt(sum / samples.size).toFloat()
    }

    companion object {
        /** Target RMS of the amplified frame. */
        const val TARGET_RMS = 0.2f

        /** Upper bound of the applied gain (about +32 dB). */
        const val MAXIMUM_GAIN = 40f

        /** Lower bound of the applied gain; loud frames are not attenuated. */
        const val MINIMUM_GAIN = 1f

        /** Gain rise time constant in seconds. */
        const val ATTACK_TAU_SECONDS = 0.02f

        /** Gain fall time constant in seconds. */
        const val RELEASE_TAU_SECONDS = 0.2f
    }
}
