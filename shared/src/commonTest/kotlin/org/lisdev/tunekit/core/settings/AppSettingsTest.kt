package org.lisdev.tunekit.core.settings

import org.lisdev.tunekit.core.music.NoteNaming
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Tests for the application settings model and the A4 reference rules.
 */
class AppSettingsTest {

    @Test
    fun defaults() {
        val settings = AppSettings()
        assertEquals(AppLanguage.System, settings.language)
        assertEquals(NoteNaming.Letter, settings.noteNaming)
        assertEquals(440f, settings.a4Reference)
    }

    @Test
    fun a4StepperIsClamped() {
        var settings = AppSettings(a4Reference = 440f)
        repeat(30) { settings = settings.increaseA4() }
        assertEquals(A4Reference.MAX_HZ, settings.a4Reference)
        repeat(100) { settings = settings.decreaseA4() }
        assertEquals(A4Reference.MIN_HZ, settings.a4Reference)
    }

    @Test
    fun a4SanitizeKeepsValidValuesAndClampsOrFallsBack() {
        assertEquals(432f, A4Reference.sanitize(432f))
        assertEquals(A4Reference.MAX_HZ, A4Reference.sanitize(777f))
        assertEquals(A4Reference.MIN_HZ, A4Reference.sanitize(100f))
        assertEquals(A4Reference.DEFAULT_HZ, A4Reference.sanitize(Float.NaN))
        assertEquals(A4Reference.DEFAULT_HZ, A4Reference.sanitize(Float.POSITIVE_INFINITY))
    }

    @Test
    fun a4SteppedMovesBySupportedStep() {
        assertEquals(441f, A4Reference.stepped(440f, 1))
        assertEquals(439f, A4Reference.stepped(440f, -1))
        assertEquals(A4Reference.MAX_HZ, A4Reference.stepped(A4Reference.MAX_HZ, 5))
        assertEquals(A4Reference.MIN_HZ, A4Reference.stepped(A4Reference.MIN_HZ, -5))
    }
}
