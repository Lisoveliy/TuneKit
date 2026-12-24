package org.lisdev.tunekit.core.settings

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
        assertEquals(-100f, settings.floorDb)
        assertEquals(SpectrumPeakHold.Seconds1, settings.peakHold)
        assertEquals(SpectrumMapHistory.Seconds10, settings.mapHistory)
        assertEquals(SpectrumRecordFormat.WavAndPng, settings.recordFormat)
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
