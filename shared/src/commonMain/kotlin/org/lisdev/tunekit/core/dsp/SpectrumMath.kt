package org.lisdev.tunekit.core.dsp

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10

/** Internal lower bound of the spectrum level scale in dBFS. */
const val SPECTRUM_FLOOR_DB: Float = -120f

/** Upper bound of the spectrum level scale in dBFS. */
const val SPECTRUM_CEILING_DB: Float = 0f

/** Lower frequency bound of the main-peak search in hertz. */
const val SPECTRUM_MIN_FREQUENCY_HZ: Float = 20f

/** Upper frequency bound of the spectrum analyzer in hertz. */
const val SPECTRUM_MAX_FREQUENCY_HZ: Float = 20_000f

/**
 * Converts a single FFT bin magnitude into dBFS.
 *
 * A sinusoid of amplitude `A` produces a bin magnitude of
 * `|X[k]| = A * Σw / 2`, so the amplitude is recovered with
 * `2 * |X[k]| / Σw` and converted with `20 * log10(A)`. The result is
 * clamped into [floorDb]..[SPECTRUM_CEILING_DB]; zero or non-finite input
 * maps to [floorDb].
 *
 * @param magnitude Magnitude of one FFT bin.
 * @param windowSum Sum of the analysis window coefficients ([windowSum]).
 * @param floorDb Lower bound of the returned level in dBFS.
 * @return Level of the bin in dBFS.
 */
fun amplitudeToDbfs(
    magnitude: Double,
    windowSum: Double,
    floorDb: Float = SPECTRUM_FLOOR_DB,
): Float {
    if (!(magnitude > 0.0) || !(windowSum > 0.0)) return floorDb
    val amplitude = 2.0 * magnitude / windowSum
    if (!amplitude.isFinite() || amplitude <= 0.0) return floorDb
    val db = (20.0 * log10(amplitude)).toFloat()
    if (db.isNaN()) return floorDb
    return db.coerceIn(floorDb, SPECTRUM_CEILING_DB)
}

/**
 * Interpolated main peak of a spectrum frame.
 *
 * @property bin Index of the strongest FFT bin within the peak search range.
 * @property frequencyHz Interpolated peak frequency in hertz, inside
 * 20 Hz – 20 kHz.
 * @property levelDb Interpolated peak level in dBFS.
 */
data class SpectrumPeak(
    val bin: Int,
    val frequencyHz: Float,
    val levelDb: Float,
)

/**
 * Finds the main peak of a spectrum in the 20 Hz – 20 kHz range.
 *
 * DC and bins outside the range are excluded. The strongest bin is refined
 * with a parabolic interpolation over the log-magnitudes (dB values) of the
 * three bins around the maximum, which yields sub-bin frequency resolution
 * and a peak level above the sampled bin level. The interpolation offset is
 * clamped to ±0.5 bins and the frequency to the supported range, so a peak
 * sitting on the edge of the range can never leave it.
 *
 * @param levelsDb Level of every FFT bin in dBFS, length at least
 * `fftSize / 2 + 1`.
 * @param fftSize FFT window length in samples.
 * @param sampleRate Sample rate in hertz.
 * @return Main peak or `null` when no valid bin exists in the range.
 */
fun findSpectrumPeak(
    levelsDb: FloatArray,
    fftSize: Int,
    sampleRate: Int,
): SpectrumPeak? {
    require(fftSize >= 2 && sampleRate > 0) { "Invalid FFT geometry: $fftSize/$sampleRate" }
    val binCount = fftSize / 2 + 1
    require(levelsDb.size >= binCount) {
        "Spectrum has ${levelsDb.size} bins, expected at least $binCount"
    }

    val minBin = ceil(SPECTRUM_MIN_FREQUENCY_HZ * fftSize / sampleRate)
        .toInt()
        .coerceAtLeast(1)
    val maxBin = floor(SPECTRUM_MAX_FREQUENCY_HZ * fftSize / sampleRate)
        .toInt()
        .coerceAtMost(fftSize / 2)
    if (minBin > maxBin) return null

    var bestBin = -1
    var bestLevel = Float.NEGATIVE_INFINITY
    for (bin in minBin..maxBin) {
        val level = levelsDb[bin]
        if (!level.isFinite()) continue
        if (bestBin < 0 || level > bestLevel) {
            bestBin = bin
            bestLevel = level
        }
    }
    if (bestBin < 0) return null

    val previous = if (bestBin > 0) levelsDb[bestBin - 1] else bestLevel
    val next = if (bestBin + 1 < binCount) levelsDb[bestBin + 1] else bestLevel
    val denominator = previous - 2f * bestLevel + next
    val offset = if (abs(denominator) > PEAK_EPSILON && previous.isFinite() && next.isFinite()) {
        (0.5f * (previous - next) / denominator).coerceIn(-0.5f, 0.5f)
    } else {
        0f
    }
    val frequency = ((bestBin + offset) * sampleRate / fftSize.toFloat())
        .coerceIn(SPECTRUM_MIN_FREQUENCY_HZ, SPECTRUM_MAX_FREQUENCY_HZ)
    val vertexLevel = if (offset != 0f) {
        bestLevel - 0.25f * (previous - next) * offset
    } else {
        bestLevel
    }
    val level = vertexLevel.coerceIn(SPECTRUM_FLOOR_DB, SPECTRUM_CEILING_DB)
    return SpectrumPeak(bin = bestBin, frequencyHz = frequency, levelDb = level)
}

