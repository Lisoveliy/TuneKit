package org.lisdev.tunekit.core.settings

import org.lisdev.tunekit.core.audio.AudioSourcePreference
import org.lisdev.tunekit.core.dsp.FrequencyWeighting
import org.lisdev.tunekit.core.dsp.TimeWeighting
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests of the persisted noise meter settings codec: round trip, defaults
 * for broken content, unknown enum fallbacks and field sanitizing.
 */
class NoiseMeterPersistedCodecTest {

    @Test
    fun settingsSurviveRoundTrip() {
        val settings = NoiseMeterSettings(
            weighting = FrequencyWeighting.C,
            timeWeighting = TimeWeighting.Impulse,
            audioSource = AudioSourcePreference.VoiceRecognition,
            graphWindowSeconds = 120,
            graphFloorDb = 60f,
            calibrationOffsetDb = 124.5f,
            calibrated = true,
            lastCalibrationReferenceDb = 114f,
        )

        val decoded = NoiseMeterPersistedCodec.decode(NoiseMeterPersistedCodec.encode(settings))

        assertEquals(settings, decoded)
    }

    @Test
    fun corruptedDocumentDecodesToNull() {
        assertNull(NoiseMeterPersistedCodec.decode("{not a json"))
        assertNull(NoiseMeterPersistedCodec.decode("[]"))
        assertNull(NoiseMeterPersistedCodec.decode("""{"settings": 42}"""))
    }

    @Test
    fun emptyDocumentUsesDefaults() {
        assertEquals(NoiseMeterSettings(), NoiseMeterPersistedCodec.decode("{}"))
        assertEquals(NoiseMeterSettings(), NoiseMeterPersistedCodec.decode("""{"settings":null}"""))
    }

    @Test
    fun unknownEnumNamesFallBackToDefaults() {
        val decoded = NoiseMeterPersistedCodec.decode(
            """{"settings":{"weighting":"Bogus","timeWeighting":"Medium","audioSource":"Bogus"}}""",
        )

        assertEquals(FrequencyWeighting.A, decoded?.weighting)
        assertEquals(TimeWeighting.Fast, decoded?.timeWeighting)
        assertEquals(AudioSourcePreference.Auto, decoded?.audioSource)
    }

    @Test
    fun fieldsAreSanitizedOnDecode() {
        val decoded = NoiseMeterPersistedCodec.decode(
            """{"settings":{"graphWindowSeconds":500,"graphFloorDb":37.3,"calibrationOffsetDb":999.0,"calibrated":"yes","lastCalibrationReferenceDb":-5.0}}""",
        )

        assertEquals(120, decoded?.graphWindowSeconds)
        assertEquals(35f, decoded?.graphFloorDb)
        assertEquals(160f, decoded?.calibrationOffsetDb)
        assertFalse(decoded?.calibrated ?: true)
        assertEquals(40f, decoded?.lastCalibrationReferenceDb)
    }

    @Test
    fun nonFiniteCalibrationFallsBackToDefaults() {
        val decoded = NoiseMeterPersistedCodec.decode(
            """{"settings":{"graphFloorDb":"NaN","calibrationOffsetDb":"NaN","lastCalibrationReferenceDb":"Infinity","calibrated":true}}""",
        )

        assertEquals(20f, decoded?.graphFloorDb)
        assertEquals(120f, decoded?.calibrationOffsetDb)
        assertEquals(94f, decoded?.lastCalibrationReferenceDb)
        assertTrue(decoded?.calibrated == true)
    }
}
