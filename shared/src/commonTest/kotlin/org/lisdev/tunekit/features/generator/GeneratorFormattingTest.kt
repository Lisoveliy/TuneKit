package org.lisdev.tunekit.features.generator

import org.lisdev.tunekit.core.music.Note
import org.lisdev.tunekit.core.music.NoteName
import org.lisdev.tunekit.core.music.NoteNaming
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests for the generator formatting, frequency input, logarithmic scale
 * mapping and synthesizer keyboard geometry helpers.
 */
class GeneratorFormattingTest {

    @Test
    fun formatsFrequencyWithOneDecimal() {
        assertEquals("440.0", formatGeneratorFrequency(440f))
        assertEquals("20.0", formatGeneratorFrequency(20f))
        assertEquals("20000.0", formatGeneratorFrequency(20_000f))
        assertEquals("261.6", formatGeneratorFrequency(261.6256f))
        assertEquals("0.0", formatGeneratorFrequency(Float.NaN))
    }

    @Test
    fun formatsStepCompactly() {
        assertEquals("0.1", formatGeneratorStep(0.1f))
        assertEquals("1", formatGeneratorStep(1f))
        assertEquals("10", formatGeneratorStep(10f))
        assertEquals("100", formatGeneratorStep(100f))
        assertEquals("1000", formatGeneratorStep(1_000f))
        assertEquals("0", formatGeneratorStep(Float.NaN))
    }

    @Test
    fun normalizesFrequencyToRangeAndTenth() {
        assertEquals(20f, normalizeGeneratorFrequency(5f))
        assertEquals(20_000f, normalizeGeneratorFrequency(50_000f))
        assertEquals(440.1f, normalizeGeneratorFrequency(440.06f))
        assertEquals(440f, normalizeGeneratorFrequency(440.04f))
        assertEquals(261.6256f, normalizeGeneratorFrequency(261.6256f, roundToTenth = false))
        assertEquals(440f, normalizeGeneratorFrequency(Float.NaN))
    }

    @Test
    fun logarithmicScaleMapsEdgesAndDecades() {
        assertEquals(20f, frequencyFromScaleFraction(0f))
        assertEquals(20_000f, frequencyFromScaleFraction(1f))
        assertEquals(200f, frequencyFromScaleFraction(1f / 3f), 0.2f)
        assertEquals(2000f, frequencyFromScaleFraction(2f / 3f), 1f)
        assertEquals(0f, scaleFractionForFrequency(20f), 1e-6f)
        assertEquals(1f, scaleFractionForFrequency(20_000f), 1e-6f)
        assertEquals(1f / 3f, scaleFractionForFrequency(200f), 1e-4f)
        assertEquals(2f / 3f, scaleFractionForFrequency(2000f), 1e-4f)
        // A scale drag round trip is stable within the 0.1 Hz rounding step.
        for (frequency in listOf(20f, 55.5f, 440f, 1234.5f, 12_345f, 20_000f)) {
            val roundTrip = frequencyFromScaleFraction(scaleFractionForFrequency(frequency))
            assertTrue(abs(roundTrip - frequency) <= 0.11f, "Round trip of $frequency was $roundTrip")
        }
        assertEquals(20f, frequencyFromScaleFraction(-1f))
        assertEquals(20_000f, frequencyFromScaleFraction(2f))
    }

    @Test
    fun scaleTicksCoverTheWholeRange() {
        val ticks = GENERATOR_SCALE_TICKS
        val majors = ticks.filter { it.major }
        assertEquals(listOf("100", "1k", "10k"), majors.map { it.label })
        assertEquals(listOf(100f, 1_000f, 10_000f), majors.map { it.frequencyHz })
        assertTrue(ticks.any { it.frequencyHz == 20f && !it.major })
        assertTrue(ticks.any { it.frequencyHz == 20_000f && !it.major })
        assertTrue(ticks.any { it.frequencyHz == 50f && !it.major })
        // The partial top decade is filled with 1 kHz minor ticks so the
        // scale does not stop at the 10 kHz major tick.
        for (khz in 11..19) {
            assertTrue(
                ticks.any { it.frequencyHz == khz * 1_000f && !it.major },
                "Missing minor tick at ${khz} kHz",
            )
        }
        assertEquals(11, ticks.count { it.frequencyHz in 10_000f..20_000f })
        assertTrue(ticks.all { it.frequencyHz in 20f..20_000f })
        assertTrue(ticks.zipWithNext().all { (a, b) -> a.fraction <= b.fraction })
        for (tick in ticks) {
            assertEquals(scaleFractionForFrequency(tick.frequencyHz), tick.fraction, 1e-6f)
        }
    }

    @Test
    fun inputFilterKeepsDigitsAndSingleDecimalSeparator() {
        assertEquals("440.5", filterGeneratorFrequencyInput("44a0,5"))
        assertEquals("12345.6", filterGeneratorFrequencyInput("12345.6"))
        assertNull(filterGeneratorFrequencyInput("1.2.3"))
        assertNull(filterGeneratorFrequencyInput("1,2,3"))
        assertEquals("123456789012", filterGeneratorFrequencyInput("123456789012345"))
    }

    @Test
    fun inputParserValidatesRangeAndAcceptsComma() {
        assertEquals(440f, parseGeneratorFrequencyInput("440"))
        assertEquals(440.5f, parseGeneratorFrequencyInput("440,5"))
        assertEquals(20f, parseGeneratorFrequencyInput("20.0"))
        assertEquals(20_000f, parseGeneratorFrequencyInput("20000.0"))
        assertEquals(440.1f, parseGeneratorFrequencyInput("440.06"))
        assertNull(parseGeneratorFrequencyInput("19.9"))
        assertNull(parseGeneratorFrequencyInput("20000.1"))
        assertNull(parseGeneratorFrequencyInput(""))
        assertNull(parseGeneratorFrequencyInput("abc"))
        assertNull(parseGeneratorFrequencyInput("."))
    }

