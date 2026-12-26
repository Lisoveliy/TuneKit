package org.lisdev.tunekit.features.noisemeter

import org.lisdev.tunekit.core.settings.NoiseMeterSettings
import kotlin.math.abs
import kotlin.math.roundToInt

/** Placeholder shown when no valid level is available. */
internal const val NOISE_NO_VALUE = "--.-"

/** Unicode minus sign used by the noise meter number formatting. */
internal const val NOISE_MINUS_SIGN = "\u2212"

/**
 * Formats a level with one decimal place and a Unicode minus sign, e.g.
 * `52.3` or `−12.3`.
 *
 * @param db Level in dB; `null` or non-finite renders as [NOISE_NO_VALUE].
 * @return Formatted value without a unit suffix.
 */
internal fun formatNoiseLevel(db: Float?): String {
    if (db == null || !db.isFinite()) return NOISE_NO_VALUE
    val scaled = (db * 10f).roundToInt()
    if (scaled == 0) return "0.0"
    val negative = scaled < 0
    val magnitude = abs(scaled)
    val prefix = if (negative) NOISE_MINUS_SIGN else ""
    return "$prefix${magnitude / 10}.${magnitude % 10}"
}

/**
 * Formats an integer dB tick with a Unicode minus sign, e.g. `−120`, `20`.
 *
 * @param db Tick value in dB.
 * @return Compact tick label without a unit suffix.
 */
internal fun formatNoiseTick(db: Float): String {
    if (!db.isFinite()) return "0"
    val rounded = db.roundToInt()
    return if (rounded < 0) "$NOISE_MINUS_SIGN${abs(rounded)}" else rounded.toString()
}

/**
 * Formats a calibration offset without a leading plus sign, e.g. `120.0`.
 *
 * @param offsetDb Calibration offset in dB.
 * @return Formatted offset with one decimal place.
 */
internal fun formatCalibrationOffset(offsetDb: Float): String = formatNoiseLevel(offsetDb)

/**
 * Filters raw text of a noise meter decimal input field: keeps digits and a
 * single decimal separator, normalizing commas to dots. Values are limited
 * to eight characters (enough for three integer digits and decimals).
 *
 * @param raw Unfiltered text from the field.
 * @return Normalized text, or `null` when more than one decimal separator
 * was entered and the edit must be rejected.
 */
internal fun filterNoiseDecimalInput(raw: String): String? {
    val normalized = raw.filter { it.isDigit() || it == '.' || it == ',' }.replace(',', '.')
    if (normalized.count { it == '.' } > 1) return null
    return normalized.take(NOISE_INPUT_MAX_LENGTH)
}

/** Maximum characters accepted by noise meter decimal input fields. */
private const val NOISE_INPUT_MAX_LENGTH = 8

/**
 * Parses a user-entered decimal value with either a dot or a comma as the
 * decimal separator and checks it against the allowed range.
 *
 * @param text Raw input text.
 * @param min Minimum allowed value inclusive.
 * @param max Maximum allowed value inclusive.
 * @return Parsed value within the range, or `null` when the input is empty,
 * malformed or out of range.
 */
internal fun parseNoiseDecimalInRange(text: String, min: Float, max: Float): Float? {
    val normalized = text.trim().replace(',', '.')
    if (normalized.isEmpty()) return null
    val value = normalized.toFloatOrNull() ?: return null
    if (!value.isFinite()) return null
    if (value < min || value > max) return null
    return value
}

/**
 * Clamps a level in dB SPL to the 20–120 dB graph / SPL meter range and maps
 * it to a 0..1 fraction of the scale.
 *
 * @param levelDb Level in dB SPL.
 * @return Normalized position on the scale, `0` at 20 dB and `1` at 120 dB.
 */
internal fun splMeterFraction(levelDb: Float?): Float {
    if (levelDb == null || !levelDb.isFinite()) return 0f
    return ((levelDb - SPL_METER_MIN_DB) / (SPL_METER_MAX_DB - SPL_METER_MIN_DB)).coerceIn(0f, 1f)
}

/**
 * Maps a level in dBFS to a 0..1 fraction of the −120..0 dBFS meter scale.
 *
 * @param levelDbfs Level in dBFS.
 * @return Normalized position on the scale, `0` at −120 dBFS and `1` at 0 dBFS.
 */
internal fun dbfsMeterFraction(levelDbfs: Float?): Float {
    if (levelDbfs == null || !levelDbfs.isFinite()) return 0f
    return ((levelDbfs - DBFS_METER_MIN_DB) / (DBFS_METER_MAX_DB - DBFS_METER_MIN_DB)).coerceIn(0f, 1f)
}

/**
 * Clamps a level in dB SPL to the graph's visible scale range.
 *
 * @param levelDb Level in dB SPL.
 * @param minDb Bottom of the visible graph scale.
 * @param maxDb Top of the visible graph scale.
 * @return Level clamped to `minDb..maxDb`.
 */
internal fun clampSplGraphLevel(
    levelDb: Float,
    minDb: Float = SPL_METER_MIN_DB,
    maxDb: Float = SPL_METER_MAX_DB,
): Float = levelDb.coerceIn(minDb, maxDb)

/**
 * Horizontal grid ticks of the noise graph's dB SPL scale, top to bottom.
 *
 * Ticks go every 20 dB from the fixed top [SPL_METER_MAX_DB] down toward the
 * floor, and the floor itself is always the bottom tick (mirroring the
 * linear dBFS grid of the spectrum graph). For example, a floor of 20 dB
 * gives `120, 100, 80, 60, 40, 20`, while a floor of 25 dB gives
 * `120, 100, 80, 60, 40, 25`.
 *
 * @param floorDb Bottom of the graph scale in dB SPL.
 * @return Tick levels in dB SPL from top to bottom.
 */
internal fun graphLevelTicks(floorDb: Float): List<Float> {
    val floor = floorDb.coerceIn(
        NoiseMeterSettings.GRAPH_FLOOR_MIN_DB,
        NoiseMeterSettings.GRAPH_FLOOR_MAX_DB,
    )
    val levels = mutableListOf<Float>()
    var level = SPL_METER_MAX_DB
    while (level > floor + 0.001f) {
        levels += level
        level -= 20f
    }
    levels += floor
    return levels
}

/** Minimum of the fixed dB SPL scale (graph and dB SPL meter). */
internal const val SPL_METER_MIN_DB: Float = 20f

/** Maximum of the fixed dB SPL scale (graph and dB SPL meter). */
internal const val SPL_METER_MAX_DB: Float = 120f

/** Minimum of the fixed dBFS meter scale. */
internal const val DBFS_METER_MIN_DB: Float = -120f

/** Maximum of the fixed dBFS meter scale. */
internal const val DBFS_METER_MAX_DB: Float = 0f
