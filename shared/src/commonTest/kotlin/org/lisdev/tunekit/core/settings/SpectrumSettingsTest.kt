package org.lisdev.tunekit.core.settings

import org.lisdev.tunekit.core.audio.AudioChannelPreference
import org.lisdev.tunekit.core.audio.AudioSourcePreference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Tests for the spectrum settings domain model: defaults, floor clamping
 * and snapping, overlap hop calculation and range validation.
 */
class SpectrumSettingsTest {

    @Test
    fun defaultsMatchTheSpecification() {
        val settings = SpectrumSettings()

        assertEquals(SpectrumViewMode.Spectrum, settings.viewMode)
        assertEquals(SpectrumFftSize.Fft4096, settings.fftSize)
        assertEquals(SpectrumOverlap.Percent50, settings.overlap)
        assertEquals(SpectrumAveraging.Ms100, settings.averaging)
        assertEquals(SpectrumScale.Log, settings.scale)
        assertEquals(SpectrumDbfsScale.Linear, settings.dbfsScale)
        assertEquals(-100f, settings.floorDb)
        assertEquals(SpectrumPeakHold.Seconds1, settings.peakHold)
        assertEquals(10, settings.mapHistorySeconds)
        assertEquals(SpectrumRecordFormat.WavAndPng, settings.recordFormat)
        assertEquals(AudioSourcePreference.Auto, settings.audioSource)
        assertEquals(AudioChannelPreference.Sum, settings.audioChannel)
    }

    @Test
    fun withMapHistorySecondsClampsToSliderRange() {
        assertEquals(2, SpectrumSettings().withMapHistorySeconds(-5).mapHistorySeconds)
        assertEquals(60, SpectrumSettings().withMapHistorySeconds(999).mapHistorySeconds)
        assertEquals(37, SpectrumSettings().withMapHistorySeconds(37).mapHistorySeconds)
    }

    @Test
    fun mapHistoryOutsideSupportedRangeIsRejectedAtConstruction() {
        assertFailsWith<IllegalArgumentException> { SpectrumSettings(mapHistorySeconds = 1) }
        assertFailsWith<IllegalArgumentException> { SpectrumSettings(mapHistorySeconds = 61) }
    }

    @Test
    fun withFloorDbClampsAndSnapsToStep() {
        assertEquals(-120f, SpectrumSettings().withFloorDb(-130f).floorDb)
        assertEquals(-40f, SpectrumSettings().withFloorDb(-41f).floorDb)
        assertEquals(-100f, SpectrumSettings().withFloorDb(-99f).floorDb)
        assertEquals(-95f, SpectrumSettings().withFloorDb(-97f).floorDb)
        assertEquals(-105f, SpectrumSettings().withFloorDb(-103f).floorDb)
    }

    @Test
    fun floorOutsideSupportedRangeIsRejectedAtConstruction() {
        assertFailsWith<IllegalArgumentException> { SpectrumSettings(floorDb = -30f) }
        assertFailsWith<IllegalArgumentException> { SpectrumSettings(floorDb = -130f) }
        assertFailsWith<IllegalArgumentException> { SpectrumSettings(floorDb = Float.NaN) }
    }

    @Test
    fun overlapHopMatchesTheWindowFraction() {
        assertEquals(2048, SpectrumOverlap.Percent50.hopSamples(SpectrumFftSize.Fft4096))
        assertEquals(1024, SpectrumOverlap.Percent75.hopSamples(SpectrumFftSize.Fft4096))
        assertEquals(512, SpectrumOverlap.Percent50.hopSamples(SpectrumFftSize.Fft1024))
        assertEquals(4096, SpectrumOverlap.Percent50.hopSamples(SpectrumFftSize.Fft8192))
    }
}
