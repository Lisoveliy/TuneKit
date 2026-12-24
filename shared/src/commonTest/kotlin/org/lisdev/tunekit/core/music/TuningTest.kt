package org.lisdev.tunekit.core.music

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Tests for the tuning presets and the tuning model.
 */
class TuningTest {

    @Test
    fun presetsHaveExpectedSizes() {
        assertEquals(6, TuningPreset.notesOf(TuningPreset.GUITAR_STANDARD).size)
        assertEquals(6, TuningPreset.notesOf(TuningPreset.C_SHARP_STANDARD).size)
        assertEquals(6, TuningPreset.notesOf(TuningPreset.DROP_D).size)
        assertEquals(6, TuningPreset.notesOf(TuningPreset.OPEN_G).size)
        assertEquals(6, TuningPreset.notesOf(TuningPreset.DROP_A).size)
        assertEquals(6, TuningPreset.notesOf(TuningPreset.DROP_B).size)
        assertEquals(7, TuningPreset.notesOf(TuningPreset.SEVEN_STRING_STANDARD).size)
        assertEquals(4, TuningPreset.notesOf(TuningPreset.BASS_STANDARD).size)
        assertEquals(4, TuningPreset.notesOf(TuningPreset.UKULELE).size)
    }

    @Test
    fun guitarStandardUsesExpectedStrings() {
        val notes = TuningPreset.notesOf(TuningPreset.GUITAR_STANDARD)
        val expected = listOf("E2", "A2", "D3", "G3", "B3", "E4")
        val actual = notes.map { (it as TuningNote.ByNote).note.label }
        assertEquals(expected, actual)
    }

    @Test
    fun cSharpStandardUsesExpectedStrings() {
        val notes = TuningPreset.notesOf(TuningPreset.C_SHARP_STANDARD)
        val expected = listOf("C#2", "F#2", "B2", "E3", "G#3", "C#4")
        val actual = notes.map { (it as TuningNote.ByNote).note.label }
        assertEquals(expected, actual)
    }

    @Test
    fun dropDLowersTheLowestString() {
        val notes = TuningPreset.notesOf(TuningPreset.DROP_D)
        val lowest = notes.first() as TuningNote.ByNote
        assertEquals(Note(NoteName.D, 2), lowest.note)
    }

    @Test
    fun dropAUsesExpectedStrings() {
        val notes = TuningPreset.notesOf(TuningPreset.DROP_A)
        val expected = listOf("A1", "E2", "A2", "D3", "F#3", "B3")
        assertEquals(expected, notes.map { (it as TuningNote.ByNote).note.label })
    }

    @Test
    fun dropBUsesExpectedStrings() {
        val notes = TuningPreset.notesOf(TuningPreset.DROP_B)
        val expected = listOf("B1", "F#2", "B2", "E3", "G#3", "C#4")
        assertEquals(expected, notes.map { (it as TuningNote.ByNote).note.label })
    }

    @Test
    fun sevenStringStandardAddsHighA() {
        val notes = TuningPreset.notesOf(TuningPreset.SEVEN_STRING_STANDARD)
        val expected = listOf("E2", "A2", "D3", "G3", "B3", "E4", "A4")
        assertEquals(expected, notes.map { (it as TuningNote.ByNote).note.label })
    }

    @Test
    fun bassStandardUsesExpectedStrings() {
        val notes = TuningPreset.notesOf(TuningPreset.BASS_STANDARD)
        val expected = listOf("E1", "A1", "D2", "G2")
        val actual = notes.map { (it as TuningNote.ByNote).note.label }
        assertEquals(expected, actual)
    }

    @Test
    fun presetIdRoundTrip() {
        assertEquals(TuningPreset.GUITAR_STANDARD, TuningPreset.fromId("guitar_standard"))
        assertEquals(TuningPreset.C_SHARP_STANDARD, TuningPreset.fromId("c_sharp_standard"))
        assertEquals(TuningPreset.DROP_A, TuningPreset.fromId("drop_a"))
        assertEquals(TuningPreset.DROP_B, TuningPreset.fromId("drop_b"))
        assertEquals(TuningPreset.SEVEN_STRING_STANDARD, TuningPreset.fromId("seven_string_standard"))
        assertEquals(TuningPreset.UKULELE, TuningPreset.fromId("ukulele"))
        assertNull(TuningPreset.fromId("unknown"))
    }

    @Test
    fun presetsExposeAllPresets() {
        assertEquals(TuningPreset.entries.size, Tuning.presets().size)
    }

    @Test
    fun presetTuningHasPresetMark() {
        val tuning = Tuning.ofPreset(TuningPreset.OPEN_G)
        assertEquals(TuningPreset.OPEN_G, tuning.preset)
        assertEquals(true, tuning.isPreset)
        assertEquals(6, tuning.notes.size)
    }

    @Test
    fun customTuningHasNoPresetMark() {
        val tuning = Tuning(id = "custom", customName = "My tuning", notes = emptyList())
        assertEquals(false, tuning.isPreset)
        assertEquals("My tuning", tuning.customName)
    }
}
