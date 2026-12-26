package org.lisdev.tunekit.features.spectrum

import kotlinx.collections.immutable.persistentListOf
import org.lisdev.tunekit.core.dsp.FrequencyAxisScale
import org.lisdev.tunekit.core.dsp.PeakHoldSnapshot
import org.lisdev.tunekit.core.dsp.SPECTRUM_FLOOR_DB
import org.lisdev.tunekit.core.dsp.quantizeDbfs
import org.lisdev.tunekit.core.settings.SpectrumDbfsScale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests for the waterfall render cache and the frame interpolation holder.
 */
class SpectrumMapRenderCacheTest {

    private fun uniformRow(timeSeconds: Double, levelDb: Float): SpectrumMapRow {
        val q = quantizeDbfs(levelDb).toByte()
        return SpectrumMapRow(timeSeconds, ByteArray(513) { q })
    }

    @Test
    fun rendersBlackBelowFloorAndGrayscaleAbove() {
        val cache = SpectrumMapRenderCache()
        val rows = persistentListOf(uniformRow(0.0, -100f), uniformRow(1.0, -20f))
        cache.update(rows, width = 1, fftSize = 1024, scale = FrequencyAxisScale.Linear)
        val pixels = IntArray(2)

        cache.fillPixels(
            pixels = pixels,
            width = 1,
            height = 2,
            newestDisplayTimeSeconds = 1.0,
            historySeconds = 1f,
            floorDb = -60f,
        )

        // Top pixel lands at -80 dBFS, below the -60 dBFS floor: black.
        assertEquals(0xFF000000.toInt(), pixels[0])
        // Bottom pixel lands at -40 dBFS: opaque grayscale above black.
        val bottom = pixels[1]
        assertEquals(0xFF, (bottom ushr 24) and 0xFF)
        val red = (bottom ushr 16) and 0xFF
        val green = (bottom ushr 8) and 0xFF
        val blue = bottom and 0xFF
        assertEquals(red, green)
        assertEquals(green, blue)
        assertTrue(red > 0)
    }

    @Test
    fun emptyHistoryIsBlack() {
        val cache = SpectrumMapRenderCache()
        cache.update(persistentListOf(), width = 1, fftSize = 1024, scale = FrequencyAxisScale.Linear)
        val pixels = IntArray(2) { 0xFFFFFFFF.toInt() }

        cache.fillPixels(pixels, 1, 2, newestDisplayTimeSeconds = 1.0, historySeconds = 1f, floorDb = -100f)

        assertTrue(pixels.all { it == 0xFF000000.toInt() })
    }

    @Test
    fun fractionalScrollChangesPixels() {
        val cache = SpectrumMapRenderCache()
        val rows = persistentListOf(uniformRow(0.0, -100f), uniformRow(1.0, -20f))
        cache.update(rows, width = 1, fftSize = 1024, scale = FrequencyAxisScale.Linear)
        val before = IntArray(2)
        val after = IntArray(2)

        cache.fillPixels(before, 1, 2, newestDisplayTimeSeconds = 0.5, historySeconds = 1f, floorDb = -100f)
        cache.fillPixels(after, 1, 2, newestDisplayTimeSeconds = 1.0, historySeconds = 1f, floorDb = -100f)

        assertFalse(before.contentEquals(after), "Scrolling must move the rows between pixels")
    }

    @Test
    fun floorChangeRecomputesColorScale() {
        val cache = SpectrumMapRenderCache()
        val rows = persistentListOf(uniformRow(0.0, -40f))
        cache.update(rows, width = 1, fftSize = 1024, scale = FrequencyAxisScale.Linear)
        val high = IntArray(1)
        val low = IntArray(1)

        // The single pixel covers age 0.5 s, so display time 0.5 targets row t = 0.
        cache.fillPixels(high, 1, 1, newestDisplayTimeSeconds = 0.5, historySeconds = 1f, floorDb = -60f)
        cache.fillPixels(low, 1, 1, newestDisplayTimeSeconds = 0.5, historySeconds = 1f, floorDb = -40f)

        assertTrue(high[0] != 0xFF000000.toInt())
        assertEquals(0xFF000000.toInt(), low[0], "Level equal to the floor is black")
    }

