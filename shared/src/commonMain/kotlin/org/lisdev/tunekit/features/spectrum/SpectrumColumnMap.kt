package org.lisdev.tunekit.features.spectrum

import org.lisdev.tunekit.core.dsp.FrequencyAxis
import org.lisdev.tunekit.core.dsp.FrequencyAxisScale
import org.lisdev.tunekit.core.dsp.PeakHoldSnapshot
import org.lisdev.tunekit.core.dsp.SPECTRUM_FLOOR_DB
import org.lisdev.tunekit.core.settings.SpectrumScale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** Maps the settings frequency scale enum to the DSP axis scale. */
internal fun SpectrumScale.toAxisScale(): FrequencyAxisScale = when (this) {
    SpectrumScale.Log -> FrequencyAxisScale.Logarithmic
    SpectrumScale.Linear -> FrequencyAxisScale.Linear
}

/**
 * Precomputed mapping from plot pixel columns to the continuous FFT curve.
 *
 * The FFT levels are treated as a piecewise-linear function of frequency
 * between neighboring bin centers. For every pixel column the exact maximum
 * of that function over the column's frequency interval is used: the two
 * interval endpoints are interpolated and every bin center inside the
 * interval is checked. Narrow columns of the logarithmic axis below 1 kHz
 * therefore follow the interpolated slope instead of repeating the nearest
 * bin as a stair-step block, while columns wider than several bins still
 * preserve narrow peaks.
 *
 * @property width Number of columns, matching the plot width in pixels.
 */
internal class SpectrumColumnMap(
    val width: Int,
    private val sampleRate: Int,
    private val leftLowBins: IntArray,
    private val leftFractions: FloatArray,
    private val rightLowBins: IntArray,
    private val rightFractions: FloatArray,
    private val innerStartBins: IntArray,
    private val innerEndBins: IntArray,
    private val leftFrequenciesHz: FloatArray,
    private val rightFrequenciesHz: FloatArray,
) {

    /**
     * Computes the displayed level of one column by interpolating between
     * the previous and the current frame and taking the maximum of the
     * continuous spectrum curve over the column interval.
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
        var maxLevel = maxOf(
            interpolatedBinLevel(
                previous = previous,
                current = current,
                lowBin = leftLowBins[column],
                fraction = leftFractions[column],
                alpha = alpha,
            ),
            interpolatedBinLevel(
                previous = previous,
                current = current,
                lowBin = rightLowBins[column],
                fraction = rightFractions[column],
                alpha = alpha,
            ),
        )
        val start = innerStartBins[column].coerceAtLeast(0)
        val end = innerEndBins[column].coerceAtMost(current.size)
        for (bin in start until end) {
            val level = binLevel(previous, current, bin, alpha)
            if (level > maxLevel) maxLevel = level
        }
        return maxLevel
    }

    /**
     * Computes the peak-hold level of one column from the continuous
     * interpolated decayed peak curve over the column interval.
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
        // A snapshot with B bins corresponds to an effective FFT of
        // 2 * (B - 1) (the last bin sits at Nyquist). This lets the map use
        // high-resolution peak-hold snapshots independent of its display FFT.
        val effectiveFft = 2.0 * (snapshot.binCount - 1)
        val maxPosition = (snapshot.binCount - 1).toDouble()
        val binsPerHz = effectiveFft / sampleRate
        val leftPosition = (leftFrequenciesHz[column] * binsPerHz)
            .coerceIn(0.0, maxPosition)
        val rightPosition = (rightFrequenciesHz[column] * binsPerHz)
            .coerceIn(0.0, maxPosition)
        val leftLow = floor(leftPosition).toInt().coerceIn(0, snapshot.binCount - 1)
        val rightLow = floor(rightPosition).toInt().coerceIn(0, snapshot.binCount - 1)
        var maxLevel = maxOf(
            interpolatedSnapshotLevel(
                snapshot = snapshot,
                lowBin = leftLow,
                fraction = (leftPosition - leftLow).toFloat().coerceIn(0f, 1f),
                elapsedSeconds = elapsedSeconds,
            ),
            interpolatedSnapshotLevel(
                snapshot = snapshot,
                lowBin = rightLow,
                fraction = (rightPosition - rightLow).toFloat().coerceIn(0f, 1f),
                elapsedSeconds = elapsedSeconds,
            ),
        )
        val start = (floor(leftPosition).toInt() + 1).coerceIn(0, snapshot.binCount)
        val end = ceil(rightPosition).toInt().coerceIn(0, snapshot.binCount)
        for (bin in start until end) {
            val level = snapshot.levelAt(bin, elapsedSeconds)
            if (level > maxLevel) maxLevel = level
        }
        return maxLevel
    }

    /**
     * Returns the maximum interpolated quantized level of a column from a
     * quantized waterfall row (bytes in `0..255` over the internal dB
     * scale). Endpoint columns blend neighboring bin bytes so the map is
     * smooth below 1 kHz as well.
     *
     * @param column Column index.
     * @param levelsQ Quantized row levels, one byte per FFT bin.
     * @return Maximum quantized column level in `0..255`.
     */
    fun maxQuantizedLevel(column: Int, levelsQ: ByteArray): Int {
        if (levelsQ.isEmpty()) return 0
        var maxLevel: Float = maxOf(
            interpolatedQuantizedLevel(
                levelsQ = levelsQ,
                lowBin = leftLowBins[column],
                fraction = leftFractions[column],
            ),
            interpolatedQuantizedLevel(
                levelsQ = levelsQ,
                lowBin = rightLowBins[column],
                fraction = rightFractions[column],
            ),
        )
        val start = innerStartBins[column].coerceAtLeast(0)
        val end = innerEndBins[column].coerceAtMost(levelsQ.size)
        for (bin in start until end) {
            val value = (levelsQ[bin].toInt() and 0xFF).toFloat()
            if (value > maxLevel) maxLevel = value
        }
        return maxLevel.roundToInt().coerceIn(0, 255)
    }

    /** Interpolated level between two neighboring bins of current/previous frames. */
    private fun interpolatedBinLevel(
        previous: FloatArray?,
        current: FloatArray,
        lowBin: Int,
        fraction: Float,
        alpha: Float,
    ): Float {
        val low = lowBin.coerceIn(0, current.lastIndex)
        val high = (low + 1).coerceAtMost(current.lastIndex)
        val a = binLevel(previous, current, low, alpha)
        if (low == high) return a
        val b = binLevel(previous, current, high, alpha)
        return a + (b - a) * fraction
    }

    /** Interpolated decayed peak level between two neighboring bins. */
    private fun interpolatedSnapshotLevel(
        snapshot: PeakHoldSnapshot,
        lowBin: Int,
        fraction: Float,
        elapsedSeconds: Double,
    ): Float {
        val low = lowBin.coerceIn(0, snapshot.binCount - 1)
        val high = (low + 1).coerceAtMost(snapshot.binCount - 1)
        val a = snapshot.levelAt(low, elapsedSeconds)
        if (low == high) return a
        val b = snapshot.levelAt(high, elapsedSeconds)
        return a + (b - a) * fraction
    }

    /** Interpolated quantized level between two neighboring bins. */
    private fun interpolatedQuantizedLevel(
        levelsQ: ByteArray,
        lowBin: Int,
        fraction: Float,
    ): Float {
        val low = lowBin.coerceIn(0, levelsQ.lastIndex)
        val high = (low + 1).coerceAtMost(levelsQ.lastIndex)
        val a = (levelsQ[low].toInt() and 0xFF).toFloat()
        if (low == high) return a
        val b = (levelsQ[high].toInt() and 0xFF).toFloat()
        return a + (b - a) * fraction
    }

    /** Interpolated level of a single bin between two frames. */
    private fun binLevel(
        previous: FloatArray?,
        current: FloatArray,
        bin: Int,
        alpha: Float,
    ): Float {
        val index = bin.coerceIn(0, current.lastIndex)
        val currentLevel = current[index].let {
            if (it.isFinite()) it.coerceIn(SPECTRUM_FLOOR_DB, 0f) else SPECTRUM_FLOOR_DB
        }
        val previousArray = previous
        if (previousArray == null || previousArray.size != current.size) return currentLevel
        val previousLevel = previousArray[index].let {
            if (it.isFinite()) it.coerceIn(SPECTRUM_FLOOR_DB, 0f) else SPECTRUM_FLOOR_DB
        }
        return previousLevel + (currentLevel - previousLevel) * alpha
    }
}

