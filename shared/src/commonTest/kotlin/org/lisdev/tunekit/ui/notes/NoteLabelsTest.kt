package org.lisdev.tunekit.ui.notes

import org.lisdev.tunekit.core.music.Note
import org.lisdev.tunekit.core.music.NoteName
import org.lisdev.tunekit.core.music.NoteNaming
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Tests of the UI note label formatter for letter and solfeggio conventions.
 */
class NoteLabelsTest {

    private val russianSyllables = listOf(
        "До", "До#", "Ре", "Ре#", "Ми", "Фа",
        "Фа#", "Соль", "Соль#", "Ля", "Ля#", "Си",
    )

    private val englishSyllables = listOf(
        "Do", "Do#", "Re", "Re#", "Mi", "Fa",
        "Fa#", "Sol", "Sol#", "La", "La#", "Si",
    )

    @Test
    fun letterConventionUsesCanonicalSymbols() {
        val labeler = NoteLabeler(NoteNaming.Letter, emptyList())

        assertEquals("A4", labeler.label(Note(NoteName.A, 4)))
        assertEquals("C#3", labeler.label(Note(NoteName.C_SHARP, 3)))
        assertEquals("A", labeler.label(NoteName.A))
        assertEquals("C#", labeler.label(NoteName.C_SHARP))
    }

    @Test
    fun solfeggioConventionUsesLocalizedSyllables() {
        val russian = NoteLabeler(NoteNaming.Solfeggio, russianSyllables)
        val english = NoteLabeler(NoteNaming.Solfeggio, englishSyllables)

        assertEquals("Ля4", russian.label(Note(NoteName.A, 4)))
        assertEquals("До#3", russian.label(Note(NoteName.C_SHARP, 3)))
        assertEquals("Соль4", russian.label(Note(NoteName.G, 4)))
        assertEquals("До", russian.label(NoteName.C))
        assertEquals("Си", russian.label(NoteName.B))

        assertEquals("La4", english.label(Note(NoteName.A, 4)))
        assertEquals("Do#3", english.label(Note(NoteName.C_SHARP, 3)))
        assertEquals("Sol4", english.label(Note(NoteName.G, 4)))
        assertEquals("Si", english.label(NoteName.B))
    }
}
