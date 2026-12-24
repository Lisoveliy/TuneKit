package org.lisdev.tunekit.features.spectrum

import org.lisdev.tunekit.core.dsp.FrequencyAxis
import org.lisdev.tunekit.core.dsp.FrequencyAxisScale
import org.lisdev.tunekit.core.dsp.PeakHoldSnapshot
import org.lisdev.tunekit.core.dsp.SPECTRUM_FLOOR_DB
import org.lisdev.tunekit.core.settings.SpectrumScale
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Maps the settings frequency scale enum to the DSP axis scale. */
internal fun SpectrumScale.toAxisScale(): FrequencyAxisScale = when (this) {
    SpectrumScale.Log -> FrequencyAxisScale.Logarithmic
    SpectrumScale.Linear -> FrequencyAxisScale.Linear
}

/**
 * Precomputed mapping from plot pixel columns to FFT bin ranges.
 *
 * For each column the frequency interval covered by that column is mapped
 * to the bins whose centers fall inside it; the spectrum graph draws the
 * maximum level of those bins (or the level of the nearest bin when the
 * column is narrower than the bin spacing at low logarithmic frequencies).
 *
 * @property width Number of columns, matching the plot width in pixels.
 * @property startBins First bin of each column range, or `-1` when the
 * column is narrower than the bin spacing.
 * @property endBins Exclusive end bin of each column range.
 * @property fallbackBins Nearest bin used for narrow columns.
 */
internal class SpectrumColumnMap(
    val width: Int,
    private val startBins: IntArray,
    private val endBins: IntArray,
    private val fallbackBins: IntArray,
) {

    /**
     * Computes the displayed level of one column by interpolating between
     * the previous and the current frame.
     *
     * @param column Column index.
     * @param previous Previous frame levels, or `null`/size mismatched to
     * use the current frame only.
     * @param current Current frame levels.
     * @param alpha Interpolation progress from 0 (previous) to 1 (current).
     * @return Level of the column in dBFS, or the internal floor when the
     * current frame has no bins.
     */
    fun levelAt(
        column: Int,
        previous: FloatArray?,
        current: FloatArray,
        alpha: Float,
    ): Float {
        if (current.isEmpty()) return SPECTRUM_FLOOR_DB
        val start = startBins[column]
        if (start < 0) {
            return binLevel(previous, current, fallbackBins[column].coerceIn(0, current.lastIndex), alpha)
        }
        val end = endBins[column].coerceAtMost(current.size)
        if (start >= end) return SPECTRUM_FLOOR_DB
        var maxLevel = Float.NEGATIVE_INFINITY
        for (bin in start until end) {
            val level = binLevel(previous, current, bin, alpha)
            if (level > maxLevel) maxLevel = level
        }
        return maxLevel
    }

    /**
     * Computes the peak-hold level of one column by taking the maximum
     * decayed held peak of the bins inside the column range.
     *
     * @param column Column index.
     * @param snapshot Peak-hold snapshot.
     * @param elapsedSeconds Elapsed time since the snapshot in seconds.
     * @return Held level of the column in dBFS.
     */
    fun peakHoldLevelAt(
        column: Int,
        snapshot: PeakHoldSnapshot,
        elapsedSeconds: Double,
    ): Float {
        if (snapshot.binCount == 0) return SPECTRUM_FLOOR_DB
        val start = startBins[column]
        if (start < 0) {
            val bin = fallbackBins[column].coerceIn(0, snapshot.binCount - 1)
            return snapshot.levelAt(bin, elapsedSeconds)
        }
        val end = endBins[column].coerceAtMost(snapshot.binCount)
        if (start >= end) return SPECTRUM_FLOOR_DB
        var maxLevel = Float.NEGATIVE_INFINITY
        for (bin in start until end) {
            val level = snapshot.levelAt(bin, elapsedSeconds)
            if (level > maxLevel) maxLevel = level
        }
        return maxLevel
    }

    /**
     * Returns the maximum quantized level of a column from a quantized
     * waterfall row (bytes in `0..255` over the internal dB scale).
     *
     * @param column Column index.
     * @param levelsQ Quantized row levels, one byte per FFT bin.
     * @return Maximum quantized column level in `0..255`.
     */
    fun maxQuantizedLevel(column: Int, levelsQ: ByteArray): Int {
        val start = startBins[column]
        if (start < 0) {
            if (levelsQ.isEmpty()) return 0
            val bin = fallbackBins[column].coerceIn(0, levelsQ.lastIndex)
            return levelsQ[bin].toInt() and 0xFF
        }
        val end = endBins[column].coerceAtMost(levelsQ.size)
        if (start >= end) return 0
        var maxLevel = 0
        for (bin in start until end) {
            val value = levelsQ[bin].toInt() and 0xFF
            if (value > maxLevel) maxLevel = value
        }
        return maxLevel
    }

    /** Interpolated level of a single bin between two frames. */
    private fun binLevel(
        previous: FloatArray?,
        current: FloatArray,
        bin: Int,
        alpha: Float,
    ): Float {
        val currentLevel = current[bin].let {
            if (it.isFinite()) it.coerceIn(SPECTRUM_FLOOR_DB, 0f) else SPECTRUM_FLOOR_DB
        }
        val previousArray = previous
        if (previousArray == null || previousArray.size != current.size) return currentLevel
        val previousLevel = previousArray[bin].let {
            if (it.isFinite()) it.coerceIn(SPECTRUM_FLOOR_DB, 0f) else SPECTRUM_FLOOR_DB
        }
        return previousLevel + (currentLevel - previousLevel) * alpha
    }
}

/**
 * Builds the column-to-bin mapping for the spectrum graph.
 *
 * @param width Plot width in pixels.
 * @param fftSize FFT window length in samples.
 * @param sampleRate Sample rate in hertz.
 * @param scale Frequency axis scaling.
 * @return Column map of [width] columns.
 */
internal fun buildSpectrumColumnMap(
    width: Int,
    fftSize: Int,
    sampleRate: Int,
    scale: FrequencyAxisScale,
): SpectrumColumnMap {
    require(width > 0) { "Plot width must be positive: $width" }
    require(fftSize >= 2 && sampleRate > 0) { "Invalid FFT geometry: $fftSize/$sampleRate" }
    val binCount = fftSize / 2 + 1
    val axis = FrequencyAxis(scale)
    val startBins = IntArray(width)
    val endBins = IntArray(width)
    val fallbackBins = IntArray(width)
    val binsPerHz = fftSize.toDouble() / sampleRate
    for (column in 0 until width) {
        val f0 = axis.frequencyAt(column.toFloat() / width)
        val f1 = axis.frequencyAt((column + 1).toFloat() / width)
        val center = axis.frequencyAt((column + 0.5f) / width)
        val start = ceil(f0 * binsPerHz - 1e-6).toInt().coerceIn(0, binCount)
        val end = ceil(f1 * binsPerHz - 1e-6).toInt().coerceIn(0, binCount)
        if (end <= start) {
            startBins[column] = -1
            endBins[column] = -1
            fallbackBins[column] = (center * binsPerHz).roundToInt().coerceIn(0, binCount - 1)
        } else {
            startBins[column] = start
            endBins[column] = end
            fallbackBins[column] = -1
        }
    }
    return SpectrumColumnMap(width, startBins, endBins, fallbackBins)
}
