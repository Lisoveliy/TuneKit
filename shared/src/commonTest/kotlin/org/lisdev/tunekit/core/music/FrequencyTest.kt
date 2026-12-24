package org.lisdev.tunekit.core.music

import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Tests for the note and frequency math of the equal temperament.
 */
class FrequencyTest {

    @Test
    fun a4ProducesConcertPitch() {
        assertEquals(440f, noteFrequency(Note(NoteName.A, 4), 440f), 0.001f)
    }

    @Test
    fun octavesDouble() {
        assertEquals(880f, noteFrequency(Note(NoteName.A, 5), 440f), 0.001f)
        assertEquals(220f, noteFrequency(Note(NoteName.A, 3), 440f), 0.001f)
    }

    @Test
    fun lowNotesProduceExpectedFrequencies() {
        assertEquals(82.41f, noteFrequency(Note(NoteName.E, 2), 440f), 0.01f)
        assertEquals(110f, noteFrequency(Note(NoteName.A, 2), 440f), 0.001f)
        assertEquals(146.83f, noteFrequency(Note(NoteName.D, 3), 440f), 0.01f)
    }

    @Test
    fun referenceShiftPreservesIntervals() {
        val a4 = Note(NoteName.A, 4)
        val c5 = Note(NoteName.C, 5)
        assertEquals(300f, centsBetween(noteFrequency(c5, 440f), noteFrequency(a4, 440f)), 0.01f)
        assertEquals(300f, centsBetween(noteFrequency(c5, 442f), noteFrequency(a4, 442f)), 0.01f)
    }

    @Test
    fun centsConvert() {
        assertEquals(0f, centsBetween(440f, 440f), 0.001f)
        assertEquals(1200f, centsBetween(880f, 440f), 0.001f)
        val semitone = 440f * 2f.pow(1f / 12f)
        assertEquals(100f, centsBetween(semitone, 440f), 0.01f)
    }

    @Test
    fun nearestChromaticFindsA4() {
        val target = nearestChromatically(440f, 440f)
        assertEquals(Note(NoteName.A, 4), target.note)
        assertEquals(440f, target.frequency, 0.001f)
        assertEquals(0f, target.centsOffset, 0.001f)
    }

    @Test
    fun nearestChromaticMeasuresCents() {
        val target = nearestChromatically(441f, 440f)
        assertEquals(Note(NoteName.A, 4), target.note)
        assertEquals(440f, target.frequency, 0.001f)
        assertEquals(3.93f, target.centsOffset, 0.05f)
    }

    @Test
    fun nearestChromaticSnapsToClosestSemitone() {
        val low = nearestChromatically(440f * 2f.pow(30f / 1200f), 440f)
        assertEquals(Note(NoteName.A, 4), low.note)
        val high = nearestChromatically(440f * 2f.pow(60f / 1200f), 440f)
        assertEquals(Note(NoteName.A_SHARP, 4), high.note)
    }

    @Test
    fun noteFromSemitoneCoversOctaves() {
        assertEquals(Note(NoteName.C, 0), noteFromSemitone(0))
        assertEquals(Note(NoteName.A, 4), noteFromSemitone(57))
        assertEquals(Note(NoteName.A, 5), noteFromSemitone(69))
    }

    @Test
    fun nearestInTuningFindsClosestString() {
        val measured = 110f
        val tuning = Tuning.ofPreset(TuningPreset.GUITAR_STANDARD)
        val target = nearestInTuning(measured, 440f, tuning)
        assertNotNull(target)
        assertEquals(Note(NoteName.A, 2), target.note)
        assertEquals(110f, target.frequency, 0.001f)
        assertEquals(0f, target.centsOffset, 0.001f)
    }

    @Test
    fun nearestInTuningPrefersExplicitFrequency() {
        val tuning = Tuning(
            id = "custom",
            notes = listOf(
                TuningNote.ByFrequency(250f),
                TuningNote.ByNote(Note(NoteName.E, 2)),
            ),
        )
        val target = nearestInTuning(252f, 440f, tuning)
        assertNotNull(target)
        assertNull(target.note)
        assertEquals(250f, target.frequency, 0.001f)
    }

    @Test
    fun explicitFrequencyIgnoresA4Reference() {
        val tuning = Tuning(
            id = "custom",
            notes = listOf(TuningNote.ByFrequency(250f)),
        )
        val target = nearestInTuning(250f, 466f, tuning)
        assertNotNull(target)
        assertNull(target.note)
        assertEquals(250f, target.frequency, 0.001f)
        assertEquals(0f, target.centsOffset, 0.001f)
    }

    @Test
    fun nearestInTuningReturnsNullForEmptyTuning() {
        val empty = Tuning(id = "empty", notes = emptyList())
        assertNull(nearestInTuning(440f, 440f, empty))
    }

