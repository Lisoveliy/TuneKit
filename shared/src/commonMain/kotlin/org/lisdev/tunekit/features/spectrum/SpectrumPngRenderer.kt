package org.lisdev.tunekit.features.spectrum

import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Rasterizes the waterfall plot area of the PNG export into ARGB pixels.
 *
 * The X axis uses the same Log/Linear column mapping as the on-screen map,
 * the Y axis spans the whole recording duration with the oldest rows at the
 * top and the newest rows at the bottom, and the color follows the same
 * black → gray → white palette below/above the locked floor. Rows are read
 * chronologically from [SpectrumPngModel.rows] one at a time and reduced to
 * the output columns on the fly, so memory use is O(width) regardless of the
 * recording length. Rows falling into the same output row band are collapsed
 * by taking the maximum per column (preserving peaks), while bands without
 * rows are interpolated between the neighboring rows.
 *
 * @param model Recorded waterfall model.
 * @param width Output plot width in pixels.
 * @param height Output plot height in pixels.
 * @return Row-major ARGB pixels of `width * height` entries.
 */
internal fun renderSpectrumPngMapPixels(
    model: SpectrumPngModel,
    width: Int,
    height: Int,
): IntArray {
    require(width > 0 && height > 0) { "PNG plot size must be positive: ${width}x$height" }
    val pixels = IntArray(width * height)
    val duration = model.durationSeconds.toDouble().let { if (it > 0.0 && it.isFinite()) it else 0.0 }
    val rowCount = model.rows.rowCount
    if (rowCount == 0 || duration <= 0.0 || model.fftSize < 2 || model.sampleRate <= 0) {
        pixels.fill(SPECTRUM_MAP_BLACK)
        return pixels
    }
    val columnMap = buildSpectrumColumnMap(
        width = width,
        fftSize = model.fftSize,
        sampleRate = model.sampleRate,
        scale = model.scale,
    )
    val lut = buildSpectrumGrayLut(model.floorDb, model.dbfsScale)
    val rowColumns = ByteArray(width)
    val bandMax = ByteArray(width)
    val lastRowColumns = ByteArray(width)
    var hasRows = false
    var currentBand = -1
    var lastRowTime = 0.0

    for (index in 0 until rowCount) {
        val row = model.rows.row(index)
        val time = row.timeSeconds.let { if (it.isFinite()) it.coerceIn(0.0, duration) else 0.0 }
        for (column in 0 until width) {
            rowColumns[column] = columnMap.maxQuantizedLevel(column, row.levelsQ).toByte()
        }
        val band = floor(time / duration * height).toInt().coerceIn(0, height - 1)
        when {
            !hasRows -> {
                for (before in 0 until band) {
                    fillRow(pixels, before * width, width, rowColumns, lut)
                }
                rowColumns.copyInto(bandMax, 0, 0, width)
                rowColumns.copyInto(lastRowColumns, 0, 0, width)
                currentBand = band
                lastRowTime = time
                hasRows = true
            }

            band == currentBand -> {
                for (column in 0 until width) {
                    val candidate = rowColumns[column].toInt() and 0xFF
                    if (candidate > (bandMax[column].toInt() and 0xFF)) {
                        bandMax[column] = rowColumns[column]
                    }
                }
                rowColumns.copyInto(lastRowColumns, 0, 0, width)
                lastRowTime = time
            }

            else -> {
                fillRow(pixels, currentBand * width, width, bandMax, lut)
                val span = time - lastRowTime
                for (emptyBand in (currentBand + 1) until band) {
                    val targetTime = duration * (emptyBand + 0.5) / height
                    val fraction = if (span > 0.0) {
                        ((targetTime - lastRowTime) / span).toFloat().coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    fillInterpolatedRow(
                        pixels,
                        emptyBand * width,
                        width,
                        lastRowColumns,
                        rowColumns,
                        fraction,
                        lut,
                    )
                }
                rowColumns.copyInto(bandMax, 0, 0, width)
                rowColumns.copyInto(lastRowColumns, 0, 0, width)
                currentBand = band
                lastRowTime = time
            }
        }
    }
    if (!hasRows) {
        pixels.fill(SPECTRUM_MAP_BLACK)
        return pixels
    }
    fillRow(pixels, currentBand * width, width, bandMax, lut)
    for (after in (currentBand + 1) until height) {
        fillRow(pixels, after * width, width, lastRowColumns, lut)
    }
    return pixels
}

/** Fills one output row from reduced quantized columns. */
private fun fillRow(
    pixels: IntArray,
    rowOffset: Int,
    width: Int,
    columns: ByteArray,
    lut: IntArray,
) {
    for (column in 0 until width) {
        val q = columns[column].toInt() and 0xFF
        pixels[rowOffset + column] = lut[q]
    }
}

/** Fills one output row blending two reduced rows. */
private fun fillInterpolatedRow(
    pixels: IntArray,
    rowOffset: Int,
    width: Int,
    before: ByteArray,
    after: ByteArray,
    fraction: Float,
    lut: IntArray,
) {
    for (column in 0 until width) {
        val a = before[column].toInt() and 0xFF
        val b = after[column].toInt() and 0xFF
        val q = (a + (b - a) * fraction).roundToInt().coerceIn(0, 255)
        pixels[rowOffset + column] = lut[q]
    }
}
