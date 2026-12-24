package org.lisdev.tunekit.core.music

/**
 * A single entry of a tuning, specified either by its musical note or by
 * an explicit frequency.
 */
sealed interface TuningNote {

    /**
     * Tuning entry specified by its musical note; its frequency is derived
     * from the A4 reference pitch.
     */
    data class ByNote(val note: Note) : TuningNote

    /**
     * Tuning entry specified by an explicit frequency in hertz; independent
     * of the A4 reference pitch.
     */
    data class ByFrequency(val frequency: Float) : TuningNote
}

/**
 * Built-in tunings shipped with the tool. Each preset exposes its notes
 * through [notesOf].
 *
 * @property id Stable identifier used in settings and persistence.
 */
enum class TuningPreset(val id: String) {
    GUITAR_STANDARD("guitar_standard"),
    C_SHARP_STANDARD("c_sharp_standard"),
    DROP_D("drop_d"),
    OPEN_G("open_g"),
    DROP_A("drop_a"),
    DROP_B("drop_b"),
    SEVEN_STRING_STANDARD("seven_string_standard"),
    BASS_STANDARD("bass_standard"),
    UKULELE("ukulele"),
    ;

    companion object {
        /**
         * Resolves a preset by its stable identifier.
         *
         * @param id Identifier stored in settings.
         * @return Matching preset or `null` when the identifier is unknown.
         */
        fun fromId(id: String): TuningPreset? = entries.firstOrNull { it.id == id }

        /**
         * Notes of the preset in display order, low to high.
         *
         * @param preset Preset whose notes are requested.
         * @return Immutable list of tuning notes.
         */
        fun notesOf(preset: TuningPreset): List<TuningNote> {
            fun note(symbol: NoteName, octave: Int) = TuningNote.ByNote(Note(symbol, octave))

            return when (preset) {
                GUITAR_STANDARD -> listOf(
                    note(NoteName.E, 2),
                    note(NoteName.A, 2),
                    note(NoteName.D, 3),
                    note(NoteName.G, 3),
                    note(NoteName.B, 3),
                    note(NoteName.E, 4),
                )

                C_SHARP_STANDARD -> listOf(
                    note(NoteName.C_SHARP, 2),
                    note(NoteName.F_SHARP, 2),
                    note(NoteName.B, 2),
                    note(NoteName.E, 3),
                    note(NoteName.G_SHARP, 3),
                    note(NoteName.C_SHARP, 4),
                )

                DROP_D -> listOf(
                    note(NoteName.D, 2),
                    note(NoteName.A, 2),
                    note(NoteName.D, 3),
                    note(NoteName.G, 3),
                    note(NoteName.B, 3),
                    note(NoteName.E, 4),
                )

                OPEN_G -> listOf(
                    note(NoteName.D, 2),
                    note(NoteName.G, 2),
                    note(NoteName.D, 3),
                    note(NoteName.G, 3),
                    note(NoteName.B, 3),
                    note(NoteName.D, 4),
                )

                DROP_A -> listOf(
                    note(NoteName.A, 1),
                    note(NoteName.E, 2),
                    note(NoteName.A, 2),
                    note(NoteName.D, 3),
                    note(NoteName.F_SHARP, 3),
                    note(NoteName.B, 3),
                )

                DROP_B -> listOf(
                    note(NoteName.B, 1),
                    note(NoteName.F_SHARP, 2),
                    note(NoteName.B, 2),
                    note(NoteName.E, 3),
                    note(NoteName.G_SHARP, 3),
                    note(NoteName.C_SHARP, 4),
                )

                SEVEN_STRING_STANDARD -> listOf(
                    note(NoteName.E, 2),
                    note(NoteName.A, 2),
                    note(NoteName.D, 3),
                    note(NoteName.G, 3),
                    note(NoteName.B, 3),
                    note(NoteName.E, 4),
                    note(NoteName.A, 4),
                )

                BASS_STANDARD -> listOf(
                    note(NoteName.E, 1),
                    note(NoteName.A, 1),
                    note(NoteName.D, 2),
                    note(NoteName.G, 2),
                )

                UKULELE -> listOf(
                    note(NoteName.G, 4),
                    note(NoteName.C, 4),
                    note(NoteName.E, 4),
                    note(NoteName.A, 4),
                )
            }
        }
    }
}

/**
 * A tuning: an ordered set of target notes used by the tuner in the
 * automatic mode. Either a built-in [TuningPreset] or a custom user
 * tuning with its own name.
 *
 * @property id Stable identifier stored in settings.
 * @property preset Non-null for built-in tunings whose display name comes
 * from string resources.
 * @property customName User-defined display name; used only when
 * [preset] is `null`.
 * @property notes Notes of the tuning in display order, low to high.
 */
data class Tuning(
    val id: String,
    val preset: TuningPreset? = null,
    val customName: String = "",
    val notes: List<TuningNote>,
) {

    /** Whether this tuning is one of the built-in presets. */
    val isPreset: Boolean
        get() = preset != null

    companion object {
        /**
         * Wraps a built-in preset into a [Tuning].
         *
         * @param preset Preset to wrap.
         * @return Tuning with the preset notes and identifier.
         */
        fun ofPreset(preset: TuningPreset): Tuning =
            Tuning(id = preset.id, preset = preset, notes = TuningPreset.notesOf(preset))

        /**
         * All built-in tuning presets.
         *
         * @return Tunings in the declaration order of [TuningPreset].
         */
        fun presets(): List<Tuning> = TuningPreset.entries.map { ofPreset(it) }
    }
}
