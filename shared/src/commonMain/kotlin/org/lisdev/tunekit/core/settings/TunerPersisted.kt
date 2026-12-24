package org.lisdev.tunekit.core.settings

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import org.lisdev.tunekit.core.dsp.PitchAlgorithm
import org.lisdev.tunekit.core.music.SEMITONES_PER_OCTAVE
import org.lisdev.tunekit.core.music.TUNING_NOTE_FREQUENCY_RANGE_HZ
import org.lisdev.tunekit.core.music.TUNING_NOTE_OCTAVE_RANGE
import org.lisdev.tunekit.core.music.Tuning
import org.lisdev.tunekit.core.music.TuningNote
import org.lisdev.tunekit.core.music.TuningPreset
import org.lisdev.tunekit.core.music.noteFromSemitone

/**
 * Serializable snapshot of the tuner settings kept in the persistent store.
 *
 * The mode is stored by its enum name to keep the JSON readable; unknown
 * values on read fall back to [TunerMode.Chromatic], so renames of the
 * enum stay compatible with documents written by older versions.
 */
@Serializable
internal data class TunerSettingsDto(
    val mode: String = TunerMode.Chromatic.name,
    val soundOnHit: Boolean = false,
    val thresholdMinCents: Float = TunerSettings.DEFAULT_THRESHOLD_MIN,
    val thresholdMaxCents: Float = TunerSettings.DEFAULT_THRESHOLD_MAX,
    val selectedTuningId: String = TuningPreset.GUITAR_STANDARD.id,
    val pitchAlgorithm: String = PitchAlgorithm.Yin.name,
)

/**
 * Serializable entry of a custom tuning: either a note given by its
 * absolute semitone or an explicit frequency in hertz; valid entries have
 * exactly one of the two fields set.
 */
@Serializable
internal data class TuningNoteDto(val semitone: Int? = null, val frequencyHz: Float? = null)

/**
 * Serializable custom tuning: its stable identifier, user display name and
 * ordered entries. Presets are not stored; they ship with the code.
 */
@Serializable
internal data class CustomTuningDto(
    val id: String = "",
    val name: String = "",
    val notes: List<TuningNoteDto> = emptyList(),
)

/**
 * Root document of the tuner store: settings plus user-defined tunings.
 */
@Serializable
internal data class TunerStateDto(
    val settings: TunerSettingsDto = TunerSettingsDto(),
    val customTunings: List<CustomTuningDto> = emptyList(),
)

/**
 * Pure codec of the persisted tuner state. It converts the domain models to
 * JSON and back without platform dependencies or coroutines, so it is
 * unit-testable and shared by every platform backend. A missing or
 * structurally broken document decodes to `null`, letting the caller keep
 * its defaults without ever overwriting the possibly intact stored data; a
 * single malformed field inside a well-formed document falls back to its
 * default value without invalidating the rest.
 */
internal object TunerPersistedCodec {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    /** Name of the settings object inside the root document. */
    private const val SETTINGS_FIELD = "settings"

    /** Name of the custom tunings array inside the root document. */
    private const val CUSTOM_TUNINGS_FIELD = "customTunings"

    /**
     * Name of the legacy A4 field kept in documents written by older versions,
     * where the reference pitch still lived in the tuner settings.
     */
    private const val LEGACY_A4_FIELD = "a4Reference"

    /**
     * Encodes settings and user-defined tunings into one JSON document.
     *
     * @param settings Tuner settings to persist.
     * @param customTunings User-defined tunings in display order.
     * @return JSON text of the whole persisted state.
     */
    fun encode(settings: TunerSettings, customTunings: List<Tuning>): String = json.encodeToString(
        TunerStateDto(
            settings = settings.toDto(),
            customTunings = customTunings.map(Tuning::toDto),
        ),
    )

    /**
     * Decodes a JSON document back into domain models. The settings object
     * is decoded field by field, so a malformed field falls back to its
     * default without taking the neighbouring fields down with it. A
     * structurally broken part (a non-object settings section or a
     * non-array custom tunings section) makes the whole decode return
     * `null`: the caller then keeps its defaults and never overwrites the
     * possibly intact stored document.
     *
     * @param raw JSON text produced by [encode].
     * @return Decoded state or `null` when the text is invalid or part of
     * the document is structurally broken.
     */
    fun decode(raw: String): PersistedTunerState? = runCatching {
        val root = json.parseToJsonElement(raw).jsonObject
        val settingsDto = root[SETTINGS_FIELD].decodeSettings() ?: return null
        val tuningDtos = root[CUSTOM_TUNINGS_FIELD].decodeTunings() ?: return null
        val tuningIds = tuningDtos.map { it.id }
        PersistedTunerState(
            settings = settingsDto.toSettings(tuningIds),
            customTunings = tuningDtos.mapNotNull(CustomTuningDto::toTuning),
        )
    }.getOrNull()

