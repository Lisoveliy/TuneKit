package org.lisdev.tunekit.features.spectrum

import org.lisdev.tunekit.core.settings.SpectrumDbfsScale
import org.lisdev.tunekit.core.settings.SpectrumSettings
import kotlin.math.ln

/**
 * Reference distance in dB used by the logarithmic dBFS scale mapping.
 * The mapping is `ln(1 + |dBFS| / reference) / ln(1 + |floor| / reference)`:
 * small distances from 0 dBFS are expanded, distances toward the floor are
 * compressed, and the result stays finite and monotonic all the way to
 * 0 dBFS.
 */
internal const val DBFS_LOG_REFERENCE_DB: Float = 1f

/**
 * Maps a level in dBFS to a normalized vertical position on the level axis:
 * `0` at 0 dBFS (top) and `1` at the floor (bottom).
 *
 * For [SpectrumDbfsScale.Linear] the position is linear in dBFS. For
 * [SpectrumDbfsScale.Logarithmic] the distance from 0 dBFS is mapped through
 * a logarithmic curve, expanding the range near full scale and compressing
 * the range near the floor. The scale is used consistently by the spectrum
 * graph, the waterfall color lookup table and the PNG export.
 *
 * @param levelDb Level in dBFS.
 * @param floorDb Bottom of the dBFS scale.
 * @param scale Layout of the dBFS scale.
 * @return Normalized position from `0` (0 dBFS) to `1` (floor).
 */
internal fun dbfsPosition(
    levelDb: Float,
    floorDb: Float,
    scale: SpectrumDbfsScale,
): Float {
    val floor = floorDb.coerceIn(SpectrumSettings.FLOOR_MIN_DB, SpectrumSettings.FLOOR_MAX_DB)
    val level = levelDb
        .let { if (it.isFinite()) it else floor }
        .coerceIn(floor, 0f)
    return when (scale) {
        SpectrumDbfsScale.Linear -> ((0f - level) / (0f - floor)).coerceIn(0f, 1f)

        SpectrumDbfsScale.Logarithmic -> {
            val floorMagnitude = (0f - floor).toDouble()
            val levelMagnitude = (0f - level).toDouble()
            if (floorMagnitude <= 0.0) {
                0f
            } else {
                val numerator = ln(1.0 + levelMagnitude / DBFS_LOG_REFERENCE_DB)
                val denominator = ln(1.0 + floorMagnitude / DBFS_LOG_REFERENCE_DB)
                (numerator / denominator).toFloat().coerceIn(0f, 1f)
            }
        }
    }
}
