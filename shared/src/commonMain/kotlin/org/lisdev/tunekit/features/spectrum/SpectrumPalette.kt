package org.lisdev.tunekit.features.spectrum

import org.lisdev.tunekit.core.dsp.dequantizeDbfs
import org.lisdev.tunekit.core.settings.SpectrumDbfsScale
import kotlin.math.roundToInt

/** Fully opaque black ARGB pixel used below the map color floor. */
internal const val SPECTRUM_MAP_BLACK: Int = 0xFF000000.toInt()

/**
 * Builds the 256-entry monochrome lookup table of the waterfall map.
 *
 * Quantized levels at or below the floor map to opaque black; levels from
 * the floor to 0 dBFS map to a gray ramp from black to white with full alpha.
 * The level-to-brightness mapping follows the selected dBFS scale layout, so
 * the logarithmic scale expands the range near full scale in the colors as
 * well as on the graph and PNG export.
 *
 * @param floorDb Bottom of the dBFS color scale.
 * @param dbfsScale Layout of the dBFS scale.
 * @return ARGB colors indexed by quantized level `0..255`.
 */
internal fun buildSpectrumGrayLut(floorDb: Float, dbfsScale: SpectrumDbfsScale = SpectrumDbfsScale.Linear): IntArray =
    IntArray(256) { q ->
        val levelDb = dequantizeDbfs(q)
        if (levelDb <= floorDb) {
            SPECTRUM_MAP_BLACK
        } else {
            val position = dbfsPosition(levelDb, floorDb, dbfsScale)
            val gray = ((1f - position) * 255f).roundToInt().coerceIn(0, 255)
            (0xFF shl 24) or (gray shl 16) or (gray shl 8) or gray
        }
    }