    /**
     * Extracts the A4 reference pitch from a tuner document written by older
     * versions, where the reference lived in the tuner settings. Used once by
     * the platform application settings store to migrate the stored value.
     * Returns `null` when the document is unreadable or has no A4 field;
     * out-of-range values are clamped to the supported range.
     *
     * @param raw JSON text of a tuner document.
     * @return Legacy A4 reference pitch in hertz or `null`.
     */
    fun decodeLegacyA4Reference(raw: String): Float? = runCatching {
        val settings = json.parseToJsonElement(raw).jsonObject[SETTINGS_FIELD] as? JsonObject ?: return null
        val value = (settings[LEGACY_A4_FIELD] as? JsonPrimitive)?.contentOrNull?.toFloatOrNull() ?: return null
        A4Reference.sanitize(value)
    }.getOrNull()

    /**
     * Decodes the settings section: a missing section or an explicit `null`
     * yields the defaults, a well-formed object is decoded field by field,
     * and any other shape fails the whole decode ([null]) because the
     * stored settings cannot be interpreted safely.
     */
    private fun JsonElement?.decodeSettings(): TunerSettingsDto? = when (this) {
        null, JsonNull -> TunerSettingsDto()
        is JsonObject -> decodeSettingsFields()
        else -> null
    }

    /**
     * Decodes the custom tunings section: a missing section or an explicit
     * `null` yields an empty list (a document without tunings), a
     * well-formed array is decoded as-is, and any other shape (or an array
     * the decoder refuses) fails the whole decode ([null]) because the
     * stored tunings cannot be interpreted safely.
     */
    private fun JsonElement?.decodeTunings(): List<CustomTuningDto>? = when (this) {
        null, JsonNull -> emptyList()

        is JsonArray -> runCatching {
            json.decodeFromJsonElement(ListSerializer(CustomTuningDto.serializer()), this)
        }.getOrNull()

        else -> null
    }

    /**
     * Reads the settings fields one by one, so a single malformed field
     * falls back to its default while the intact neighbours survive.
     */
    private fun JsonObject.decodeSettingsFields(): TunerSettingsDto {
        val defaults = TunerSettingsDto()
        return TunerSettingsDto(
            mode = fieldAsString("mode", defaults.mode),
            soundOnHit = fieldAsBoolean("soundOnHit", defaults.soundOnHit),
            thresholdMinCents = fieldAsFloat("thresholdMinCents", defaults.thresholdMinCents),
            thresholdMaxCents = fieldAsFloat("thresholdMaxCents", defaults.thresholdMaxCents),
            selectedTuningId = fieldAsString("selectedTuningId", defaults.selectedTuningId),
            pitchAlgorithm = fieldAsString("pitchAlgorithm", defaults.pitchAlgorithm),
        )
    }

    /** Reads a string field; non-primitive or non-string values fall back. */
    private fun JsonObject.fieldAsString(field: String, default: String): String =
        (get(field) as? JsonPrimitive)?.contentOrNull ?: default

