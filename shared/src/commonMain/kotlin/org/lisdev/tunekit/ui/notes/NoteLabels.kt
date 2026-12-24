package org.lisdev.tunekit.ui.notes

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.intl.Locale
import org.lisdev.tunekit.core.music.Note
import org.lisdev.tunekit.core.music.NoteName
import org.lisdev.tunekit.core.music.NoteNaming
import org.lisdev.tunekit.core.music.formatLabel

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
 * @property languageTag BCP 47 language tag of the interface.
 */
@Immutable
data class NoteLabeler(
    val naming: NoteNaming,
    val languageTag: String?,
) {

    /**
     * Formats a musical note in the configured convention.
     *
     * @param note Note to format.
     * @return Display label, e.g. `A4` or `Ля4`.
     */
    fun label(note: Note): String = note.formatLabel(naming, languageTag)

    /**
     * Formats a pitch class without an octave in the configured convention.
     *
     * @param name Pitch class to format.
     * @return Display label, e.g. `A` or `Ля`.
     */
    fun label(name: NoteName): String = name.formatLabel(naming, languageTag)
}

/**
 * Returns the note label formatter for the current composition, following
 * the application note convention and the currently applied interface
 * language (including the system locale).
 */
@Composable
fun rememberNoteLabeler(): NoteLabeler {
    val naming = LocalNoteNaming.current
    val languageTag = Locale.current.language
    return remember(naming, languageTag) { NoteLabeler(naming, languageTag) }
}
