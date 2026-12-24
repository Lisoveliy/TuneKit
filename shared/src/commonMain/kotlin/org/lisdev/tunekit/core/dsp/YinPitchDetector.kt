package org.lisdev.tunekit.core.dsp

/**
 * [PitchDetector] adapter over the YIN estimator [Yin].
 *
 * Translates the detailed [YinEstimate] diagnostics into the generic
 * [PitchAnalysis] contract: the continuation dip and the full-search dip
 * become candidates with `quality = 1 - normalizedDifference`, and the
 * expected fundamental support becomes [PitchAnalysis.expectedPitchPresent].
 *
 * @param windowSize Analysis window length in samples.
 * @param threshold Absolute threshold of the normalized difference for a
 * full-search dip.
 */
class YinPitchDetector(
    override val windowSize: Int = Yin.DEFAULT_WINDOW_SIZE,
    threshold: Float = Yin.DEFAULT_THRESHOLD,
) : PitchDetector {

    private val yin = Yin(windowSize = windowSize, threshold = threshold)

    override fun analyze(
        samples: FloatArray,
        sampleRate: Int,
        expectedFrequencyHz: Float?,
    ): PitchAnalysis {
        val estimate = yin.findEstimate(
            samples = samples,
            sampleRate = sampleRate,
            continuationFrequencyHz = expectedFrequencyHz,
        ) ?: return PitchAnalysis()
        val expectedPresent = hasPitchFundamentalSupport(estimate.continuationFundamentalSupport)
        val continuationFrequency = estimate.continuationFrequencyHz
        val continuationQuality = estimate.continuationDipValue?.let(::qualityOf)
        val continuation = if (continuationFrequency != null && continuationQuality != null) {
            PitchCandidate(continuationFrequency, continuationQuality)
        } else {
            null
        }
        val primaryFrequency = estimate.frequencyHz
        val primaryQuality = estimate.dipValue?.let(::qualityOf)
        val primary = if (primaryFrequency != null && primaryQuality != null) {
            PitchCandidate(primaryFrequency, primaryQuality)
        } else {
            null
        }
        return PitchAnalysis(
            primary = primary,
            continuation = continuation,
            expectedPitchPresent = expectedPresent,
        )
    }

    /** Converts a normalized difference into a `0..1` confidence. */
    private fun qualityOf(normalizedDifference: Float): Float =
        (1f - normalizedDifference).coerceIn(0f, 1f)
}
