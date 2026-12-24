package org.lisdev.tunekit.core.settings

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Serializable snapshot of the spectrum settings kept in the persistent
 * store. Enums are stored by their names so the JSON stays readable; unknown
 * values on read fall back to their defaults together with every other
 * malformed field.
 */
@Serializable
internal data class SpectrumSettingsDto(
    val viewMode: String = SpectrumViewMode.Spectrum.name,
    val fftSize: String = SpectrumFftSize.Fft4096.name,
    val overlap: String = SpectrumOverlap.Percent50.name,
    val averaging: String = SpectrumAveraging.Ms300.name,
    val scale: String = SpectrumScale.Log.name,
    val floorDb: Float = SpectrumSettings.DEFAULT_FLOOR_DB,
    val peakHold: String = SpectrumPeakHold.Seconds5.name,
    val mapHistory: String = SpectrumMapHistory.Seconds10.name,
    val recordFormat: String = SpectrumRecordFormat.WavAndPng.name,
)

/**
 * Root document of the spectrum store: a single settings object.
 */
@Serializable
internal data class SpectrumStateDto(
    val settings: SpectrumSettingsDto = SpectrumSettingsDto(),
)

/**
 * Pure codec of the persisted spectrum settings: converts the domain model
 * to JSON and back without platform dependencies or coroutines, so it is
 * shared by every platform backend and unit-testable.
 *
 * A broken document decodes to `null` so the caller never overwrites
 * possibly intact data; a single malformed or unknown field falls back to
 * its default without invalidating the neighbouring fields, and the floor
 * is clamped/snapped to the supported slider range.
 */
internal object SpectrumPersistedCodec {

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
    fun encode(settings: SpectrumSettings): String = json.encodeToString(
        SpectrumStateDto(settings = settings.toDto()),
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
    fun decode(raw: String): SpectrumSettings? = runCatching {
        val root = json.parseToJsonElement(raw).jsonObject
        val settingsObject = when (val element: JsonElement? = root[SETTINGS_FIELD]) {
            null, JsonNull -> JsonObject(emptyMap())
            is JsonObject -> element
            else -> return null
        }
        val defaults = SpectrumSettingsDto()
        val dto = SpectrumSettingsDto(
            viewMode = settingsObject.fieldAsString("viewMode", defaults.viewMode),
            fftSize = settingsObject.fieldAsString("fftSize", defaults.fftSize),
            overlap = settingsObject.fieldAsString("overlap", defaults.overlap),
            averaging = settingsObject.fieldAsString("averaging", defaults.averaging),
            scale = settingsObject.fieldAsString("scale", defaults.scale),
            floorDb = settingsObject.fieldAsFloat("floorDb", defaults.floorDb),
            peakHold = settingsObject.fieldAsString("peakHold", defaults.peakHold),
            mapHistory = settingsObject.fieldAsString("mapHistory", defaults.mapHistory),
            recordFormat = settingsObject.fieldAsString("recordFormat", defaults.recordFormat),
        )
        dto.toSettings()
    }.getOrNull()

    /** Reads a string field; missing, null or non-string values fall back. */
    private fun JsonObject.fieldAsString(field: String, default: String): String =
        (get(field) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: default

    /**
     * Reads a float field; missing or unparseable values fall back to
     * [default]. A non-finite literal is passed through so [SpectrumSettings.withFloorDb]
     * replaces it with the default instead of leaking NaN/infinity.
     */
    private fun JsonObject.fieldAsFloat(field: String, default: Float): Float =
        (get(field) as? JsonPrimitive)?.takeIf { !it.isString }?.contentOrNull?.toFloatOrNull() ?: default
}

/** Converts the domain settings into the persisted DTO. */
private fun SpectrumSettings.toDto(): SpectrumSettingsDto = SpectrumSettingsDto(
    viewMode = viewMode.name,
    fftSize = fftSize.name,
    overlap = overlap.name,
    averaging = averaging.name,
    scale = scale.name,
    floorDb = floorDb.takeIf { it.isFinite() } ?: SpectrumSettings.DEFAULT_FLOOR_DB,
    peakHold = peakHold.name,
    mapHistory = mapHistory.name,
    recordFormat = recordFormat.name,
)

/**
 * Converts a decoded DTO into the domain model, falling back to defaults for
 * unknown enum names and sanitizing the floor.
 */
private fun SpectrumSettingsDto.toSettings(): SpectrumSettings {
    val defaults = SpectrumSettings()
    val safeFloor = if (floorDb.isFinite()) floorDb else SpectrumSettings.DEFAULT_FLOOR_DB
    return defaults
        .copy(
            viewMode = enumOrDefault(viewMode, defaults.viewMode),
            fftSize = enumOrDefault(fftSize, defaults.fftSize),
            overlap = enumOrDefault(overlap, defaults.overlap),
            averaging = enumOrDefault(averaging, defaults.averaging),
            scale = enumOrDefault(scale, defaults.scale),
            peakHold = enumOrDefault(peakHold, defaults.peakHold),
            mapHistory = enumOrDefault(mapHistory, defaults.mapHistory),
            recordFormat = enumOrDefault(recordFormat, defaults.recordFormat),
        )
        .withFloorDb(safeFloor)
}

/** Resolves an enum value by name, falling back to [default] on unknown names. */
private inline fun <reified T : Enum<T>> enumOrDefault(name: String, default: T): T =
    enumValues<T>().firstOrNull { it.name == name } ?: default