/**
 * Builds the column-to-smooth-spectrum mapping for the spectrum graph.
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
    val leftLowBins = IntArray(width)
    val leftFractions = FloatArray(width)
    val rightLowBins = IntArray(width)
    val rightFractions = FloatArray(width)
    val innerStartBins = IntArray(width)
    val innerEndBins = IntArray(width)
    val leftFrequenciesHz = FloatArray(width)
    val rightFrequenciesHz = FloatArray(width)
    val binsPerHz = fftSize.toDouble() / sampleRate
    val maxBinPosition = (binCount - 1).toDouble()
    for (column in 0 until width) {
        val f0 = axis.frequencyAt(column.toFloat() / width)
        val f1 = axis.frequencyAt((column + 1).toFloat() / width)
        leftFrequenciesHz[column] = f0
        rightFrequenciesHz[column] = f1
        val leftPosition = (f0 * binsPerHz).coerceIn(0.0, maxBinPosition)
        val rightPosition = (f1 * binsPerHz).coerceIn(0.0, maxBinPosition)
        val leftLow = floor(leftPosition).toInt().coerceIn(0, binCount - 1)
        val rightLow = floor(rightPosition).toInt().coerceIn(0, binCount - 1)
        leftLowBins[column] = leftLow
        leftFractions[column] = (leftPosition - leftLow).toFloat().coerceIn(0f, 1f)
        rightLowBins[column] = rightLow
        rightFractions[column] = (rightPosition - rightLow).toFloat().coerceIn(0f, 1f)
        // Bin centers strictly inside the interval; endpoints already cover
        // bin centers that coincide with the column edges.
        innerStartBins[column] = (floor(leftPosition).toInt() + 1).coerceIn(0, binCount)
        innerEndBins[column] = ceil(rightPosition).toInt().coerceIn(0, binCount)
    }
    return SpectrumColumnMap(
        width = width,
        sampleRate = sampleRate,
        leftLowBins = leftLowBins,
        leftFractions = leftFractions,
        rightLowBins = rightLowBins,
        rightFractions = rightFractions,
        innerStartBins = innerStartBins,
        innerEndBins = innerEndBins,
        leftFrequenciesHz = leftFrequenciesHz,
        rightFrequenciesHz = rightFrequenciesHz,
    )
}
