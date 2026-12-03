package org.lisdev.tunekit.features.tuner

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Tests for the user-facing number formatting of the tuner.
 */
class TunerFormattingTest {

    @Test
    fun centsShowAnExplicitPlusOnlyForPositiveValues() {
        assertEquals("+7", formatCents(7.4f))
        assertEquals("+8", formatCents(7.6f))
        assertEquals("0", formatCents(0f))
        assertEquals("-12", formatCents(-12f))
    }

    @Test
    fun negativeCentsRoundAwayFromZero() {
        assertEquals("-1", formatCents(-0.6f))
        assertEquals("0", formatCents(-0.4f))
    }

    @Test
    fun hertzAlwaysKeepOneDecimal() {
        assertEquals("440.0", formatHertz(440f))
        assertEquals("441.2", formatHertz(441.17f))
        assertEquals("82.4", formatHertz(82.41f))
    }

    @Test
    fun hertzRoundToTheNearestTenth() {
        assertEquals("440.0", formatHertz(439.96f))
        assertEquals("1000.0", formatHertz(999.96f))
    }
}
