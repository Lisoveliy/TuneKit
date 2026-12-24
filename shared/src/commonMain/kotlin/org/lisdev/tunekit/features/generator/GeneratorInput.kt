package org.lisdev.tunekit.features.generator

import org.lisdev.tunekit.core.settings.GeneratorSettings

/**
 * Maximum number of characters accepted by the generator frequency input
 * field: enough for a five-digit frequency with several fractional digits.
 */
private const val MAX_GENERATOR_FREQUENCY_INPUT_LENGTH = 12

/**
 * Filters the raw text typed into the generator frequency field: keeps digits
 * and a single decimal separator, normalizing the comma to a dot so both `.`
 * and the `,` produced by decimal keyboards in locales such as Russian are
 * accepted.
 *
 * @param raw Unfiltered text from the field.
 * @return Normalized text ready to store in the field, or `null` when the
 * input contains more than one decimal separator and the edit must be
 * rejected.
 */
internal fun filterGeneratorFrequencyInput(raw: String): String? {
    val normalized = raw.filter { it.isDigit() || it == '.' || it == ',' }.replace(',', '.')
    if (normalized.count { it == '.' } > 1) return null
    return normalized.take(MAX_GENERATOR_FREQUENCY_INPUT_LENGTH)
}

/**
 * Parses the text of the generator frequency field into a frequency inside
 * the supported `20.0 – 20000.0 Hz` range, rounded to 0.1 Hz.
 *
 * @param text Text of the field, with either `.` or `,` as the decimal
 * separator.
 * @return Parsed frequency in hertz, or `null` when the text is empty,
 * malformed or outside the generator range.
 */
internal fun parseGeneratorFrequencyInput(text: String): Float? {
    val value = text.replace(',', '.').toFloatOrNull() ?: return null
    if (!value.isFinite() || value < GeneratorSettings.MIN_FREQUENCY_HZ || value > GeneratorSettings.MAX_FREQUENCY_HZ) {
        return null
    }
    return normalizeGeneratorFrequency(value, roundToTenth = true)
}

/**
 * Initial text of the generator frequency field for a stored frequency.
 *
 * @param frequencyHz Frequency in hertz.
 * @return Text representation with one decimal place.
 */
internal fun generatorFrequencyInputText(frequencyHz: Float): String =
    formatGeneratorFrequency(frequencyHz)
