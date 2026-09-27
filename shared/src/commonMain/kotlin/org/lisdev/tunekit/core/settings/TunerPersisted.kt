package org.lisdev.tunekit.core.settings

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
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
data class TunerSettingsDto(
    val mode: String = TunerMode.Chromatic.name,
    val soundOnHit: Boolean = false,
    val a4Reference: Float = TunerSettings.DEFAULT_A4,
    val thresholdMinCents: Float = TunerSettings.DEFAULT_THRESHOLD_MIN,
    val thresholdMaxCents: Float = TunerSettings.DEFAULT_THRESHOLD_MAX,
    val selectedTuningId: String = TuningPreset.GUITAR_STANDARD.id,
)

/**
 * Serializable entry of a custom tuning: either a note given by its
 * absolute semitone or an explicit frequency in hertz; valid entries have
 * exactly one of the two fields set.
 */
@Serializable
data class TuningNoteDto(
    val semitone: Int? = null,
    val frequencyHz: Float? = null,
)

/**
 * Serializable custom tuning: its stable identifier, user display name and
 * ordered entries. Presets are not stored; they ship with the code.
 */
@Serializable
data class CustomTuningDto(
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
 * unit-testable and shared by every platform backend. A document that is
 * missing, cannot be parsed or carries no usable content decodes to `null`,
 * letting the caller keep its defaults; a single malformed field never
 * invalidates the whole document.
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
     * Encodes settings and user-defined tunings into one JSON document.
     *
     * @param settings Tuner settings to persist.
     * @param customTunings User-defined tunings in display order.
     * @return JSON text of the whole persisted state.
     */
    fun encode(settings: TunerSettings, customTunings: List<Tuning>): String =
        json.encodeToString(
            TunerStateDto(
                settings = settings.toDto(),
                customTunings = customTunings.map(Tuning::toDto),
            ),
        )

    /**
     * Decodes a JSON document back into domain models. The settings object
     * and the custom tunings array are decoded independently: a broken part
     * falls back to its default values while the intact part is restored,
     * so one malformed tuning never takes the settings down with it.
     *
     * @param raw JSON text produced by [encode].
     * @return Decoded state or `null` when the text itself is invalid.
     */
    fun decode(raw: String): PersistedTunerState? = runCatching {
        val root = json.parseToJsonElement(raw).jsonObject
        val settingsDto = root[SETTINGS_FIELD]?.let { element ->
            runCatching {
                json.decodeFromJsonElement(TunerSettingsDto.serializer(), element)
            }.getOrNull()
        } ?: TunerSettingsDto()
        val tuningDtos = root[CUSTOM_TUNINGS_FIELD]?.let { element ->
            runCatching {
                json.decodeFromJsonElement(
                    ListSerializer(CustomTuningDto.serializer()),
                    element,
                )
            }.getOrNull()
        } ?: emptyList()
        val tuningIds = tuningDtos.map { it.id }
        PersistedTunerState(
            settings = settingsDto.toSettings(tuningIds),
            customTunings = tuningDtos.mapNotNull(CustomTuningDto::toTuning),
        )
    }.getOrNull()
}

private fun TunerSettings.toDto(): TunerSettingsDto =
    TunerSettingsDto(
        mode = mode.name,
        soundOnHit = soundOnHit,
        a4Reference = a4Reference.takeIf { it.isFinite() } ?: TunerSettings.DEFAULT_A4,
        thresholdMinCents =
            thresholdMinCents.takeIf { it.isFinite() } ?: TunerSettings.DEFAULT_THRESHOLD_MIN,
        thresholdMaxCents =
            thresholdMaxCents.takeIf { it.isFinite() } ?: TunerSettings.DEFAULT_THRESHOLD_MAX,
        selectedTuningId = selectedTuningId,
    )

/**
 * Converts a decoded settings snapshot into the domain model, sanitizing
 * the values: the mode falls back to [TunerMode.Chromatic], the A4
 * reference and the threshold bounds are clamped to their supported ranges
 * with the lower bound kept at or below the upper one, and the selected
 * tuning falls back to the guitar standard preset when the stored
 * identifier is unknown. Non-finite floats (e.g. `1e999`, which JSON cannot
 * express as a usable value) fall back to their defaults, so a malformed
 * document never produces NaN or infinity in the domain model.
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
        a4Reference = a4Reference.sanitize(
            min = TunerSettings.A4_MIN,
            max = TunerSettings.A4_MAX,
            fallback = TunerSettings.DEFAULT_A4,
        ),
        thresholdMinCents = minOf(thresholdMin, thresholdMax),
        thresholdMaxCents = maxOf(thresholdMin, thresholdMax),
        selectedTuningId = selectedTuningId,
    )
}

/**
 * Coerces a decoded float into the given inclusive range; non-finite
 * values (NaN or infinity) fall back to [fallback] because `coerceIn`
 * returns the non-finite value unchanged and would leak it into the model.
 */
private fun Float.sanitize(min: Float, max: Float, fallback: Float): Float =
    if (isFinite()) coerceIn(min, max) else fallback

private fun Tuning.toDto(): CustomTuningDto =
    CustomTuningDto(
        id = id,
        name = customName,
        notes = notes.map(TuningNote::toDto),
    )

private fun TuningNote.toDto(): TuningNoteDto =
    when (this) {
        is TuningNote.ByNote -> TuningNoteDto(semitone = note.semitone)
        is TuningNote.ByFrequency -> {
            // A non-finite frequency would make the JSON encoder throw and
            // silently drop the whole write; encode it as an invalid entry
            // instead, which the decoder drops on read.
            val finite = frequency.takeIf { it.isFinite() && it in EDITOR_FREQUENCY_RANGE_HZ }
            TuningNoteDto(frequencyHz = finite)
        }
    }

/**
 * Converts a decoded tuning document into the domain model, dropping
 * entries that are invalid (`null` when the identifier is empty). Invalid
 * entries alone do not invalidate the tuning itself.
 */
private fun CustomTuningDto.toTuning(): Tuning? {
    if (id.isEmpty()) return null
    return Tuning(
        id = id,
        customName = name,
        notes = notes.mapNotNull(TuningNoteDto::toNote),
    )
}

/**
 * Converts a decoded tuning entry into the domain model; `null` when the
 * entry carries neither a valid note (semitones of the `0..8` octaves) nor
 * a finite frequency inside the editor range of [EDITOR_FREQUENCY_RANGE_HZ].
 */
private fun TuningNoteDto.toNote(): TuningNote? {
    val semitone = semitone
    if (semitone != null) {
        if (semitone !in NOTE_SEMITONE_RANGE) return null
        return TuningNote.ByNote(noteFromSemitone(semitone))
    }
    val frequencyHz = frequencyHz
    if (frequencyHz != null && frequencyHz.isFinite() && frequencyHz in EDITOR_FREQUENCY_RANGE_HZ) {
        return TuningNote.ByFrequency(frequencyHz)
    }
    return null
}

/** Semitones supported by the tuning editor: notes of octaves `0..8`. */
private val NOTE_SEMITONE_RANGE = 0..107

/**
 * Explicit frequencies accepted by the tuning editor in hertz; the decoder
 * drops entries outside of this range instead of trusting any positive
 * number from the document.
 */
private val EDITOR_FREQUENCY_RANGE_HZ = 1f..20000f