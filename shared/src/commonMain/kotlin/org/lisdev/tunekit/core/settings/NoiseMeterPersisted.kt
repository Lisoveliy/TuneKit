package org.lisdev.tunekit.core.settings

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import org.lisdev.tunekit.core.audio.AudioSourcePreference
import org.lisdev.tunekit.core.dsp.FrequencyWeighting
import org.lisdev.tunekit.core.dsp.TimeWeighting

/**
 * Serializable snapshot of the sound level meter settings kept in the
 * persistent store. Enums are stored by their names so the JSON stays
 * readable; unknown values on read fall back to their defaults.
 */
@Serializable
internal data class NoiseMeterSettingsDto(
    val weighting: String = FrequencyWeighting.A.name,
    val timeWeighting: String = TimeWeighting.Fast.name,
    val audioSource: String = AudioSourcePreference.Auto.name,
    val graphWindowSeconds: Int = NoiseMeterSettings.DEFAULT_GRAPH_WINDOW_SECONDS,
    val graphFloorDb: Float = NoiseMeterSettings.DEFAULT_GRAPH_FLOOR_DB,
    val calibrationOffsetDb: Float = NoiseMeterSettings.DEFAULT_CALIBRATION_OFFSET_DB,
    val calibrated: Boolean = false,
    val lastCalibrationReferenceDb: Float = NoiseMeterSettings.DEFAULT_CALIBRATION_REFERENCE_DB,
)

/**
 * Root document of the sound level meter store: a single settings object.
 */
@Serializable
internal data class NoiseMeterStateDto(val settings: NoiseMeterSettingsDto = NoiseMeterSettingsDto())

/**
 * Pure codec of the persisted sound level meter settings: converts the
 * domain model to JSON and back without platform dependencies or coroutines,
 * so it is shared by every platform backend and unit-testable.
 *
 * A broken document decodes to `null` so the caller never overwrites possibly
 * intact data; a single malformed or unknown field falls back to its default
 * without invalidating neighbouring fields. The graph window and floor are
 * clamped to their supported slider ranges (the floor also snapped to its
 * step) and the calibration fields are sanitized to their supported ranges
 * and 0.1 dB precision.
 */
internal object NoiseMeterPersistedCodec {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    /** Name of the settings object inside the root document. */
    private const val SETTINGS_FIELD = "settings"

    /**
     * Encodes the settings into one JSON document.
     *
     * @param settings Settings to persist.
     * @return JSON text of the whole persisted state.
     */
    fun encode(settings: NoiseMeterSettings): String = json.encodeToString(
        NoiseMeterStateDto(settings = settings.toDto()),
    )

    /**
     * Decodes a JSON document back into the domain model. A missing or
     * `null` settings object yields defaults; any other non-object shape
     * fails the whole decode (`null`), as does invalid JSON.
     *
     * @param raw JSON text produced by [encode].
     * @return Decoded settings or `null` when the document is invalid or
     * structurally broken.
     */
    fun decode(raw: String): NoiseMeterSettings? = runCatching {
        val root = json.parseToJsonElement(raw).jsonObject
        val settingsObject = when (val element: JsonElement? = root[SETTINGS_FIELD]) {
            null, JsonNull -> JsonObject(emptyMap())
            is JsonObject -> element
            else -> return null
        }
        val defaults = NoiseMeterSettingsDto()
        val dto = NoiseMeterSettingsDto(
            weighting = settingsObject.fieldAsString("weighting", defaults.weighting),
            timeWeighting = settingsObject.fieldAsString("timeWeighting", defaults.timeWeighting),
            audioSource = settingsObject.fieldAsString("audioSource", defaults.audioSource),
            graphWindowSeconds = settingsObject.fieldAsInt("graphWindowSeconds", defaults.graphWindowSeconds),
            graphFloorDb = settingsObject.fieldAsFloat("graphFloorDb", defaults.graphFloorDb),
            calibrationOffsetDb = settingsObject.fieldAsFloat("calibrationOffsetDb", defaults.calibrationOffsetDb),
            calibrated = settingsObject.fieldAsBoolean("calibrated", defaults.calibrated),
            lastCalibrationReferenceDb = settingsObject.fieldAsFloat(
                "lastCalibrationReferenceDb",
                defaults.lastCalibrationReferenceDb,
            ),
        )
        dto.toSettings()
    }.getOrNull()

    /** Reads a raw JSON field, or `null` when it is missing. */
    private fun JsonObject.fieldOrNull(field: String): JsonPrimitive? = get(field) as? JsonPrimitive

    /** Reads a string field; missing, null or non-string values fall back. */
    private fun JsonObject.fieldAsString(field: String, default: String): String =
        fieldOrNull(field)?.takeIf { it.isString }?.contentOrNull ?: default

    /** Reads an integer field; missing or unparseable values fall back to [default]. */
    private fun JsonObject.fieldAsInt(field: String, default: Int): Int =
        fieldOrNull(field)?.takeIf { !it.isString }?.contentOrNull?.toIntOrNull() ?: default

    /** Reads a float field; missing or unparseable values fall back to [default]. */
    private fun JsonObject.fieldAsFloat(field: String, default: Float): Float =
        fieldOrNull(field)?.takeIf { !it.isString }?.contentOrNull?.toFloatOrNull() ?: default

    /** Reads a boolean field; missing or non-boolean values fall back to [default]. */
    private fun JsonObject.fieldAsBoolean(field: String, default: Boolean): Boolean =
        fieldOrNull(field)?.takeIf { !it.isString }?.contentOrNull?.toBooleanStrictOrNull() ?: default
}

/** Converts the domain settings into the persisted DTO. */
private fun NoiseMeterSettings.toDto(): NoiseMeterSettingsDto = NoiseMeterSettingsDto(
    weighting = weighting.name,
    timeWeighting = timeWeighting.name,
    audioSource = audioSource.name,
    graphWindowSeconds = graphWindowSeconds,
    graphFloorDb = graphFloorDb,
    calibrationOffsetDb = calibrationOffsetDb,
    calibrated = calibrated,
    lastCalibrationReferenceDb = lastCalibrationReferenceDb,
)

/**
 * Converts a decoded DTO into the domain model, falling back to defaults for
 * unknown enum names and sanitizing the graph window and calibration fields.
 */
private fun NoiseMeterSettingsDto.toSettings(): NoiseMeterSettings {
    val defaults = NoiseMeterSettings()
    val safeFloor = if (graphFloorDb.isFinite()) graphFloorDb else defaults.graphFloorDb
    val safeOffset = if (calibrationOffsetDb.isFinite()) calibrationOffsetDb else defaults.calibrationOffsetDb
    val safeReference = if (lastCalibrationReferenceDb.isFinite()) {
        lastCalibrationReferenceDb
    } else {
        defaults.lastCalibrationReferenceDb
    }
    return defaults
        .copy(
            weighting = enumOrDefault(weighting, defaults.weighting),
            timeWeighting = enumOrDefault(timeWeighting, defaults.timeWeighting),
            audioSource = enumOrDefault(audioSource, defaults.audioSource),
            calibrated = calibrated,
        )
        .withGraphWindowSeconds(graphWindowSeconds)
        .withGraphFloorDb(safeFloor)
        .withCalibrationOffsetDb(safeOffset)
        .withLastCalibrationReferenceDb(safeReference)
}

/** Resolves an enum value by name, falling back to [default] on unknown names. */
private inline fun <reified T : Enum<T>> enumOrDefault(name: String, default: T): T =
    enumValues<T>().firstOrNull { it.name == name } ?: default
