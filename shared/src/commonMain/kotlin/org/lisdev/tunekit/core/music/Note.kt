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

    /** Localized solfeggio syllables, e.g. Russian `До` or English `Do`. */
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
