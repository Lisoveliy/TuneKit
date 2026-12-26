package org.lisdev.tunekit.core.settings

import org.lisdev.tunekit.core.audio.AudioChannelPreference
import org.lisdev.tunekit.core.audio.AudioSourcePreference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Tests of the persisted spectrum settings codec: round trip, defaults for
 * missing/broken content, unknown enum fallbacks and floor sanitizing.
 */
class SpectrumPersistedCodecTest {

    @Test
    fun settingsSurviveRoundTrip() {
        val settings = SpectrumSettings(
            viewMode = SpectrumViewMode.Both,
            fftSize = SpectrumFftSize.Fft8192,
            overlap = SpectrumOverlap.Percent75,
            averaging = SpectrumAveraging.Ms1000,
            scale = SpectrumScale.Linear,
            dbfsScale = SpectrumDbfsScale.Logarithmic,
            floorDb = -65f,
            peakHold = SpectrumPeakHold.Infinite,
            mapHistorySeconds = 47,
            recordFormat = SpectrumRecordFormat.Png,
            audioSource = AudioSourcePreference.Mic,
            audioChannel = AudioChannelPreference.Right,
        )

        val decoded = SpectrumPersistedCodec.decode(SpectrumPersistedCodec.encode(settings))

        assertEquals(settings, decoded)
    }

    @Test
    fun fiftyMillisecondAveragingSurvivesRoundTrip() {
        val settings = SpectrumSettings(averaging = SpectrumAveraging.Ms50)
        val decoded = SpectrumPersistedCodec.decode(SpectrumPersistedCodec.encode(settings))
        assertEquals(SpectrumAveraging.Ms50, decoded?.averaging)
        assertEquals(50, SpectrumAveraging.Ms50.tauMs)
    }

    @Test
    fun corruptedDocumentDecodesToNull() {
        assertNull(SpectrumPersistedCodec.decode("{not a json"))
        assertNull(SpectrumPersistedCodec.decode("[]"))
        assertNull(SpectrumPersistedCodec.decode("""{"settings": 42}"""))
    }

    @Test
    fun emptyDocumentUsesDefaults() {
        assertEquals(SpectrumSettings(), SpectrumPersistedCodec.decode("{}"))
        assertEquals(SpectrumSettings(), SpectrumPersistedCodec.decode("""{"settings":null}"""))
    }

    @Test
    fun unknownEnumNamesFallBackToDefaults() {
        val decoded = SpectrumPersistedCodec.decode(
            """{"settings":{"viewMode":"Bogus","fftSize":"Fft1","overlap":"Half","averaging":"Fast","scale":"Bogus","peakHold":"Forever","mapHistory":"5","recordFormat":"Mp3","audioSource":"Bogus","audioChannel":"Bogus"}}""",
        )

        assertEquals(SpectrumSettings(), decoded)
    }

    @Test
    fun floorIsClampedAndSnappedOnDecode() {
        assertEquals(-120f, SpectrumPersistedCodec.decode("""{"settings":{"floorDb":-999.0}}""")?.floorDb)
        assertEquals(-40f, SpectrumPersistedCodec.decode("""{"settings":{"floorDb":0.0}}""")?.floorDb)
        assertEquals(-95f, SpectrumPersistedCodec.decode("""{"settings":{"floorDb":-96.0}}""")?.floorDb)
    }

    @Test
    fun mapHistorySecondsIsClampedOnDecode() {
        assertEquals(2, SpectrumPersistedCodec.decode("""{"settings":{"mapHistorySeconds":-5}}""")?.mapHistorySeconds)
        assertEquals(60, SpectrumPersistedCodec.decode("""{"settings":{"mapHistorySeconds":999}}""")?.mapHistorySeconds)
        assertEquals(30, SpectrumPersistedCodec.decode("""{"settings":{"mapHistorySeconds":30}}""")?.mapHistorySeconds)
    }

    @Test
    fun legacyMapHistoryEnumIsMigratedToSeconds() {
        assertEquals(
            5,
            SpectrumPersistedCodec.decode("""{"settings":{"mapHistory":"Seconds5"}}""")?.mapHistorySeconds,
        )
        assertEquals(
            10,
            SpectrumPersistedCodec.decode("""{"settings":{"mapHistory":"Seconds10"}}""")?.mapHistorySeconds,
        )
        assertEquals(
            30,
            SpectrumPersistedCodec.decode("""{"settings":{"mapHistory":"Seconds30"}}""")?.mapHistorySeconds,
        )
        assertEquals(
            17,
            SpectrumPersistedCodec.decode(
                """{"settings":{"mapHistory":"Seconds30","mapHistorySeconds":17}}""",
            )?.mapHistorySeconds,
        )
    }

    @Test
    fun malformedDbfsScaleFallsBackToLinear() {
        val decoded = SpectrumPersistedCodec.decode(
            """{"settings":{"dbfsScale":"Bogus"}}""",
        )
        assertEquals(SpectrumDbfsScale.Linear, decoded?.dbfsScale)
        assertEquals(
            SpectrumDbfsScale.Logarithmic,
            SpectrumPersistedCodec.decode("""{"settings":{"dbfsScale":"Logarithmic"}}""")?.dbfsScale,
        )
    }

    @Test
    fun malformedFieldFallsBackWithoutInvalidatingNeighbours() {
        val decoded = SpectrumPersistedCodec.decode(
            """{"settings":{"fftSize":"Fft1024","averaging":"Fast","floorDb":"oops","scale":"Linear"}}""",
        )

        assertEquals(SpectrumFftSize.Fft1024, decoded?.fftSize)
        assertEquals(SpectrumAveraging.Ms100, decoded?.averaging)
        assertEquals(-100f, decoded?.floorDb)
        assertEquals(SpectrumScale.Linear, decoded?.scale)
    }
}
