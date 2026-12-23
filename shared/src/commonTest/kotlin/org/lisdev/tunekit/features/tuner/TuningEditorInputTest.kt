package org.lisdev.tunekit.features.tuner

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Tests for the explicit frequency field of the tuning editor: locale
 * decimal separators, range validation and precision-preserving seeding.
 */
class TuningEditorInputTest {

    @Test
    fun commaIsNormalizedToDot() {
        val filtered = assertNotNull(filterFrequencyInput("44,5"))

        assertEquals("44.5", filtered)
        assertEquals(44.5f, parseFrequencyInput(filtered))
    }

    @Test
    fun moreThanOneDecimalSeparatorIsRejected() {
        assertNull(filterFrequencyInput("44.5.5"))
        assertNull(filterFrequencyInput("44,5,5"))
        assertNull(filterFrequencyInput("44,5.5"))
    }

    @Test
    fun filterDropsIrrelevantCharacters() {
        assertEquals("440.5", filterFrequencyInput(" 44a0,5 "))
    }

    @Test
    fun parseValidatesRangeAndFiniteness() {
        assertNull(parseFrequencyInput(""))
        assertNull(parseFrequencyInput("."))
        assertNull(parseFrequencyInput("20"))
        assertNull(parseFrequencyInput("4100.1"))
        assertNull(parseFrequencyInput("NaN"))
        assertEquals(21f, parseFrequencyInput("21"))
        assertEquals(4100f, parseFrequencyInput("4100"))
    }

    @Test
    fun seedKeepsExactPrecision() {
        assertEquals("329.63", frequencyInputText(329.63f))
        for (frequency in listOf(82.41f, 110f, 329.63f, 1234.567f)) {
            assertEquals(frequency, parseFrequencyInput(frequencyInputText(frequency)))
        }
    }
}
