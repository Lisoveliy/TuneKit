package org.lisdev.tunekit.core.dsp

import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Quantizes a dBFS level into an unsigned byte for compact waterfall
 * storage.
 *
 * The level is clamped into [floorDb]..[ceilingDb] and mapped linearly onto
 * `0..255`; non-finite values map to the floor (`0`) or the ceiling (`255`).
 *
 * @param levelDb Level in dBFS.
 * @param floorDb Lower bound of the encoding range.
 * @param ceilingDb Upper bound of the encoding range.
 * @return Quantized value in `0..255`.
 */
fun quantizeDbfs(
    levelDb: Float,
    floorDb: Float = SPECTRUM_FLOOR_DB,
    ceilingDb: Float = SPECTRUM_CEILING_DB,
): Int {
    require(ceilingDb > floorDb) { "Ceiling must exceed floor" }
    if (levelDb.isNaN()) return 0
    val fraction = ((levelDb - floorDb) / (ceilingDb - floorDb)).coerceIn(0f, 1f)
    return (fraction * 255f).roundToInt().coerceIn(0, 255)
}

/**
 * Decodes a value produced by [quantizeDbfs] back to dBFS.
 *
 * @param quantized Quantized value; values outside `0..255` are clamped.
 * @param floorDb Lower bound of the encoding range.
 * @param ceilingDb Upper bound of the encoding range.
 * @return Decoded level in dBFS.
 */
fun dequantizeDbfs(
    quantized: Int,
    floorDb: Float = SPECTRUM_FLOOR_DB,
    ceilingDb: Float = SPECTRUM_CEILING_DB,
): Float {
    require(ceilingDb > floorDb) { "Ceiling must exceed floor" }
    val clamped = quantized.coerceIn(0, 255)
    return floorDb + (clamped / 255f) * (ceilingDb - floorDb)
}

/**
 * Number of rows a [WaterfallHistory] needs to cover the requested history
 * duration at the given hop.
 *
 * @param sampleRate Sample rate in hertz.
 * @param hopSamples Samples between consecutive analysis frames.
 * @param historySeconds Requested history duration in seconds.
 * @return Capacity with two spare rows for fractional scrolling.
 */
fun waterfallCapacityRows(
    sampleRate: Int,
    hopSamples: Int,
    historySeconds: Float,
): Int {
    require(sampleRate > 0) { "Sample rate must be positive: $sampleRate" }
    require(hopSamples > 0) { "Hop must be positive: $hopSamples" }
    require(historySeconds > 0f && historySeconds.isFinite()) {
        "History duration must be positive: $historySeconds"
    }
    return ceil(historySeconds.toDouble() * sampleRate / hopSamples).toInt() + 2
}

/**
 * Ring buffer of waterfall rows: quantized spectrum frames with monotonic
 * timestamps.
 *
 * Rows are stored oldest-first for chronological access while the underlying
 * buffer overwrites the oldest row when full. Levels are quantized to one
 * byte per bin (about 0.47 dB step over the -120..0 dBFS range), which keeps
 * 30 seconds of history under about three megabytes for every FFT size
 * offered by the tool.
 *
 * @param binCount Number of spectrum bins per row.
 * @param capacityRows Maximum number of rows kept in memory.
 * @param floorDb Lower bound of the level encoding.
 * @param ceilingDb Upper bound of the level encoding.
 */
