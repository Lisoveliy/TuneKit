package org.lisdev.tunekit.features.spectrum

import org.lisdev.tunekit.core.dsp.FrequencyAxisScale
import org.lisdev.tunekit.core.music.nearestChromatically
import org.lisdev.tunekit.core.settings.SpectrumSettings
import org.lisdev.tunekit.core.settings.TunerSettings
import kotlin.math.abs
import kotlin.math.roundToInt

/** Unicode minus sign used by the spectrum analyzer number formatting. */
internal const val SPECTRUM_MINUS_SIGN: String = "\u2212"

/**
 * Formats a frequency with one decimal place, e.g. `440.0`.
 *
 * @param hertz Frequency in hertz.
 * @return Formatted value without a unit suffix.
 */
internal fun formatFrequencyHz(hertz: Float): String {
    if (!hertz.isFinite()) return "0.0"
    val scaled = (hertz * 10f).roundToInt()
    val negative = scaled < 0
    val magnitude = abs(scaled)
    val prefix = if (negative) SPECTRUM_MINUS_SIGN else ""
    return "$prefix${magnitude / 10}.${magnitude % 10}"
}

/**
 * Formats a level with one decimal place and a Unicode minus sign, e.g.
 * `−12.3`.
 *
 * @param db Level in dBFS.
 * @return Formatted value without a unit suffix.
 */
internal fun formatDbfs(db: Float): String {
    if (!db.isFinite()) return "${SPECTRUM_MINUS_SIGN}120.0"
    val scaled = (db * 10f).roundToInt()
    val negative = scaled < 0
    val magnitude = abs(scaled)
    val prefix = if (negative) SPECTRUM_MINUS_SIGN else ""
    return "$prefix${magnitude / 10}.${magnitude % 10}"
}

/**
 * Formats a floor value as a signed integer, e.g. `−100`.
 *
 * @param floorDb Floor in dBFS.
 * @return Formatted value without a unit suffix.
 */
internal fun formatFloorDb(floorDb: Float): String {
    val value = if (floorDb.isFinite()) floorDb.roundToInt() else SpectrumSettings.DEFAULT_FLOOR_DB.toInt()
    return if (value < 0) "$SPECTRUM_MINUS_SIGN${abs(value)}" else value.toString()
}

/**
 * Formats a non-negative duration with one decimal place, e.g. `3.2`.
 *
 * @param seconds Duration in seconds.
 * @return Formatted value without a unit suffix.
 */
internal fun formatSecondsValue(seconds: Float): String {
    if (!seconds.isFinite()) return "0.0"
    val scaled = (abs(seconds) * 10f).roundToInt()
    return "${scaled / 10}.${scaled % 10}"
}

/**
 * Formats a dB grid tick as an integer with a Unicode minus sign, e.g. `−20`.
 *
 * @param levelDb Level in dBFS.
 * @return Formatted label.
 */
internal fun formatDbfsTick(levelDb: Float): String {
    val value = levelDb.roundToInt()
    return if (value < 0) "$SPECTRUM_MINUS_SIGN${abs(value)}" else value.toString()
}

/**
 * Formats a frequency grid tick compactly: `20`, `500`, `1k`, `20k`.
 *
 * @param hz Frequency in hertz.
 * @return Formatted label.
 */
internal fun formatFrequencyTick(hz: Float): String {
    if (!hz.isFinite()) return "0"
    if (hz >= 1000f) {
        val khz = hz / 1000f
        val whole = khz.roundToInt()
        if (abs(khz - whole) < 0.01f) return "${whole}k"
        val scaled = (khz * 10f).roundToInt()
        return "${scaled / 10}.${scaled % 10}k"
    }
    return hz.roundToInt().toString()
}

/**
 * Frequency grid ticks of the selected axis scale.
 *
 * @param scale Axis scaling.
 * @return Tick frequencies in hertz.
 */
internal fun frequencyAxisTicks(scale: FrequencyAxisScale): List<Float> = when (scale) {
    FrequencyAxisScale.Logarithmic -> listOf(20f, 50f, 100f, 200f, 500f, 1_000f, 2_000f, 5_000f, 10_000f, 20_000f)
    FrequencyAxisScale.Linear -> listOf(0f, 5_000f, 10_000f, 15_000f, 20_000f)
}

/**
 * Horizontal grid levels in dBFS: every 20 dB from 0 down to the floor plus
 * the floor itself as the bottom boundary.
 *
 * @param floorDb Bottom of the dBFS scale.
 * @return Levels from top to bottom, starting with 0.
 */
internal fun dbGridLevels(floorDb: Float): List<Float> {
    val floor = floorDb.coerceIn(SpectrumSettings.FLOOR_MIN_DB, SpectrumSettings.FLOOR_MAX_DB)
    val levels = mutableListOf<Float>()
    var level = 0f
    while (level > floor + 0.001f) {
        levels += level
        level -= 20f
    }
    levels += floor
    return levels
}

/**
 * Horizontal time grid ticks of the map, given as row ages in seconds from
 * the newest row at the bottom to the history limit at the top.
 *
 * @param historySeconds Visible map history in seconds.
 * @return Tick ages in seconds, strictly positive and ascending.
 */
internal fun timeGridAges(historySeconds: Int): List<Int> {
    val seconds = historySeconds.coerceAtLeast(1)
    return when (seconds) {
        5 -> listOf(1, 2, 3, 4, 5)
        10 -> listOf(2, 4, 6, 8, 10)
        30 -> listOf(5, 10, 15, 20, 25, 30)
        else -> {
            val step = (seconds / 5).coerceAtLeast(1)
            buildList {
                var age = step
                while (age <= seconds) {
                    add(age)
                    age += step
                }
                if (lastOrNull() != seconds) add(seconds)
            }
        }
    }
}

/**
 * Formats the recording timer as `MM:SS`, e.g. `01:05`. Minutes are not
 * wrapped at one hour.
 *
 * @param elapsedSeconds Non-negative elapsed recording time in seconds.
 * @return Formatted timer text.
 */
internal fun formatRecordingTimer(elapsedSeconds: Int): String {
    val total = elapsedSeconds.coerceAtLeast(0)
    val minutes = total / 60
    val seconds = total % 60
    val minuteText = if (minutes < 10) "0$minutes" else "$minutes"
    val secondText = if (seconds < 10) "0$seconds" else "$seconds"
    return "$minuteText:$secondText"
}

/**
 * Nearest equal-temperament note label for the frequency, using the shared
 * tuner A4 reference.
 *
 * @param frequencyHz Frequency in hertz.
 * @param a4ReferenceHz A4 reference pitch in hertz.
 * @return Note label like `A4`, or `null` for a non-positive frequency.
 */
internal fun formatNoteLabel(frequencyHz: Float, a4ReferenceHz: Float): String? {
    if (!frequencyHz.isFinite() || frequencyHz <= 0f) return null
    val a4 = if (a4ReferenceHz.isFinite() && a4ReferenceHz > 0f) {
        a4ReferenceHz
    } else {
        TunerSettings.DEFAULT_A4
    }
    return nearestChromatically(frequencyHz, a4).note?.label
}
