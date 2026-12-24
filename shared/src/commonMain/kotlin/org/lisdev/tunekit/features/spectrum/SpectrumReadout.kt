package org.lisdev.tunekit.features.spectrum

import kotlinx.collections.immutable.PersistentList
import org.lisdev.tunekit.core.dsp.SPECTRUM_FLOOR_DB
import org.lisdev.tunekit.core.dsp.SPECTRUM_MAX_FREQUENCY_HZ
import org.lisdev.tunekit.core.dsp.SPECTRUM_MIN_FREQUENCY_HZ
import org.lisdev.tunekit.core.dsp.dequantizeDbfs
import org.lisdev.tunekit.core.dsp.interpolateLevelDb
import org.lisdev.tunekit.core.settings.SpectrumViewMode
import kotlin.math.abs
import kotlin.math.floor

/** Frequency tolerance below which two taps count as the same point. */
internal const val CURSOR_FREQUENCY_EPSILON_HZ: Float = 1e-3f

/** Timestamp tolerance for matching a map cursor to a stored row. */
internal const val CURSOR_TIME_EPSILON_SECONDS: Double = 1e-4

/**
 * Clamps a cursor frequency into the analyzed 20 Hz – 20 kHz band.
 *
 * @param frequencyHz Requested frequency in hertz.
 * @return Finite frequency inside the analyzer band.
 */
internal fun clampCursorFrequency(frequencyHz: Float): Float {
    if (!frequencyHz.isFinite()) return SPECTRUM_MIN_FREQUENCY_HZ
    return frequencyHz.coerceIn(SPECTRUM_MIN_FREQUENCY_HZ, SPECTRUM_MAX_FREQUENCY_HZ)
}

/**
 * Returns the timestamp of the stored row closest to [timeSeconds].
 *
 * @param rows Rows ordered from oldest to newest.
 * @param timeSeconds Query time in seconds.
 * @return Closest row timestamp or `null` when the history is empty.
 */
internal fun nearestMapRowTime(
    rows: PersistentList<SpectrumMapRow>,
    timeSeconds: Double,
): Double? {
    if (rows.isEmpty()) return null
    var low = 0
    var high = rows.size
    while (low < high) {
        val mid = (low + high) ushr 1
        if (rows[mid].timestampSeconds < timeSeconds) {
            low = mid + 1
        } else {
            high = mid
        }
    }
    if (low <= 0) return rows[0].timestampSeconds
    if (low >= rows.size) return rows[rows.size - 1].timestampSeconds
    val before = rows[low - 1].timestampSeconds
    val after = rows[low].timestampSeconds
    return if (timeSeconds - before <= after - timeSeconds) before else after
}

/**
 * Finds the stored row with the timestamp closest to [timeSeconds] within
 * [epsilon].
 *
 * @param rows Rows ordered from oldest to newest.
 * @param timeSeconds Target row timestamp.
 * @param epsilon Allowed timestamp difference in seconds.
 * @return Matching row or `null` when it is no longer in the history.
 */
internal fun findMapRowAtTime(
    rows: PersistentList<SpectrumMapRow>,
    timeSeconds: Double,
    epsilon: Double = CURSOR_TIME_EPSILON_SECONDS,
): SpectrumMapRow? {
    if (rows.isEmpty()) return null
    var low = 0
    var high = rows.size
    while (low < high) {
        val mid = (low + high) ushr 1
        if (rows[mid].timestampSeconds < timeSeconds) {
            low = mid + 1
        } else {
            high = mid
        }
    }
    var bestIndex = -1
    var bestDelta = epsilon
    if (low < rows.size) {
        val delta = abs(rows[low].timestampSeconds - timeSeconds)
        if (delta <= bestDelta) {
            bestDelta = delta
            bestIndex = low
        }
    }
    if (low > 0) {
        val delta = abs(rows[low - 1].timestampSeconds - timeSeconds)
        if (delta <= bestDelta) {
            bestIndex = low - 1
        }
    }
    return if (bestIndex >= 0) rows[bestIndex] else null
}

/**
 * Interpolates the level of a quantized map row at a frequency, blending
 * neighboring bins in dB.
 *
 * @param row Quantized map row.
 * @param frequencyHz Query frequency in hertz.
 * @param fftSize FFT size the row was captured with.
 * @param sampleRate Sample rate in hertz.
 * @return Interpolated level in dBFS.
 */
internal fun mapRowLevelDbAt(
    row: SpectrumMapRow,
    frequencyHz: Float,
    fftSize: Int,
    sampleRate: Int,
): Float {
    if (fftSize < 2 || sampleRate <= 0) return SPECTRUM_FLOOR_DB
    val binCount = fftSize / 2 + 1
    if (row.levelsQ.size < binCount) return SPECTRUM_FLOOR_DB
    if (!frequencyHz.isFinite()) return SPECTRUM_FLOOR_DB
    val nyquist = sampleRate / 2f
    val position = frequencyHz.coerceIn(0f, nyquist) * fftSize / sampleRate
    if (!position.isFinite()) return SPECTRUM_FLOOR_DB
    val low = floor(position).toInt().coerceIn(0, binCount - 1)
    val high = (low + 1).coerceAtMost(binCount - 1)
    val fraction = (position - low).coerceIn(0f, 1f)
    val a = dequantizeDbfs(row.levelsQ[low].toInt() and 0xFF)
    val b = dequantizeDbfs(row.levelsQ[high].toInt() and 0xFF)
    return a + (b - a) * fraction
}

/**
 * Computes the live cursor readout from the current frame and map history.
 *
 * @param cursor Active cursor selection.
 * @param viewMode Current display mode.
 * @param levelsDb Current frame levels.
 * @param fftSizeSamples FFT size of the current frame.
 * @param sampleRate Sample rate of the current frame.
 * @param rows Current map history rows.
 * @return Cursor readout for the given selection.
 */
internal fun computeCursorReadout(
    cursor: SpectrumCursor,
    viewMode: SpectrumViewMode,
    levelsDb: FloatArray,
    fftSizeSamples: Int,
    sampleRate: Int,
    rows: PersistentList<SpectrumMapRow>,
): SpectrumCursorReadout {
    val frameLevel = if (
        viewMode != SpectrumViewMode.Map &&
        levelsDb.isNotEmpty() &&
        fftSizeSamples >= 2 &&
        sampleRate > 0
    ) {
        interpolateLevelDb(levelsDb, cursor.frequencyHz, fftSizeSamples, sampleRate)
    } else {
        null
    }
    var mapLevel: Float? = null
    var mapAge: Float? = null
    val mapTime = cursor.mapTimeSeconds
    if (mapTime != null && rows.isNotEmpty() && fftSizeSamples >= 2 && sampleRate > 0) {
        val row = findMapRowAtTime(rows, mapTime)
        if (row != null) {
            mapLevel = mapRowLevelDbAt(row, cursor.frequencyHz, fftSizeSamples, sampleRate)
            val newest = rows.last().timestampSeconds
            mapAge = (newest - row.timestampSeconds).coerceAtLeast(0.0).toFloat()
        }
    }
    return SpectrumCursorReadout(
        frameLevelDb = frameLevel,
        mapLevelDb = mapLevel,
        mapRowAgeSeconds = mapAge,
    )
}