class WaterfallHistory(
    val binCount: Int,
    val capacityRows: Int,
    private val floorDb: Float = SPECTRUM_FLOOR_DB,
    private val ceilingDb: Float = SPECTRUM_CEILING_DB,
) {

    init {
        require(binCount > 0) { "Bin count must be positive: $binCount" }
        require(capacityRows > 0) { "Capacity must be positive: $capacityRows" }
        require(ceilingDb > floorDb) { "Ceiling must exceed floor" }
        require(binCount.toLong() * capacityRows <= Int.MAX_VALUE) {
            "Waterfall buffer is too large: $binCount x $capacityRows"
        }
    }

    /** Quantized levels, `capacityRows * binCount` bytes. */
    private val data = ByteArray(binCount * capacityRows)

    /** Timestamp of each physical row, seconds. */
    private val timestamps = DoubleArray(capacityRows)

    /** Physical slot where the next row is written. */
    private var writePos = 0

    /** Number of rows currently stored. */
    var rowCount: Int = 0
        private set

    /** Timestamp of the oldest stored row, or `null` when empty. */
    val oldestTimeSeconds: Double?
        get() = if (rowCount == 0) null else timestamps[physicalIndex(0)]

    /** Timestamp of the newest stored row, or `null` when empty. */
    val newestTimeSeconds: Double?
        get() = if (rowCount == 0) null else timestamps[physicalIndex(rowCount - 1)]

    /** Drops all stored rows. */
    fun clear() {
        rowCount = 0
        writePos = 0
    }

    /**
     * Appends one spectrum frame.
     *
     * @param levelsDb Levels in dBFS, at least [binCount] entries.
     * @param timeSeconds Monotonic frame time in seconds; must not be older
     * than the newest stored row.
     */
    fun addRow(levelsDb: FloatArray, timeSeconds: Double) {
        require(levelsDb.size >= binCount) {
            "Levels have ${levelsDb.size} bins, expected $binCount"
        }
        require(timeSeconds.isFinite()) { "Row time must be finite: $timeSeconds" }
        val newest = newestTimeSeconds
        require(newest == null || timeSeconds >= newest) {
            "Row time $timeSeconds is older than the newest row $newest"
        }
        val offset = writePos * binCount
        for (bin in 0 until binCount) {
            data[offset + bin] = quantizeDbfs(levelsDb[bin], floorDb, ceilingDb).toByte()
        }
        timestamps[writePos] = timeSeconds
        writePos = (writePos + 1) % capacityRows
        if (rowCount < capacityRows) rowCount++
    }

    /**
     * Timestamp of the row at chronological index `0` (oldest) to
     * `rowCount - 1` (newest).
     *
     * @param index Chronological row index.
     */
    fun rowTimeSeconds(index: Int): Double {
        require(index in 0 until rowCount) { "Row index out of range: $index" }
        return timestamps[physicalIndex(index)]
    }

    /**
     * Decoded level of one bin of a stored row.
     *
     * @param index Chronological row index.
     * @param bin Bin index.
     * @return Level in dBFS, quantized to the storage step.
     */
    fun rowLevelDb(index: Int, bin: Int): Float {
        require(index in 0 until rowCount) { "Row index out of range: $index" }
        require(bin in 0 until binCount) { "Bin index out of range: $bin" }
        val physical = physicalIndex(index)
        val value = data[physical * binCount + bin].toInt() and 0xFF
        return dequantizeDbfs(value, floorDb, ceilingDb)
    }

    /**
     * Copies a stored row decoded back to dBFS.
     *
     * @param index Chronological row index.
     * @param outputDb Destination array of at least [binCount] entries.
     */
    fun copyRowDb(index: Int, outputDb: FloatArray) {
        require(index in 0 until rowCount) { "Row index out of range: $index" }
        require(outputDb.size >= binCount) {
            "Output has ${outputDb.size} bins, expected $binCount"
        }
        val physical = physicalIndex(index)
        val offset = physical * binCount
        for (bin in 0 until binCount) {
            val value = data[offset + bin].toInt() and 0xFF
            outputDb[bin] = dequantizeDbfs(value, floorDb, ceilingDb)
        }
    }

    /**
     * Returns the chronological index of the first row whose timestamp is
     * at or after [timeSeconds], or [rowCount] when every row is older.
     *
     * @param timeSeconds Query time in seconds.
     */
    fun firstRowAtOrAfter(timeSeconds: Double): Int {
        var low = 0
        var high = rowCount
        while (low < high) {
            val mid = (low + high) ushr 1
            if (timestamps[physicalIndex(mid)] < timeSeconds) {
                low = mid + 1
            } else {
                high = mid
            }
        }
        return low
    }

    /**
     * Returns the chronological index of the row closest in time to
     * [timeSeconds], or `null` when the history is empty.
     *
     * @param timeSeconds Query time in seconds.
     */
    fun nearestRowIndex(timeSeconds: Double): Int? {
        if (rowCount == 0) return null
        val after = firstRowAtOrAfter(timeSeconds)
        if (after <= 0) return 0
        if (after >= rowCount) return rowCount - 1
        val earlier = after - 1
        val earlierDelta = timeSeconds - rowTimeSeconds(earlier)
        val laterDelta = rowTimeSeconds(after) - timeSeconds
        return if (earlierDelta <= laterDelta) earlier else after
    }

    /** Chronological index to physical slot in the ring. */
    private fun physicalIndex(index: Int): Int {
        val start = if (rowCount < capacityRows) 0 else writePos
        val physical = start + index
        return if (physical >= capacityRows) physical - capacityRows else physical
    }
}