    @Test
    fun logarithmicDbfsScaleChangesMapColorMapping() {
        val floorDb = -100f
        val linear = buildSpectrumGrayLut(floorDb, SpectrumDbfsScale.Linear)
        val logarithmic = buildSpectrumGrayLut(floorDb, SpectrumDbfsScale.Logarithmic)
        val q = quantizeDbfs(-20f)
        val linearGray = (linear[q] ushr 16) and 0xFF
        val logGray = (logarithmic[q] ushr 16) and 0xFF
        assertTrue(linearGray > 190, "Linear gray at -20 dBFS: $linearGray")
        assertTrue(logGray < linearGray, "Log dBFS scale compresses lower levels")
        assertEquals(0xFF, (logarithmic[255] ushr 16) and 0xFF)
        assertEquals(0xFF000000.toInt(), logarithmic[0])
    }

    @Test
    fun renderCacheRecomputesColorsOnDbfsScaleChange() {
        val cache = SpectrumMapRenderCache()
        val rows = persistentListOf(uniformRow(0.0, -20f))
        cache.update(rows, width = 1, fftSize = 1024, scale = FrequencyAxisScale.Linear)
        val linear = IntArray(1)
        val logarithmic = IntArray(1)

        cache.fillPixels(
            linear,
            1,
            1,
            newestDisplayTimeSeconds = 0.5,
            historySeconds = 1f,
            floorDb = -100f,
            dbfsScale = SpectrumDbfsScale.Linear,
        )
        cache.fillPixels(
            logarithmic,
            1,
            1,
            newestDisplayTimeSeconds = 0.5,
            historySeconds = 1f,
            floorDb = -100f,
            dbfsScale = SpectrumDbfsScale.Logarithmic,
        )

        assertTrue(linear[0] != logarithmic[0])
    }

    private fun state(
        frameIndex: Long,
        levels: FloatArray,
        peakFrequency: Float,
        peakLevel: Float,
        timestamp: Double,
        interval: Float,
        hold: PeakHoldSnapshot? = null,
    ): SpectrumFastState = SpectrumFastState(
        frameIndex = frameIndex,
        levelsDb = levels,
        peakFrequencyHz = peakFrequency,
        peakLevelDb = peakLevel,
        timestampSeconds = timestamp,
        intervalSeconds = interval,
        peakHold = hold,
        fftSizeSamples = 1024,
        sampleRateHz = 44_100,
    )

    @Test
    fun holderInterpolatesBetweenLastTwoFrames() {
        val holder = SpectrumAnimationHolder()
        assertFalse(holder.hasFrame())

        holder.onNewFrame(state(0, floatArrayOf(-60f, -80f), 400f, -60f, 10.0, 0.1f))
        assertEquals(400f, holder.displayPeakFrequency(0f), 0.01f)
        assertEquals(400f, holder.displayPeakFrequency(1f), 0.01f)

        holder.onNewFrame(state(1, floatArrayOf(-20f, -40f), 500f, -20f, 10.1, 0.1f))
        assertEquals(400f, holder.displayPeakFrequency(0f), 0.01f)
        assertEquals(500f, holder.displayPeakFrequency(1f), 0.01f)
        assertEquals(-60f, holder.displayPeakLevel(0f), 0.01f)
        assertEquals(-20f, holder.displayPeakLevel(1f), 0.01f)
        assertEquals(-60f, holder.previousLevels()!![0], 0.01f)
        assertEquals(-20f, holder.currentLevels()[0], 0.01f)
        assertEquals(10.0, holder.previousTimestampSeconds(), 1e-6)
        assertEquals(10.1, holder.currentTimestampSeconds(), 1e-6)
        val now = holder.displayNowSeconds()
        assertTrue(now >= 10.1 && now <= 10.2 + 1e-6)

        // The lagging clock used by the scrolling waterfall starts at the
        // previous frame timestamp and sweeps towards the current one.
        val lagging = holder.displayLaggingNowSeconds(0.25)
        assertTrue(lagging >= 10.0 - 1e-6 && lagging <= 10.1 + 1e-6)
        // Intervals above the lag cap snap straight to the newest frame.
        assertEquals(10.1, holder.displayLaggingNowSeconds(0.05), 1e-9)

        holder.clear()
        assertFalse(holder.hasFrame())
        assertEquals(0.0, holder.displayNowSeconds())
        assertEquals(0.0, holder.displayLaggingNowSeconds(0.25))
    }

