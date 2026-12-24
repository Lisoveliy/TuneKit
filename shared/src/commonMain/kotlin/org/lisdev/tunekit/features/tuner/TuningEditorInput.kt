package org.lisdev.tunekit.features.tuner

import org.lisdev.tunekit.core.music.TUNING_NOTE_FREQUENCY_RANGE_HZ

/**
 * Maximum number of characters accepted by the explicit frequency input
 * field: enough for a four-digit frequency with several fractional digits.
 */
private const val MAX_FREQUENCY_INPUT_LENGTH = 12

/**
 * Filters the raw text typed into the explicit frequency field: keeps
 * digits and a single decimal separator, normalizing the comma to a dot so
 * both `.` and the `, ` produced by decimal keyboards in locales such as
 * Russian are accepted.
 *
 * @param raw Unfiltered text from the field.
 * @return Normalized text ready to store in the field, or `null` when the
 * input contains more than one decimal separator and the edit must be
 * rejected.
 */
internal fun filterFrequencyInput(raw: String): String? {
    val normalized = raw.filter { it.isDigit() || it == '.' || it == ',' }.replace(',', '.')
    if (normalized.count { it == '.' } > 1) return null
    return normalized.take(MAX_FREQUENCY_INPUT_LENGTH)
}

/**
 * Parses the text of the explicit frequency field into a frequency inside
 * the tuner detection range.
 *
 * @param text Text of the field, with either `.` or `, ` as the decimal
 * separator.
 * @return Parsed frequency in hertz, or `null` when the text is empty,
 * malformed or outside [TUNING_NOTE_FREQUENCY_RANGE_HZ].
 */
internal fun parseFrequencyInput(text: String): Float? {
    val value = text.replace(',', '.').toFloatOrNull() ?: return null
    return value.takeIf { it.isFinite() && it in TUNING_NOTE_FREQUENCY_RANGE_HZ }
}

/**
 * Builds the initial text of the explicit frequency field from a stored
 * frequency without rounding, so editing and saving an untouched note keeps
 * its exact precision. [formatHertz] is only for display.
 *
 * @param frequencyHz Frequency in hertz.
 * @return Exact text representation of [frequencyHz].
 */
internal fun frequencyInputText(frequencyHz: Float): String = frequencyHz.toString()
