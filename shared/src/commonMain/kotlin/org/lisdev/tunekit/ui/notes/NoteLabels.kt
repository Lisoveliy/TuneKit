package org.lisdev.tunekit.ui.notes

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.lisdev.tunekit.core.music.Note
import org.lisdev.tunekit.core.music.NoteName
import org.lisdev.tunekit.core.music.NoteNaming
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.note_solfeggio_a
import tunekit.shared.generated.resources.note_solfeggio_a_sharp
import tunekit.shared.generated.resources.note_solfeggio_b
import tunekit.shared.generated.resources.note_solfeggio_c
import tunekit.shared.generated.resources.note_solfeggio_c_sharp
import tunekit.shared.generated.resources.note_solfeggio_d
import tunekit.shared.generated.resources.note_solfeggio_d_sharp
import tunekit.shared.generated.resources.note_solfeggio_e
import tunekit.shared.generated.resources.note_solfeggio_f
import tunekit.shared.generated.resources.note_solfeggio_f_sharp
import tunekit.shared.generated.resources.note_solfeggio_g
import tunekit.shared.generated.resources.note_solfeggio_g_sharp

/**
 * Application-wide note naming convention provided by [org.lisdev.tunekit.App].
 * Previews and standalone compositions fall back to letter notation.
 */
val LocalNoteNaming = staticCompositionLocalOf { NoteNaming.Letter }

/**
 * Immutable formatter of note labels for the current naming convention and
 * interface language. Remembered once per composition and safe to use inside
 * non-composable loops and list builders.
 *
 * @property naming Naming convention to use.
 * @property solfeggioLabels Localized solfeggio syllables indexed by pitch
 * class semitone offset (`0..11`).
 */
@Immutable
data class NoteLabeler(
    val naming: NoteNaming,
    val solfeggioLabels: List<String>,
) {

    /**
     * Formats a musical note in the configured convention.
     *
     * @param note Note to format.
     * @return Display label, e.g. `A4` or `Ля4`.
     */
    fun label(note: Note): String = label(note.name) + note.octave

    /**
     * Formats a pitch class without an octave in the configured convention.
     *
     * @param name Pitch class to format.
     * @return Display label, e.g. `A` or `Ля`.
     */
    fun label(name: NoteName): String = when (naming) {
        NoteNaming.Letter -> name.symbol
        NoteNaming.Solfeggio -> solfeggioLabels.getOrElse(name.semitoneOffset) { name.symbol }
    }
}

/**
 * Returns the note label formatter for the current composition, following
 * the application note convention and the currently applied interface
 * language resolved through Compose resources.
 */
@Composable
fun rememberNoteLabeler(): NoteLabeler {
    val naming = LocalNoteNaming.current
    val solfeggioLabels = NoteName.entries.map { name -> stringResource(solfeggioResource(name)) }
    return remember(naming, solfeggioLabels) { NoteLabeler(naming, solfeggioLabels) }
}

/** String resource of the localized solfeggio syllable of a pitch class. */
private fun solfeggioResource(name: NoteName): StringResource = when (name) {
    NoteName.C -> Res.string.note_solfeggio_c
    NoteName.C_SHARP -> Res.string.note_solfeggio_c_sharp
    NoteName.D -> Res.string.note_solfeggio_d
    NoteName.D_SHARP -> Res.string.note_solfeggio_d_sharp
    NoteName.E -> Res.string.note_solfeggio_e
    NoteName.F -> Res.string.note_solfeggio_f
    NoteName.F_SHARP -> Res.string.note_solfeggio_f_sharp
    NoteName.G -> Res.string.note_solfeggio_g
    NoteName.G_SHARP -> Res.string.note_solfeggio_g_sharp
    NoteName.A -> Res.string.note_solfeggio_a
    NoteName.A_SHARP -> Res.string.note_solfeggio_a_sharp
    NoteName.B -> Res.string.note_solfeggio_b
}