    /** Held peaks are interpolated across frequency and decay smoothly. */
    @Test
    fun peakHoldCurveIsInterpolatedAcrossBinsAndDecaysSmoothly() {
        val map = buildSpectrumColumnMap(
            width = 400,
            fftSize = 1024,
            sampleRate = 44_100,
            scale = FrequencyAxisScale.Logarithmic,
        )
        val peaks = FloatArray(513) { SPECTRUM_FLOOR_DB }
        peaks[1] = -100f
        peaks[2] = -20f
        peaks[3] = SPECTRUM_FLOOR_DB
        val snapshot = PeakHoldSnapshot(
            peakDb = peaks,
            holdRemainingSeconds = DoubleArray(513) { 0.0 },
            decayDbPerSecond = 20f,
            floorDb = SPECTRUM_FLOOR_DB,
        )
        val levels = (0 until 400).map { map.peakHoldLevelAt(it, snapshot, 0.0) }
        val intermediate = levels.filter { it > -98f && it < -22f }
        assertTrue(intermediate.size > 2, "Expected interpolated held-peak columns")

        val sampleColumn = (0 until 400).first { levels[it] > -80f && levels[it] < -40f }
        val decayed = map.peakHoldLevelAt(sampleColumn, snapshot, 1.0)
        assertEquals(levels[sampleColumn] - 20f, decayed, 0.5f)
    }

    @Test
    fun frozenSnapshotUsesExactFrameData() {
        val levels = floatArrayOf(-30f, -50f)
        val state = SpectrumFastState(
            frameIndex = 7,
            levelsDb = levels,
            peakFrequencyHz = 440f,
            peakLevelDb = -30f,
            timestampSeconds = 12.5,
            fftSizeSamples = 1024,
            sampleRateHz = 44_100,
        )

        val frozen = frozenSpectrumFromFrame(state, holdElapsedSeconds = 0.25f.toDouble())!!

        assertEquals(440f, frozen.peakFrequencyHz)
        assertEquals(-30f, frozen.peakLevelDb)
        assertEquals(0.25, frozen.holdElapsedSeconds, 1e-6)
        assertTrue(levels.contentEquals(frozen.levelsDb))
        assertEquals(false, levels === frozen.levelsDb)
        assertEquals(null, frozenSpectrumFromFrame(SpectrumFastState(), 0.0))
    }

    /** Cursor-only updates repeating the frame index must not reset transitions. */
    @Test
    fun holderIgnoresSameFrameIndexUpdatesButClearsHold() {
        val holder = SpectrumAnimationHolder()
        val finite = PeakHoldSnapshot(
            peakDb = floatArrayOf(-20f),
            holdRemainingSeconds = doubleArrayOf(0.0),
            decayDbPerSecond = 20f,
            floorDb = SPECTRUM_FLOOR_DB,
        )
        holder.onNewFrame(state(0, floatArrayOf(-60f, -80f), 400f, -60f, 10.0, 0.1f))
        holder.onNewFrame(
            state(1, floatArrayOf(-20f, -40f), 500f, -20f, 10.1, 0.1f, hold = finite),
        )

        holder.onNewFrame(
            state(1, floatArrayOf(-10f, -30f), 900f, -10f, 10.1, 0.1f, hold = finite),
        )
        assertEquals(400f, holder.displayPeakFrequency(0f), 0.01f)
        assertEquals(500f, holder.displayPeakFrequency(1f), 0.01f)
        assertEquals(-60f, holder.previousLevels()!![0], 0.01f)
        assertEquals(-20f, holder.currentLevels()[0], 0.01f)
        assertTrue(holder.isHoldAnimationActive())

        holder.onNewFrame(state(1, floatArrayOf(-20f, -40f), 500f, -20f, 10.1, 0.1f))
        assertNull(holder.peakHoldSnapshot())
        assertFalse(holder.isHoldAnimationActive())
    }

    @Test
    fun holderDetectsFiniteAndInfiniteHoldAnimations() {
        val holder = SpectrumAnimationHolder()
        val finite = PeakHoldSnapshot(
            peakDb = floatArrayOf(-20f),
            holdRemainingSeconds = doubleArrayOf(0.0),
            decayDbPerSecond = 20f,
            floorDb = SPECTRUM_FLOOR_DB,
        )
        holder.onNewFrame(state(0, floatArrayOf(-20f), 400f, -20f, 0.0, 0.1f, hold = finite))
        assertTrue(holder.isHoldAnimationActive())

        val infinite = PeakHoldSnapshot(
            peakDb = floatArrayOf(-20f),
            holdRemainingSeconds = doubleArrayOf(Double.POSITIVE_INFINITY),
            decayDbPerSecond = 20f,
            floorDb = SPECTRUM_FLOOR_DB,
        )
        holder.onNewFrame(state(1, floatArrayOf(-20f), 400f, -20f, 0.1, 0.1f, hold = infinite))
        assertFalse(holder.isHoldAnimationActive())
        assertEquals(-20f, holder.peakHoldSnapshot()!!.levelAt(0, 100.0), 0.01f)
    }
}