/** Tolerance below which a flat peak is not interpolated. */
private const val PEAK_EPSILON = 1e-6f

/**
 * Returns the level at an arbitrary frequency by linearly interpolating
 * between the two neighboring FFT bins in dB.
 *
 * Frequencies outside `0..Nyquist` are clamped to the first or last bin, so
 * a cursor placed on the edge of the linear axis always yields a finite
 * level. Non-finite frequency or non-finite neighboring levels fall back to
 * the internal floor.
 *
 * @param levelsDb Level of every FFT bin in dBFS.
 * @param frequencyHz Query frequency in hertz.
 * @param fftSize FFT window length in samples.
 * @param sampleRate Sample rate in hertz.
 * @return Interpolated level in dBFS.
 */
fun interpolateLevelDb(
    levelsDb: FloatArray,
    frequencyHz: Float,
    fftSize: Int,
    sampleRate: Int,
): Float {
    require(fftSize >= 2 && sampleRate > 0) { "Invalid FFT geometry: $fftSize/$sampleRate" }
    val binCount = fftSize / 2 + 1
    require(levelsDb.size >= binCount) {
        "Spectrum has ${levelsDb.size} bins, expected at least $binCount"
    }
    if (!frequencyHz.isFinite()) return SPECTRUM_FLOOR_DB
    val nyquist = sampleRate / 2f
    val position = (frequencyHz.coerceIn(0f, nyquist) * fftSize / sampleRate)
    if (!position.isFinite()) return SPECTRUM_FLOOR_DB
    val low = floor(position).toInt().coerceIn(0, binCount - 1)
    val high = (low + 1).coerceAtMost(binCount - 1)
    val fraction = (position - low).coerceIn(0f, 1f)
    val a = levelsDb[low].let { if (it.isFinite()) it else SPECTRUM_FLOOR_DB }
    val b = levelsDb[high].let { if (it.isFinite()) it else SPECTRUM_FLOOR_DB }
    return a + (b - a) * fraction
}

/** Frequency axis scaling of the spectrum graph and the waterfall map. */
enum class FrequencyAxisScale {
    /** Logarithmic 20 Hz – 20 kHz axis. */
    Logarithmic,

    /** Linear 0 – 20 kHz axis. */
    Linear,
}

/**
 * Mapping between frequency in hertz and a normalized axis position.
 *
 * The logarithmic axis spans 20 Hz – 20 kHz (the analyzer band); the linear
 * axis spans 0 – 20 kHz as defined by the tool specification. Fractions are
 * clamped into `0..1`, so callers can pass out-of-range frequencies for
 * coordinates without extra checks.
 *
 * @param scale Axis scaling.
 * @param minFrequencyHz Lower bound of the logarithmic axis in hertz.
 * @param maxFrequencyHz Upper bound of both axes in hertz.
 */
class FrequencyAxis(
    val scale: FrequencyAxisScale = FrequencyAxisScale.Logarithmic,
    val minFrequencyHz: Float = SPECTRUM_MIN_FREQUENCY_HZ,
    val maxFrequencyHz: Float = SPECTRUM_MAX_FREQUENCY_HZ,
) {

    init {
        require(minFrequencyHz > 0f && minFrequencyHz.isFinite()) {
            "Minimum frequency must be finite and positive: $minFrequencyHz"
        }
        require(maxFrequencyHz > minFrequencyHz && maxFrequencyHz.isFinite()) {
            "Maximum frequency must exceed minimum: $maxFrequencyHz"
        }
    }

    /** `ln(max / min)` of the logarithmic axis, precomputed per axis. */
    private val logRatio = ln(maxFrequencyHz / minFrequencyHz)

    /**
     * Returns the normalized axis position of a frequency, `0` at the left
     * edge and `1` at the right edge.
     *
     * @param frequencyHz Frequency in hertz.
     */
    fun fractionOf(frequencyHz: Float): Float = when (scale) {
        FrequencyAxisScale.Logarithmic -> when {
            !frequencyHz.isFinite() -> if (frequencyHz > 0f) 1f else 0f
            frequencyHz <= minFrequencyHz -> 0f
            else -> (ln(frequencyHz / minFrequencyHz) / logRatio).coerceIn(0f, 1f)
        }

        FrequencyAxisScale.Linear -> when {
            frequencyHz.isNaN() -> 0f
            !frequencyHz.isFinite() -> if (frequencyHz > 0f) 1f else 0f
            else -> (frequencyHz / maxFrequencyHz).coerceIn(0f, 1f)
        }
    }

    /**
     * Returns the frequency at a normalized axis position; positions
     * outside `0..1` are clamped to the axis edges.
     *
     * @param fraction Normalized position along the axis.
     */
    fun frequencyAt(fraction: Float): Float {
        val clamped = fraction.coerceIn(0f, 1f)
        return when (scale) {
            FrequencyAxisScale.Logarithmic -> minFrequencyHz * exp(logRatio * clamped)
            FrequencyAxisScale.Linear -> maxFrequencyHz * clamped
        }
    }
}