    @Test
    fun noteLabelUsesA4Reference() {
        assertEquals("A4", generatorNoteLabel(440f, 440f))
        assertEquals("A3", generatorNoteLabel(220f, 440f))
        assertEquals("A4", generatorNoteLabel(442f, 442f))
        assertEquals("C4", generatorNoteLabel(261.6f, 440f))
        assertNull(generatorNoteLabel(0f, 440f))
        assertNull(generatorNoteLabel(Float.NaN, 440f))
    }

    @Test
    fun noteLabelFollowsNamingConventionAndLanguage() {
        assertEquals("Ля4", generatorNoteLabel(440f, 440f, NoteNaming.Solfeggio, "ru"))
        assertEquals("До4", generatorNoteLabel(261.6f, 440f, NoteNaming.Solfeggio, "ru"))
        assertEquals("La4", generatorNoteLabel(440f, 440f, NoteNaming.Solfeggio, "en"))
        assertEquals("A4", generatorNoteLabel(440f, 440f, NoteNaming.Letter, "ru"))
    }

    @Test
    fun keyboardOctaveLimitsAllowNineInOneOctaveMode() {
        assertEquals(9, MAX_KEYBOARD_OCTAVE)
        assertEquals(8, MAX_KEYBOARD_OCTAVE_TWO_OCTAVES)
    }

    @Test
    fun keyboardHitTestingResolvesWhiteAndBlackKeys() {
        // One octave: 7 white keys, 100 px each; black keys cover the top 62%.
        val width = 700f
        val height = 200f
        assertEquals(Note(NoteName.C, 4), keyboardNoteAt(50f, 190f, width, height, 4, 1))
        assertEquals(Note(NoteName.C_SHARP, 4), keyboardNoteAt(100f, 50f, width, height, 4, 1))
        assertEquals(Note(NoteName.D, 4), keyboardNoteAt(100f, 190f, width, height, 4, 1))
        assertEquals(Note(NoteName.D_SHARP, 4), keyboardNoteAt(200f, 50f, width, height, 4, 1))
        assertEquals(Note(NoteName.E, 4), keyboardNoteAt(250f, 190f, width, height, 4, 1))
        assertEquals(Note(NoteName.F, 4), keyboardNoteAt(350f, 190f, width, height, 4, 1))
        assertEquals(Note(NoteName.F_SHARP, 4), keyboardNoteAt(400f, 50f, width, height, 4, 1))
        assertEquals(Note(NoteName.G, 4), keyboardNoteAt(450f, 190f, width, height, 4, 1))
        assertEquals(Note(NoteName.G_SHARP, 4), keyboardNoteAt(500f, 50f, width, height, 4, 1))
        assertEquals(Note(NoteName.A, 4), keyboardNoteAt(550f, 190f, width, height, 4, 1))
        assertEquals(Note(NoteName.A_SHARP, 4), keyboardNoteAt(600f, 50f, width, height, 4, 1))
        assertEquals(Note(NoteName.B, 4), keyboardNoteAt(650f, 190f, width, height, 4, 1))
    }

    @Test
    fun keyboardTouchTrackerUsesLastNotePriority() {
        val tracker = KeyboardTouchTracker()
        val c4 = Note(NoteName.C, 4)
        val e4 = Note(NoteName.E, 4)
        val g4 = Note(NoteName.G, 4)
        val a4 = Note(NoteName.A, 4)

        tracker.press(1L, c4)
        assertEquals(c4, tracker.currentNote)
        // A new finger pressed without releasing the old one takes over.
        tracker.press(2L, e4)
        assertEquals(e4, tracker.currentNote)
        // Releasing the newest finger falls back to the still-held note.
        tracker.release(2L)
        assertEquals(c4, tracker.currentNote)
        tracker.release(1L)
        assertNull(tracker.currentNote)

        // Releasing an older finger keeps the newest one sounding.
        tracker.press(1L, c4)
        tracker.press(2L, g4)
        tracker.release(1L)
        assertEquals(g4, tracker.currentNote)
        // Sliding the active finger glides to the new key; leaving the
        // keyboard stops the note.
        tracker.move(2L, a4)
        assertEquals(a4, tracker.currentNote)
        tracker.move(2L, null)
        assertNull(tracker.currentNote)

        // A finger that lands outside and slides into a key becomes active.
        tracker.press(3L, null)
        assertNull(tracker.currentNote)
        tracker.move(3L, c4)
        assertEquals(c4, tracker.currentNote)
        tracker.release(3L)
        assertNull(tracker.currentNote)
    }

    @Test
    fun keyboardHitTestingCoversTwoOctavesAndOutsidePoints() {
        // Two octaves: 14 white keys of 50 px each.
        val width = 700f
        val height = 200f
        assertEquals(Note(NoteName.C, 5), keyboardNoteAt(375f, 190f, width, height, 4, 2))
        assertEquals(Note(NoteName.C_SHARP, 5), keyboardNoteAt(400f, 50f, width, height, 4, 2))
        assertEquals(Note(NoteName.B, 5), keyboardNoteAt(690f, 190f, width, height, 4, 2))
        assertNull(keyboardNoteAt(-1f, 50f, width, height, 4, 1))
        assertNull(keyboardNoteAt(701f, 50f, width, height, 4, 1))
        assertNull(keyboardNoteAt(50f, -1f, width, height, 4, 1))
        assertNull(keyboardNoteAt(50f, 201f, width, height, 4, 1))
        assertNull(keyboardNoteAt(50f, 50f, 0f, height, 4, 1))
    }
}
