package org.lisdev.tunekit.features.generator

import org.lisdev.tunekit.core.music.NoteNaming
import org.lisdev.tunekit.core.music.formatLabel
import org.lisdev.tunekit.core.music.nearestChromatically
import org.lisdev.tunekit.core.settings.GeneratorSettings
import org.lisdev.tunekit.core.settings.TunerSettings
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/** Ratio between the top and the bottom of the logarithmic frequency scale. */
private const val GENERATOR_SCALE_RATIO: Double = 1_000.0

/**
 * Formats a frequency with one decimal place, e.g. `440.0`.
 *
 * @param hertz Frequency in hertz.
 * @return Formatted value without a unit suffix.
 */
internal fun formatGeneratorFrequency(hertz: Float): String {
    if (!hertz.isFinite()) return "0.0"
    val scaled = (hertz * 10f).roundToInt()
    val magnitude = abs(scaled)
    return "${magnitude / 10}.${magnitude % 10}"
}

/**
 * Formats a frequency step compactly: whole hertz values without decimals
 * (`1`, `10`, `100`, `1000`) and fractional steps with one decimal place
 * (`0.1`).
 *
 * @param stepHz Step in hertz.
 * @return Formatted step without a unit suffix.
 */
internal fun formatGeneratorStep(stepHz: Float): String {
    if (!stepHz.isFinite()) return "0"
    val scaled = (stepHz * 10f).roundToInt()
    return if (scaled % 10 == 0) {
        (scaled / 10).toString()
    } else {
        formatGeneratorFrequency(stepHz)
    }
}

/**
 * Clamps a frequency to the supported `20 Hz – 20 kHz` range and optionally
 * rounds it to 0.1 Hz. Non-finite values fall back to the default frequency.
 *
 * @param hertz Requested frequency in hertz.
 * @param roundToTenth Whether to round the result to 0.1 Hz.
 * @return Normalized frequency in hertz.
 */
internal fun normalizeGeneratorFrequency(hertz: Float, roundToTenth: Boolean = true): Float {
    val safe = if (hertz.isFinite()) hertz else GeneratorSettings.DEFAULT_FREQUENCY_HZ
    val clamped = safe.coerceIn(
        GeneratorSettings.MIN_FREQUENCY_HZ,
        GeneratorSettings.MAX_FREQUENCY_HZ,
    )
    if (!roundToTenth) return clamped
    return ((clamped * 10f).roundToInt() / 10f).coerceIn(
        GeneratorSettings.MIN_FREQUENCY_HZ,
        GeneratorSettings.MAX_FREQUENCY_HZ,
    )
}

/**
 * Converts a position on the logarithmic frequency scale (`0` at 20 Hz, `1`
 * at 20 kHz) into a frequency rounded to 0.1 Hz.
 *
 * @param fraction Relative position on the scale.
 * @return Frequency in hertz.
 */
internal fun frequencyFromScaleFraction(fraction: Float): Float {
    val clamped = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
    val hz = GeneratorSettings.MIN_FREQUENCY_HZ * GENERATOR_SCALE_RATIO.pow(clamped.toDouble())
    return normalizeGeneratorFrequency(hz.toFloat(), roundToTenth = true)
}

/**
 * Converts a frequency into its relative position on the logarithmic
 * frequency scale (`0` at 20 Hz, `1` at 20 kHz).
 *
 * @param frequencyHz Frequency in hertz.
 * @return Relative position in `0..1`.
 */
internal fun scaleFractionForFrequency(frequencyHz: Float): Float {
    if (!frequencyHz.isFinite() || frequencyHz <= 0f) return 0f
    val clamped = frequencyHz.coerceIn(
        GeneratorSettings.MIN_FREQUENCY_HZ,
        GeneratorSettings.MAX_FREQUENCY_HZ,
    )
    val fraction = ln(clamped / GeneratorSettings.MIN_FREQUENCY_HZ) / ln(GENERATOR_SCALE_RATIO)
    return fraction.toFloat().coerceIn(0f, 1f)
}

/**
 * One vertical tick of the logarithmic frequency scale.
 *
 * @property frequencyHz Frequency of the tick in hertz.
 * @property fraction Relative position on the scale in `0..1`.
 * @property major Whether the tick is a labeled major tick (100, 1k, 10k).
 * @property label Short label of a major tick, `null` for minor ticks.
 */
internal data class GeneratorFrequencyTick(
    val frequencyHz: Float,
    val fraction: Float,
    val major: Boolean,
    val label: String?,
)

/**
 * All ticks of the logarithmic frequency scale: major ticks at 100 Hz, 1 kHz
 * and 10 kHz with labels, and minor ticks at 2..9 of every decade inside the
 * 20 Hz – 20 kHz range. The partial top decade between 10 kHz and 20 kHz is
 * filled with 1 kHz minor ticks (11..19 kHz) so the scale continues to the
 * right edge instead of stopping at the 10 kHz major tick.
 */
internal val GENERATOR_SCALE_TICKS: List<GeneratorFrequencyTick> = buildList {
    fun major(hz: Float, label: String) {
        add(GeneratorFrequencyTick(hz, scaleFractionForFrequency(hz), major = true, label = label))
    }
    fun minor(hz: Float) {
        add(GeneratorFrequencyTick(hz, scaleFractionForFrequency(hz), major = false, label = null))
    }
    major(100f, "100")
    major(1_000f, "1k")
    major(10_000f, "10k")
    val decades = listOf(10f, 100f, 1_000f, 10_000f)
    for (decade in decades) {
        for (multiplier in 2..9) {
            val hz = decade * multiplier
            if (hz < GeneratorSettings.MIN_FREQUENCY_HZ || hz > GeneratorSettings.MAX_FREQUENCY_HZ) continue
            minor(hz)
        }
    }
    for (khz in 11..19) {
        minor(khz * 1_000f)
    }
}.sortedBy { it.fraction }

/**
 * Nearest equal-temperament note label for the frequency, using the shared
 * tuner A4 reference and the requested note naming convention.
 *
 * @param frequencyHz Frequency in hertz.
 * @param a4ReferenceHz A4 reference pitch in hertz.
 * @param naming Note naming convention to apply.
 * @param languageTag BCP 47 interface language tag selecting the Russian or
 * international solfeggio spelling.
 * @return Note label like `A4` or `ля4`, or `null` for a non-positive frequency.
 */
internal fun generatorNoteLabel(
    frequencyHz: Float,
    a4ReferenceHz: Float,
    naming: NoteNaming = NoteNaming.Letter,
    languageTag: String? = null,
): String? {
    if (!frequencyHz.isFinite() || frequencyHz <= 0f) return null
    val a4 = if (a4ReferenceHz.isFinite() && a4ReferenceHz > 0f) {
        a4ReferenceHz
    } else {
        TunerSettings.DEFAULT_A4
    }
    return nearestChromatically(frequencyHz, a4).note?.formatLabel(naming, languageTag)
}
