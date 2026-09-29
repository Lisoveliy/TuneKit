package org.lisdev.tunekit.features.tuner

import org.lisdev.tunekit.core.music.Tuning
import org.lisdev.tunekit.core.music.TuningNote
import org.lisdev.tunekit.core.music.TuningPreset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Tests for the index of the current target among the tuning notes.
 */
class TuningTargetsTest {

    private val guitar = Tuning.ofPreset(TuningPreset.GUITAR_STANDARD)

    @Test
    fun guitarStandardFindsStringIndexes() {
        assertEquals(0, tuningNoteIndexOf(82.41f, 440f, guitar))
        assertEquals(1, tuningNoteIndexOf(110.0f, 440f, guitar))
        assertEquals(5, tuningNoteIndexOf(500f, 440f, guitar))
    }

    @Test
    fun slightDeviationKeepsTheSameString() {
        assertEquals(1, tuningNoteIndexOf(110.0f, 440f, guitar))
        assertEquals(1, tuningNoteIndexOf(111.5f, 440f, guitar))
    }

    @Test
    fun midwayFrequencyFallsToTheCloserString() {
        // The geometric middle of A2 (110 Hz) and D3 (146.83 Hz) is
        // ~127.09 Hz; 128.4 Hz is 232 cents below D3, so D3 (index 2) wins.
        assertEquals(2, tuningNoteIndexOf(128.4f, 440f, guitar))
    }

    @Test
    fun explicitFrequencyTuningFindsIndexes() {
        val tuning = Tuning(
            id = "frequencies",
            notes = listOf(
                TuningNote.ByFrequency(100f),
                TuningNote.ByFrequency(200f),
            ),
        )
        assertEquals(0, tuningNoteIndexOf(120f, 440f, tuning))
        assertEquals(1, tuningNoteIndexOf(250f, 440f, tuning))
    }

    @Test
    fun emptyTuningReturnsNull() {
        val empty = Tuning(id = "empty", notes = emptyList())
        assertNull(tuningNoteIndexOf(440f, 440f, empty))
    }

    @Test
    fun exactTieKeepsTheFirstMinimum() {
        val tuning = Tuning(
            id = "tie",
            notes = listOf(
                TuningNote.ByFrequency(100f),
                TuningNote.ByFrequency(200f),
            ),
        )
        // 141.42 Hz is exactly 600 cents away from both entries; the
        // strict comparison keeps the first one on an exact tie.
        assertEquals(0, tuningNoteIndexOf(141.421f, 440f, tuning))
    }
}
