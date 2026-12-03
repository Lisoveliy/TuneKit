package org.lisdev.tunekit.features.tuner

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Formats cents with an explicit sign for values above zero, e.g. `+7`, `-12`, `0`.
 *
 * @param cents Deviation in cents.
 * @return Formatted string without a unit suffix.
 */
internal fun formatCents(cents: Float): String {
    val value = cents.roundToInt()
    return if (value > 0) "+$value" else "$value"
}

/**
 * Formats a frequency with one decimal place, e.g. `441.2`.
 *
 * @param hertz Frequency in hertz.
 * @return Formatted string without a unit suffix.
 */
internal fun formatHertz(hertz: Float): String {
    val scaled = (hertz * 10f).roundToInt()
    val whole = scaled / 10
    val fraction = abs(scaled % 10)
    return "$whole.$fraction"
}
