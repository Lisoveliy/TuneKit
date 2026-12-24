package org.lisdev.tunekit.features.spectrum

import org.lisdev.tunekit.core.dsp.quantizeDbfs
import kotlin.math.roundToInt

/** Fully opaque black ARGB pixel used below the map color floor. */
internal const val SPECTRUM_MAP_BLACK: Int = 0xFF000000.toInt()

/**
 * Builds the 256-entry monochrome lookup table of the waterfall map.
 *
 * Quantized levels at or below the floor map to opaque black; levels from
 * the floor to 0 dBFS map linearly to a gray ramp from black to white with
 * full alpha.
 *
 * @param floorDb Bottom of the dBFS color scale.
 * @return ARGB colors indexed by quantized level `0..255`.
 */
internal fun buildSpectrumGrayLut(floorDb: Float): IntArray {
    val floorQ = quantizeDbfs(floorDb)
    val span = (255 - floorQ).coerceAtLeast(1)
    return IntArray(256) { q ->
        if (q <= floorQ) {
            SPECTRUM_MAP_BLACK
        } else {
            val gray = (((q - floorQ).toFloat() / span) * 255f).roundToInt().coerceIn(0, 255)
            (0xFF shl 24) or (gray shl 16) or (gray shl 8) or gray
        }
    }
}