    @Test
    fun nearestChromaticRejectsNonFiniteOrNonPositiveInput() {
        assertFailsWith<IllegalArgumentException> { nearestChromatically(0f, 440f) }
        assertFailsWith<IllegalArgumentException> { nearestChromatically(-440f, 440f) }
        assertFailsWith<IllegalArgumentException> { nearestChromatically(Float.NaN, 440f) }
        assertFailsWith<IllegalArgumentException> { nearestChromatically(Float.POSITIVE_INFINITY, 440f) }
        assertFailsWith<IllegalArgumentException> { nearestChromatically(440f, 0f) }
        assertFailsWith<IllegalArgumentException> { nearestChromatically(440f, Float.NaN) }
    }

    @Test
    fun nearestInTuningSkipsNonFiniteCents() {
        val tuning = Tuning(
            id = "mixed",
            notes = listOf(
                TuningNote.ByFrequency(Float.NaN),
                TuningNote.ByFrequency(110f),
                TuningNote.ByFrequency(Float.POSITIVE_INFINITY),
            ),
        )

        val target = assertNotNull(nearestInTuning(110f, 440f, tuning))
        assertEquals(110f, target.frequency, 0.001f)
        assertEquals(1, nearestIndexInTuning(110f, 440f, tuning))
        assertNull(nearestInTuning(Float.NaN, 440f, tuning))
        assertNull(nearestIndexInTuning(Float.NaN, 440f, tuning))
    }

    @Test
    fun nearestInTuningAndIndexAgreeOnTiesAndPresets() {
        val tie = Tuning(
            id = "tie",
            notes = listOf(
                TuningNote.ByFrequency(100f),
                TuningNote.ByFrequency(200f),
            ),
        )
        val tieFrequency = 141.421f
        assertEquals(0, nearestIndexInTuning(tieFrequency, 440f, tie))
        val tieTarget = assertNotNull(nearestInTuning(tieFrequency, 440f, tie))
        assertEquals(100f, tieTarget.frequency, 0.001f)

        val frequencies = listOf(61.74f, 82.41f, 110f, 146.83f, 196f, 246.94f, 329.63f, 440f, 1000f)
        for (tuning in Tuning.presets()) {
            for (frequency in frequencies) {
                val index = assertNotNull(nearestIndexInTuning(frequency, 440f, tuning))
                val target = assertNotNull(nearestInTuning(frequency, 440f, tuning))
                val entry = tuning.notes[index]
                val targetHz = when (entry) {
                    is TuningNote.ByNote -> noteFrequency(entry.note, 440f)
                    is TuningNote.ByFrequency -> entry.frequency
                }

                assertEquals(targetHz, target.frequency, 0.001f)
                assertEquals(centsBetween(frequency, targetHz), target.centsOffset, 0.001f)
            }
        }
    }

    @Test
    fun noteLabelFormatting() {
        assertEquals("A4", Note(NoteName.A, 4).label)
        assertEquals("C#3", Note(NoteName.C_SHARP, 3).label)
    }

    @Test
    fun noteNamingConventionFormatsLetterAndSolfeggioLabels() {
        val a4 = Note(NoteName.A, 4)
        val cSharp3 = Note(NoteName.C_SHARP, 3)
        val g4 = Note(NoteName.G, 4)

        assertEquals("A4", a4.formatLabel(NoteNaming.Letter))
        assertEquals("C#3", cSharp3.formatLabel(NoteNaming.Letter))

        assertEquals("ля4", a4.formatLabel(NoteNaming.Solfeggio, "ru"))
        assertEquals("до#3", cSharp3.formatLabel(NoteNaming.Solfeggio, "ru-RU"))
        assertEquals("соль4", g4.formatLabel(NoteNaming.Solfeggio, "ru"))
        assertEquals("la4", a4.formatLabel(NoteNaming.Solfeggio, "en"))
        assertEquals("do#3", cSharp3.formatLabel(NoteNaming.Solfeggio, "en-US"))
        assertEquals("sol4", g4.formatLabel(NoteNaming.Solfeggio, null))

        assertEquals("до", NoteName.C.formatLabel(NoteNaming.Solfeggio, "ru"))
        assertEquals("си", NoteName.B.formatLabel(NoteNaming.Solfeggio, "ru"))
        assertEquals("si", NoteName.B.formatLabel(NoteNaming.Solfeggio, "en"))
    }

    @Test
    fun noteNamingIdRoundTripsAndFallsBackToLetters() {
        NoteNaming.entries.forEach { naming ->
            assertEquals(naming, NoteNaming.fromId(naming.id))
        }
        assertEquals(NoteNaming.Letter, NoteNaming.fromId(null))
        assertEquals(NoteNaming.Letter, NoteNaming.fromId("unknown"))
    }
}