    /** Reads a boolean field; non-boolean values fall back to [default]. */
    private fun JsonObject.fieldAsBoolean(field: String, default: Boolean): Boolean =
        (get(field) as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() ?: default

    /**
     * Reads a float field. Unparseable values fall back to [default]; a
     * literal that overflows to infinity is returned as-is so that
     * [Float.sanitize] can replace it with the default after clamping.
     */
    private fun JsonObject.fieldAsFloat(field: String, default: Float): Float =
        (get(field) as? JsonPrimitive)?.contentOrNull?.toFloatOrNull() ?: default
}

private fun TunerSettings.toDto(): TunerSettingsDto = TunerSettingsDto(
    mode = mode.name,
    soundOnHit = soundOnHit,
    thresholdMinCents =
    thresholdMinCents.takeIf { it.isFinite() } ?: TunerSettings.DEFAULT_THRESHOLD_MIN,
    thresholdMaxCents =
    thresholdMaxCents.takeIf { it.isFinite() } ?: TunerSettings.DEFAULT_THRESHOLD_MAX,
    selectedTuningId = selectedTuningId,
    pitchAlgorithm = pitchAlgorithm.name,
)

/**
 * Converts a decoded settings snapshot into the domain model, sanitizing
 * the values: the mode falls back to [TunerMode.Chromatic], the threshold
 * bounds are clamped to their supported ranges with the lower bound kept at
 * or below the upper one, and the selected tuning falls back to the guitar
 * standard preset when the stored identifier is unknown. Non-finite floats
 * (e.g. `1e999`, which JSON cannot express as a usable value) fall back to
 * their defaults, so a malformed document never produces NaN or infinity in
 * the domain model.
 */
private fun TunerSettingsDto.toSettings(validTuningIds: Collection<String>): TunerSettings {
    val thresholdMin = thresholdMinCents.sanitize(
        min = -TunerSettings.THRESHOLD_LIMIT,
        max = TunerSettings.THRESHOLD_LIMIT,
        fallback = TunerSettings.DEFAULT_THRESHOLD_MIN,
    )
    val thresholdMax = thresholdMaxCents.sanitize(
        min = -TunerSettings.THRESHOLD_LIMIT,
        max = TunerSettings.THRESHOLD_LIMIT,
        fallback = TunerSettings.DEFAULT_THRESHOLD_MAX,
    )
    val selectedTuningId = selectedTuningId
        .takeIf { it in validTuningIds || TuningPreset.fromId(it) != null }
        ?: TuningPreset.GUITAR_STANDARD.id
    return TunerSettings(
        mode = runCatching { TunerMode.valueOf(mode) }.getOrDefault(TunerMode.Chromatic),
        soundOnHit = soundOnHit,
        thresholdMinCents = minOf(thresholdMin, thresholdMax),
        thresholdMaxCents = maxOf(thresholdMin, thresholdMax),
        selectedTuningId = selectedTuningId,
        pitchAlgorithm = runCatching { PitchAlgorithm.valueOf(pitchAlgorithm) }
            .getOrDefault(PitchAlgorithm.Yin),
    )
}

/**
 * Coerces a decoded float into the given inclusive range; non-finite
 * values (NaN or infinity) fall back to [fallback] because `coerceIn`
 * returns the non-finite value unchanged and would leak it into the model.
 */
private fun Float.sanitize(min: Float, max: Float, fallback: Float): Float =
    if (isFinite()) coerceIn(min, max) else fallback

private fun Tuning.toDto(): CustomTuningDto = CustomTuningDto(
    id = id,
    name = customName,
    notes = notes.map(TuningNote::toDto),
)

private fun TuningNote.toDto(): TuningNoteDto = when (this) {
    is TuningNote.ByNote -> TuningNoteDto(semitone = note.semitone)

    is TuningNote.ByFrequency -> {
        // A non-finite or out-of-range frequency would make the JSON
        // encoder throw or leave an undetectable note; encode it as an
        // invalid entry instead, which the decoder drops on read.
        val valid = frequency.takeIf { it.isFinite() && it in TUNING_NOTE_FREQUENCY_RANGE_HZ }
        TuningNoteDto(frequencyHz = valid)
    }
}

/**
 * Converts a decoded tuning document into the domain model, dropping
 * entries that are invalid (`null` when the identifier is empty or collides
 * with a built-in preset identifier). Invalid entries alone do not
 * invalidate the tuning itself.
 */
private fun CustomTuningDto.toTuning(): Tuning? {
    if (id.isEmpty() || TuningPreset.fromId(id) != null) return null
    return Tuning(
        id = id,
        customName = name,
        notes = notes.mapNotNull(TuningNoteDto::toNote),
    )
}

/**
 * Converts a decoded tuning entry into the domain model; `null` when the
 * entry carries neither a valid note (an octave from
 * [TUNING_NOTE_OCTAVE_RANGE]) nor a finite frequency inside the detection
 * range of the tuner (see [TUNING_NOTE_FREQUENCY_RANGE_HZ]).
 */
private fun TuningNoteDto.toNote(): TuningNote? {
    val semitone = semitone
    if (semitone != null) {
        if (semitone !in NOTE_SEMITONE_RANGE) return null
        return TuningNote.ByNote(noteFromSemitone(semitone))
    }
    val frequencyHz = frequencyHz
    if (frequencyHz != null && frequencyHz.isFinite() && frequencyHz in TUNING_NOTE_FREQUENCY_RANGE_HZ) {
        return TuningNote.ByFrequency(frequencyHz)
    }
    return null
}

/** Semitones covered by the octaves supported by the tuning editor. */
private val NOTE_SEMITONE_RANGE = TUNING_NOTE_OCTAVE_RANGE.let { octaves ->
    val first = octaves.first * SEMITONES_PER_OCTAVE
    val last = (octaves.last + 1) * SEMITONES_PER_OCTAVE - 1
    first..last
}
