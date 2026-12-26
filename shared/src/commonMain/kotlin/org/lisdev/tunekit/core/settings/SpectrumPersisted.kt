package org.lisdev.tunekit.core.settings

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import org.lisdev.tunekit.core.audio.AudioChannelPreference
import org.lisdev.tunekit.core.audio.AudioSourcePreference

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
    val averaging: String = SpectrumAveraging.Ms100.name,
    val scale: String = SpectrumScale.Log.name,
    val dbfsScale: String = SpectrumDbfsScale.Linear.name,
    val floorDb: Float = SpectrumSettings.DEFAULT_FLOOR_DB,
    val peakHold: String = SpectrumPeakHold.Seconds1.name,
    val mapHistorySeconds: Int = SpectrumSettings.DEFAULT_MAP_HISTORY_SECONDS,
    val recordFormat: String = SpectrumRecordFormat.WavAndPng.name,
    val audioSource: String = AudioSourcePreference.Auto.name,
    val audioChannel: String = AudioChannelPreference.Sum.name,
)

/**
 * Root document of the spectrum store: a single settings object.
 */
@Serializable
internal data class SpectrumStateDto(val settings: SpectrumSettingsDto = SpectrumSettingsDto())

/**
 * Pure codec of the persisted spectrum settings: converts the domain model
 * to JSON and back without platform dependencies or coroutines, so it is
 * shared by every platform backend and unit-testable.
 *
 * A broken document decodes to `null` so the caller never overwrites
 * possibly intact data; a single malformed or unknown field falls back to
 * its default without invalidating the neighbouring fields, and the floor
 * and map history are clamped to their supported ranges. The legacy
 * enum-based `mapHistory` field (`Seconds5`/`Seconds10`/`Seconds30`) is
 * migrated to `mapHistorySeconds` on read.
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
        val legacyHistory = settingsObject.fieldOrNull("mapHistory")?.takeIf { it.isString }?.contentOrNull
        val historySeconds = settingsObject.fieldAsInt("mapHistorySeconds", Int.MIN_VALUE).let { value ->
            when {
                value != Int.MIN_VALUE -> value

                legacyHistory != null -> legacyMapHistorySeconds(legacyHistory)
                    ?: SpectrumSettings.DEFAULT_MAP_HISTORY_SECONDS

                else -> defaults.mapHistorySeconds
            }
        }
        val dto = SpectrumSettingsDto(
            viewMode = settingsObject.fieldAsString("viewMode", defaults.viewMode),
            fftSize = settingsObject.fieldAsString("fftSize", defaults.fftSize),
            overlap = settingsObject.fieldAsString("overlap", defaults.overlap),
            averaging = settingsObject.fieldAsString("averaging", defaults.averaging),
            scale = settingsObject.fieldAsString("scale", defaults.scale),
            dbfsScale = settingsObject.fieldAsString("dbfsScale", defaults.dbfsScale),
            floorDb = settingsObject.fieldAsFloat("floorDb", defaults.floorDb),
            peakHold = settingsObject.fieldAsString("peakHold", defaults.peakHold),
            mapHistorySeconds = historySeconds,
            recordFormat = settingsObject.fieldAsString("recordFormat", defaults.recordFormat),
            audioSource = settingsObject.fieldAsString("audioSource", defaults.audioSource),
            audioChannel = settingsObject.fieldAsString("audioChannel", defaults.audioChannel),
        )
        dto.toSettings()
    }.getOrNull()

    /** Reads a raw JSON field, or `null` when it is missing. */
    private fun JsonObject.fieldOrNull(field: String): JsonPrimitive? = get(field) as? JsonPrimitive

    /** Reads a string field; missing, null or non-string values fall back. */
    private fun JsonObject.fieldAsString(field: String, default: String): String =
        fieldOrNull(field)?.takeIf { it.isString }?.contentOrNull ?: default

    /**
     * Reads an integer field; missing or unparseable values fall back to
     * [default].
     */
    private fun JsonObject.fieldAsInt(field: String, default: Int): Int =
        fieldOrNull(field)?.takeIf { !it.isString }?.contentOrNull?.toIntOrNull() ?: default

    /**
     * Reads a float field; missing or unparseable values fall back to
     * [default]. A non-finite literal is passed through so [SpectrumSettings.withFloorDb]
     * replaces it with the default instead of leaking NaN/infinity.
     */
    private fun JsonObject.fieldAsFloat(field: String, default: Float): Float =
        fieldOrNull(field)?.takeIf { !it.isString }?.contentOrNull?.toFloatOrNull() ?: default

    /** Maps the removed legacy map-history enum names to seconds. */
    private fun legacyMapHistorySeconds(name: String): Int? = when (name) {
        "Seconds5" -> 5
        "Seconds10" -> 10
        "Seconds30" -> 30
        else -> null
    }
}

/** Converts the domain settings into the persisted DTO. */
private fun SpectrumSettings.toDto(): SpectrumSettingsDto = SpectrumSettingsDto(
    viewMode = viewMode.name,
    fftSize = fftSize.name,
    overlap = overlap.name,
    averaging = averaging.name,
    scale = scale.name,
    dbfsScale = dbfsScale.name,
    floorDb = floorDb.takeIf { it.isFinite() } ?: SpectrumSettings.DEFAULT_FLOOR_DB,
    peakHold = peakHold.name,
    mapHistorySeconds = mapHistorySeconds,
    recordFormat = recordFormat.name,
    audioSource = audioSource.name,
    audioChannel = audioChannel.name,
)

/**
 * Converts a decoded DTO into the domain model, falling back to defaults for
 * unknown enum names and sanitizing the floor and map history.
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
            dbfsScale = enumOrDefault(dbfsScale, defaults.dbfsScale),
            peakHold = enumOrDefault(peakHold, defaults.peakHold),
            recordFormat = enumOrDefault(recordFormat, defaults.recordFormat),
            audioSource = enumOrDefault(audioSource, defaults.audioSource),
            audioChannel = enumOrDefault(audioChannel, defaults.audioChannel),
        )
        .withFloorDb(safeFloor)
        .withMapHistorySeconds(mapHistorySeconds)
}

/** Resolves an enum value by name, falling back to [default] on unknown names. */
private inline fun <reified T : Enum<T>> enumOrDefault(name: String, default: T): T =
    enumValues<T>().firstOrNull { it.name == name } ?: default
