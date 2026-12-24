package org.lisdev.tunekit.core.settings

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import org.lisdev.tunekit.core.dsp.Waveform

/**
 * Serializable snapshot of the generator settings kept in the persistent
 * store. The waveform is stored by name so the JSON stays readable; unknown
 * values on read fall back to defaults together with malformed fields.
 */
@Serializable
internal data class GeneratorSettingsDto(
    val frequencyHz: Float = GeneratorSettings.DEFAULT_FREQUENCY_HZ,
    val waveform: String = Waveform.Sine.name,
    val stepHz: Float = GeneratorSettings.DEFAULT_STEP_HZ,
)

/**
 * Root document of the generator store: a single settings object.
 */
@Serializable
internal data class GeneratorStateDto(
    val settings: GeneratorSettingsDto = GeneratorSettingsDto(),
)

/**
 * Pure codec of the persisted generator settings: converts the domain model
 * to JSON and back without platform dependencies or coroutines, so it is
 * shared by every platform backend and unit-testable.
 *
 * A broken document decodes to `null` so the caller never overwrites possibly
 * intact data; a missing or `null` settings object yields the defaults, and a
 * single malformed or unknown field falls back to its default without
 * invalidating the neighbouring fields. The frequency and step are sanitized
 * to the supported range and option list. Legacy documents storing the step
 * as an integer (before the 0.1 Hz option was added) decode to the matching
 * float step.
 */
internal object GeneratorPersistedCodec {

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
    fun encode(settings: GeneratorSettings): String = json.encodeToString(
        GeneratorStateDto(settings = settings.toDto()),
    )

    /**
     * Decodes a JSON document back into the domain model. A missing or `null`
     * settings object yields defaults; any other non-object shape fails the
     * whole decode (`null`), as does invalid JSON.
     *
     * @param raw JSON text produced by [encode].
     * @return Decoded settings or `null` when the document is invalid or
     * structurally broken.
     */
    fun decode(raw: String): GeneratorSettings? = runCatching {
        val root = json.parseToJsonElement(raw).jsonObject
        val settingsObject = when (val element: JsonElement? = root[SETTINGS_FIELD]) {
            null, JsonNull -> JsonObject(emptyMap())
            is JsonObject -> element
            else -> return null
        }
        val defaults = GeneratorSettingsDto()
        val dto = GeneratorSettingsDto(
            frequencyHz = settingsObject.fieldAsFloat("frequencyHz", defaults.frequencyHz),
            waveform = settingsObject.fieldAsString("waveform", defaults.waveform),
            stepHz = settingsObject.fieldAsFloat("stepHz", defaults.stepHz),
        )
        dto.toSettings()
    }.getOrNull()

    /** Reads a raw JSON field, or `null` when it is missing. */
    private fun JsonObject.fieldOrNull(field: String): JsonPrimitive? = get(field) as? JsonPrimitive

    /** Reads a string field; missing, null or non-string values fall back. */
    private fun JsonObject.fieldAsString(field: String, default: String): String =
        fieldOrNull(field)?.takeIf { it.isString }?.contentOrNull ?: default

    /**
     * Reads a float field; missing or unparseable values fall back to
     * [default]. A non-finite literal is passed through so the settings
     * sanitizing replaces it with the default instead of leaking NaN.
     */
    private fun JsonObject.fieldAsFloat(field: String, default: Float): Float =
        fieldOrNull(field)?.takeIf { !it.isString }?.contentOrNull?.toFloatOrNull() ?: default
}

/** Converts the domain settings into the persisted DTO. */
private fun GeneratorSettings.toDto(): GeneratorSettingsDto = GeneratorSettingsDto(
    frequencyHz = frequencyHz.takeIf { it.isFinite() } ?: GeneratorSettings.DEFAULT_FREQUENCY_HZ,
    waveform = waveform.name,
    stepHz = stepHz,
)

/**
 * Converts a decoded DTO into the domain model, falling back to defaults for
 * unknown waveform names and sanitizing the frequency and step.
 */
private fun GeneratorSettingsDto.toSettings(): GeneratorSettings {
    val defaults = GeneratorSettings()
    val safeFrequency = if (frequencyHz.isFinite()) {
        frequencyHz.coerceIn(GeneratorSettings.MIN_FREQUENCY_HZ, GeneratorSettings.MAX_FREQUENCY_HZ)
    } else {
        GeneratorSettings.DEFAULT_FREQUENCY_HZ
    }
    val safeStep = GeneratorSettings.STEP_OPTIONS
        .firstOrNull { option -> option == stepHz }
        ?: GeneratorSettings.DEFAULT_STEP_HZ
    return GeneratorSettings(
        frequencyHz = safeFrequency,
        waveform = enumOrDefault(waveform, defaults.waveform),
        stepHz = safeStep,
    )
}

/** Resolves an enum value by name, falling back to [default] on unknown names. */
private inline fun <reified T : Enum<T>> enumOrDefault(name: String, default: T): T =
    enumValues<T>().firstOrNull { it.name == name } ?: default
