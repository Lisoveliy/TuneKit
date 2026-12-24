package org.lisdev.tunekit.features.spectrum

import kotlinx.collections.immutable.PersistentList
import org.lisdev.tunekit.core.audio.AudioFormatSpec
import org.lisdev.tunekit.core.dsp.FrequencyAxisScale
import org.lisdev.tunekit.core.dsp.quantizeDbfs
import kotlin.math.roundToInt

/**
 * One waterfall strip: a map row pre-reduced to the bitmap column
 * resolution and stored as absolute quantized dB levels (`0..255`).
 */
internal class SpectrumMapStrip(
    val timestampSeconds: Double,
    val columns: ByteArray,
)

/**
 * UI-side cache that turns the waterfall row history into ARGB pixels for
 * the map bitmap.
 *
 * Rows are reduced to per-column maximum quantized levels once when they
 * arrive; rendering then only interpolates between the two rows bracketing
 * each output pixel row and maps the level through a 256-entry grayscale
 * lookup table. That keeps fractional scrolling smooth without touching the
 * FFT-sized rows or allocating per frame.
 *
 * The cache is owned by the UI thread and reused across frames.
 */
internal class SpectrumMapRenderCache {

    private var cachedWidth = 0
    private var cachedFftSize = 0
    private var cachedScale: FrequencyAxisScale? = null
    private var columnMap: SpectrumColumnMap? = null
    private var strips = ArrayList<SpectrumMapStrip>()
    private var lastRow: SpectrumMapRow? = null
    private var lastRowCount = 0
    private val colorLut = IntArray(256)
    private var cachedFloorDb = Float.NaN
    private var bracketBefore = -1
    private var bracketAfter = -1
    private var bracketFraction = 0f

    /**
     * Synchronizes the cached strips with the current map rows and column
     * geometry.
     *
     * @param rows Current waterfall rows, oldest to newest.
     * @param width Column width of the bitmap in pixels.
     * @param fftSize FFT size of the rows.
     * @param scale Frequency axis scale.
     */
    fun update(
        rows: PersistentList<SpectrumMapRow>,
        width: Int,
        fftSize: Int,
        scale: FrequencyAxisScale,
    ) {
        val geometryChanged = width != cachedWidth || fftSize != cachedFftSize || scale != cachedScale
        if (geometryChanged) {
            cachedWidth = width
            cachedFftSize = fftSize
            cachedScale = scale
            columnMap = if (width > 0) {
                buildSpectrumColumnMap(
                    width = width,
                    fftSize = fftSize,
                    sampleRate = AudioFormatSpec.SAMPLE_RATE,
                    scale = scale,
                )
            } else {
                null
            }
            strips = ArrayList()
            lastRow = null
            lastRowCount = 0
        }
        val map = columnMap ?: return
        if (rows.isEmpty()) {
            strips.clear()
            lastRow = null
            lastRowCount = 0
            return
        }
        val newest = rows[rows.size - 1]
        if (lastRowCount == rows.size && lastRow === newest) return

        val previousNewestTime = lastRow?.timestampSeconds
        val needsRebuild = previousNewestTime == null ||
            rows.size < lastRowCount ||
            newest.timestampSeconds <= previousNewestTime
        if (needsRebuild) {
            strips.clear()
            for (index in 0 until rows.size) {
                strips.add(toStrip(rows[index], map))
            }
        } else {
            var index = rows.size - 1
            while (index > 0 && rows[index - 1].timestampSeconds > previousNewestTime) {
                index--
            }
            for (i in index until rows.size) {
                strips.add(toStrip(rows[i], map))
            }
        }

        // Drop strips that belong to rows already trimmed out of the history.
        val oldestTime = rows[0].timestampSeconds
        var drop = 0
        while (drop < strips.size && strips[drop].timestampSeconds < oldestTime - TIME_EPSILON) {
            drop++
        }
        if (drop > 0) {
            strips.subList(0, drop).clear()
        }
        if (strips.size > rows.size) {
            strips.subList(0, strips.size - rows.size).clear()
        }
        lastRow = newest
        lastRowCount = rows.size
    }

