package org.lisdev.tunekit.core.music

/** Number of semitones in an octave of the equal temperament. */
const val SEMITONES_PER_OCTAVE = 12

/**
 * Octaves of scientific pitch notation supported by the tuning editor and
 * the persistence codec for note-based tuning entries.
 */
val TUNING_NOTE_OCTAVE_RANGE: IntRange = 0..8

/**
 * Naming convention of the pitch classes shown in the interface.
 *
 * @property id Stable identifier persisted in the application settings.
 */
enum class NoteNaming(val id: String) {
    /** Letter names: `C`, `C#`, `D`, … (American/English convention). */
    Letter("letter"),

    /** Solfeggio syllables: `До`, `До#`, `Ре`, … or `Do`, `Do#`, `Re`, … */
    Solfeggio("solfeggio"),
    ;

    companion object {
        /**
         * Resolves a persisted identifier back to a naming convention. An
         * unknown or missing identifier falls back to [Letter].
         *
         * @param id Persisted identifier.
         * @return Matching convention or [Letter].
         */
        fun fromId(id: String?): NoteNaming = entries.firstOrNull { it.id == id } ?: Letter
    }
}

/**
 * Name of a chromatic pitch class. Enharmonic spellings are not used:
 * accidentals are always sharps.
 *
 * @property semitoneOffset Position of the pitch class within an octave,
 * counted in semitones from `C`.
 * @property symbol Short display symbol of the pitch class, e.g. `C#`.
 */
enum class NoteName(val semitoneOffset: Int, val symbol: String) {
    C(0, "C"),
    C_SHARP(1, "C#"),
    D(2, "D"),
    D_SHARP(3, "D#"),
    E(4, "E"),
    F(5, "F"),
    F_SHARP(6, "F#"),
    G(7, "G"),
    G_SHARP(8, "G#"),
    A(9, "A"),
    A_SHARP(10, "A#"),
    B(11, "B"),
    ;

    companion object {
        /**
         * Pitch class at the given semitone offset inside an octave.
         *
         * @param offset Semitone offset within `0..11`.
         * @return Pitch class name; throws [NoSuchElementException] when the
         * offset is out of range.
         */
        fun fromOffset(offset: Int): NoteName = entries.first { it.semitoneOffset == offset }
    }
}

/**
 * A musical note: a pitch class with a scientific-pitch-notation octave
 * number, e.g. `A4`. Note frequencies are derived from [noteFrequency]
 * using the A4 reference pitch.
 *
 * @property name Pitch class of the note.
 * @property octave Scientific pitch notation octave, e.g. `4` for `A4`.
 */
data class Note(
    val name: NoteName,
    val octave: Int,
) {

    /**
     * Absolute position of the note in semitones counted from `C0`:
     * `A4` sits at [org.lisdev.tunekit.core.music.A4_SEMITONE].
     */
    val semitone: Int
        get() = octave * SEMITONES_PER_OCTAVE + name.semitoneOffset

    /** Canonical letter label of the note, e.g. `A4`. */
    val label: String
        get() = name.symbol + octave
}

/**
 * Formats a pitch class in the requested [naming] convention. Solfeggio
 * syllables use the Russian spelling (`До`, `Соль`, …) when [languageTag]
 * starts with `ru` and the international one (`Do`, `Sol`, …) otherwise.
 *
 * @param naming Naming convention to use.
 * @param languageTag BCP 47 language tag of the interface, or `null` for
 * the international English form.
 * @return Short pitch class label without an octave.
 */
fun NoteName.formatLabel(naming: NoteNaming, languageTag: String? = null): String = when (naming) {
    NoteNaming.Letter -> symbol

    NoteNaming.Solfeggio -> solfeggioLabel(russian = languageTag.isRussianLanguage())
}

/**
 * Formats the note in the requested [naming] convention, appending the
 * scientific octave number, e.g. `A4` or `Ля4`.
 *
 * @param naming Naming convention to use.
 * @param languageTag BCP 47 language tag of the interface, or `null` for
 * the international English form.
 * @return Display label of the note.
 */
fun Note.formatLabel(naming: NoteNaming, languageTag: String? = null): String =
    name.formatLabel(naming, languageTag) + octave

/** Whether the BCP 47 tag selects the Russian interface language. */
private fun String?.isRussianLanguage(): Boolean = this?.lowercase()?.startsWith("ru") == true

/** Solfeggio syllable of the pitch class in the requested language. */
private fun NoteName.solfeggioLabel(russian: Boolean): String = if (russian) {
    when (this) {
        NoteName.C -> "До"
        NoteName.C_SHARP -> "До#"
        NoteName.D -> "Ре"
        NoteName.D_SHARP -> "Ре#"
        NoteName.E -> "Ми"
        NoteName.F -> "Фа"
        NoteName.F_SHARP -> "Фа#"
        NoteName.G -> "Соль"
        NoteName.G_SHARP -> "Соль#"
        NoteName.A -> "Ля"
        NoteName.A_SHARP -> "Ля#"
        NoteName.B -> "Си"
    }
} else {
    when (this) {
        NoteName.C -> "Do"
        NoteName.C_SHARP -> "Do#"
        NoteName.D -> "Re"
        NoteName.D_SHARP -> "Re#"
        NoteName.E -> "Mi"
        NoteName.F -> "Fa"
        NoteName.F_SHARP -> "Fa#"
        NoteName.G -> "Sol"
        NoteName.G_SHARP -> "Sol#"
        NoteName.A -> "La"
        NoteName.A_SHARP -> "La#"
        NoteName.B -> "Si"
    }
}
