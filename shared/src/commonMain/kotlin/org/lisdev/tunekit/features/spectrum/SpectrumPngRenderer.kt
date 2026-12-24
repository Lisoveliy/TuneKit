package org.lisdev.tunekit.features.spectrum

import kotlin.math.roundToInt

/**
 * Rasterizes the waterfall plot area of the PNG export into ARGB pixels.
 *
 * The X axis uses the same Log/Linear column mapping as the on-screen map,
 * the Y axis spans the whole recording duration with the oldest rows at the
 * top and the newest rows at the bottom, and the color follows the same
 * black → gray → white palette below/above the locked floor. Rows are
 * decimated to the requested height: rows falling into the same output row
 * band are collapsed by taking the maximum per column (preserving peaks),
 * while bands without rows are interpolated between the neighboring rows.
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
    if (model.rows.isEmpty() || duration <= 0.0 || model.fftSize < 2 || model.sampleRate <= 0) {
        pixels.fill(SPECTRUM_MAP_BLACK)
        return pixels
    }
    val rows = model.rows
        .map { row ->
            val time = row.timeSeconds.coerceIn(0.0, duration)
            if (time == row.timeSeconds) row else row.copy(timeSeconds = time)
        }
        .sortedBy { it.timeSeconds }
    val columnMap = buildSpectrumColumnMap(
        width = width,
        fftSize = model.fftSize,
        sampleRate = model.sampleRate,
        scale = model.scale,
    )
    val rowCount = rows.size
    val reduced = Array(rowCount) { index ->
        val row = rows[index]
        ByteArray(width) { column -> columnMap.maxQuantizedLevel(column, row.levelsQ).toByte() }
    }
    val lut = buildSpectrumGrayLut(model.floorDb)
    val emptyBand = BooleanArray(height)
    val emptyTargetTime = DoubleArray(height)
    var search = 0
    for (py in 0 until height) {
        val t0 = duration * py / height
        val t1 = duration * (py + 1) / height
        // Rows in the half-open band [t0, t1) are collapsed by column max.
        while (search < rowCount && rows[search].timeSeconds < t0) search++
        var end = search
        while (end < rowCount && rows[end].timeSeconds < t1) end++
        val rowOffset = py * width
        if (end > search) {
            for (column in 0 until width) {
                var maxQ = 0
                for (r in search until end) {
                    val q = reduced[r][column].toInt() and 0xFF
                    if (q > maxQ) maxQ = q
                }
                pixels[rowOffset + column] = lut[maxQ]
            }
        } else {
            emptyBand[py] = true
            emptyTargetTime[py] = (t0 + t1) * 0.5
        }
        search = end
    }
    for (py in 0 until height) {
        if (!emptyBand[py]) continue
        val t = emptyTargetTime[py]
        val rowOffset = py * width
        if (t <= rows[0].timeSeconds) {
            val first = reduced[0]
            fillInterpolatedRow(pixels, rowOffset, width, first, first, 0f, lut)
            continue
        }
        if (t >= rows[rowCount - 1].timeSeconds) {
            val last = reduced[rowCount - 1]
            fillInterpolatedRow(pixels, rowOffset, width, last, last, 0f, lut)
            continue
        }
        var low = 0
        var high = rowCount - 1
        while (low + 1 < high) {
            val mid = (low + high) ushr 1
            if (rows[mid].timeSeconds <= t) low = mid else high = mid
        }
        val before = rows[low].timeSeconds
        val after = rows[high].timeSeconds
        val fraction = if (after > before) {
            ((t - before) / (after - before)).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }
        fillInterpolatedRow(
            pixels,
            rowOffset,
            width,
            reduced[low],
            reduced[high],
            fraction,
            lut,
        )
    }
    return pixels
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
