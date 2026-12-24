package org.lisdev.tunekit.core.settings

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
            floorDb = -65f,
            peakHold = SpectrumPeakHold.Infinite,
            mapHistory = SpectrumMapHistory.Seconds30,
            recordFormat = SpectrumRecordFormat.Png,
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
            """{"settings":{"viewMode":"Bogus","fftSize":"Fft1","overlap":"Half","averaging":"Fast","scale":"Bogus","peakHold":"Forever","mapHistory":"5","recordFormat":"Mp3"}}""",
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