    /**
     * Renders the visible history into ARGB pixels.
     *
     * Pixel row 0 is the top (oldest visible time), the last row is the
     * bottom (newest). Levels below the floor are black; levels from the
     * floor to 0 dBFS map to a grayscale ramp from black to white.
     *
     * @param pixels Output buffer of at least `width * height` pixels.
     * @param width Bitmap width.
     * @param height Bitmap height.
     * @param newestDisplayTimeSeconds Virtual display time of the newest
     * edge of the map.
     * @param historySeconds Visible history duration.
     * @param floorDb Bottom of the dBFS color scale.
     */
    fun fillPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        newestDisplayTimeSeconds: Double,
        historySeconds: Float,
        floorDb: Float,
    ) {
        require(pixels.size >= width * height) { "Pixel buffer is too small" }
        if (width <= 0 || height <= 0) return
        if (floorDb != cachedFloorDb) {
            cachedFloorDb = floorDb
            rebuildColorLut(floorDb)
        }
        val history = historySeconds.coerceAtLeast(0.001f).toDouble()
        if (strips.isEmpty()) {
            for (i in 0 until width * height) {
                pixels[i] = BLACK
            }
            return
        }
        val lut = colorLut
        for (py in 0 until height) {
            val age = ((height - 1 - py) + 0.5) / height * history
            val targetTime = newestDisplayTimeSeconds - age
            val rowOffset = py * width
            if (!resolveBracket(targetTime)) {
                for (x in 0 until width) {
                    pixels[rowOffset + x] = BLACK
                }
                continue
            }
            val before = strips[bracketBefore]
            val after = strips[bracketAfter]
            when {
                bracketBefore == bracketAfter || bracketFraction <= 0f -> {
                    fillRow(pixels, rowOffset, width, before.columns, lut)
                }

                bracketFraction >= 1f -> {
                    fillRow(pixels, rowOffset, width, after.columns, lut)
                }

                else -> {
                    fillInterpolated(
                        pixels,
                        rowOffset,
                        width,
                        before.columns,
                        after.columns,
                        bracketFraction,
                        lut,
                    )
                }
            }
        }
    }

    /**
     * Locates the consecutive strips bracketing [targetTime] and stores the
     * result in the bracket fields.
     *
     * @return `true` when the time falls inside the stored history.
     */
    private fun resolveBracket(targetTime: Double): Boolean {
        if (strips.isEmpty()) return false
        val first = strips[0]
        val last = strips[strips.size - 1]
        if (targetTime < first.timestampSeconds - TIME_EPSILON) return false
        if (targetTime > last.timestampSeconds + TIME_EPSILON) return false
        val lastIndex = strips.size - 1
        if (lastIndex == 0 || targetTime <= first.timestampSeconds) {
            bracketBefore = 0
            bracketAfter = 0
            bracketFraction = 0f
            return true
        }
        if (targetTime >= last.timestampSeconds) {
            bracketBefore = lastIndex
            bracketAfter = lastIndex
            bracketFraction = 0f
            return true
        }
        var low = 0
        var high = lastIndex
        while (low + 1 < high) {
            val mid = (low + high) ushr 1
            if (strips[mid].timestampSeconds <= targetTime) {
                low = mid
            } else {
                high = mid
            }
        }
        val before = strips[low]
        val after = strips[high]
        val span = after.timestampSeconds - before.timestampSeconds
        bracketBefore = low
        bracketAfter = high
        bracketFraction = if (span > 0.0) {
            ((targetTime - before.timestampSeconds) / span).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }
        return true
    }

    /** Converts one row into a reduced strip. */
    private fun toStrip(row: SpectrumMapRow, map: SpectrumColumnMap): SpectrumMapStrip {
        val columns = ByteArray(map.width)
        for (column in 0 until map.width) {
            columns[column] = map.maxQuantizedLevel(column, row.levelsQ).toByte()
        }
        return SpectrumMapStrip(row.timestampSeconds, columns)
    }

    /** Fills one output pixel row from a single strip. */
    private fun fillRow(
        pixels: IntArray,
        rowOffset: Int,
        width: Int,
        columns: ByteArray,
        lut: IntArray,
    ) {
        for (x in 0 until width) {
            val q = columns[x].toInt() and 0xFF
            pixels[rowOffset + x] = lut[q]
        }
    }

    /** Fills one output pixel row by blending two strips. */
    private fun fillInterpolated(
        pixels: IntArray,
        rowOffset: Int,
        width: Int,
        before: ByteArray,
        after: ByteArray,
        fraction: Float,
        lut: IntArray,
    ) {
        for (x in 0 until width) {
            val a = before[x].toInt() and 0xFF
            val b = after[x].toInt() and 0xFF
            val q = (a + (b - a) * fraction).roundToInt().coerceIn(0, 255)
            pixels[rowOffset + x] = lut[q]
        }
    }

    /** Rebuilds the black-to-white grayscale LUT for the given floor. */
    private fun rebuildColorLut(floorDb: Float) {
        val floorQ = quantizeDbfs(floorDb)
        val span = (255 - floorQ).coerceAtLeast(1)
        for (q in 0..255) {
            if (q <= floorQ) {
                colorLut[q] = BLACK
            } else {
                val gray = (((q - floorQ).toFloat() / span) * 255f).roundToInt().coerceIn(0, 255)
                colorLut[q] = (0xFF shl 24) or (gray shl 16) or (gray shl 8) or gray
            }
        }
    }

    private companion object {
        const val BLACK = 0xFF000000.toInt()
        const val TIME_EPSILON = 1e-9
    }
}
