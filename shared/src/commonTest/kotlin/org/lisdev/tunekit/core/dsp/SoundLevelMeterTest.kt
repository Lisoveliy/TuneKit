package org.lisdev.tunekit.core.dsp

import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests of [SoundLevelMeter]: levels, weighting, time constants, Leq,
 * extrema, peak, clipping, stereo and calibration offsets.
 */
class SoundLevelMeterTest {

    @Test
    fun fullScaleSineReadsZeroDbfsForZWeighting() {
        val meter = SoundLevelMeter(
            weighting = FrequencyWeighting.Z,
            timeWeighting = TimeWeighting.Fast,
            calibrationOffsetDb = 120f,
        )
        meter.process(sine(amplitude = 0.5f, seconds = 2.0))
        val frame = meter.snapshot()
        val rmsDbfs = 20.0 * log10(0.5)
        assertEquals(rmsDbfs.toFloat(), frame.left.currentDbfs!!, 0.1f)
        assertEquals((rmsDbfs + 120.0).toFloat(), frame.left.currentSpl!!, 0.1f)
        assertEquals(frame.left.currentSpl!!, frame.left.leqSpl!!, 0.1f)
        assertEquals(frame.left.currentSpl!!, frame.left.maxSpl!!, 0.1f)
        assertFalse(frame.left.clipped)
        // A steady tone with Min started before the sound includes the rise,
        // so Min is checked after clearing the statistics while the tone continues.
        meter.resetStatistics()
        meter.process(sine(amplitude = 0.5f, seconds = 0.5))
        val steady = meter.snapshot().left
        assertEquals(steady.currentSpl!!, steady.minSpl!!, 0.1f)
        assertEquals(steady.currentSpl!!, steady.maxSpl!!, 0.1f)
    }

    @Test
    fun minIgnoresStartupRiseFromZeroAndFromSilence() {
        fun quietMeter() = SoundLevelMeter(
            weighting = FrequencyWeighting.Z,
            timeWeighting = TimeWeighting.Fast,
            calibrationOffsetDb = 105f,
        )

        val fromStart = quietMeter()
        fromStart.process(sine(amplitude = 0.0003f, frames = 44_100))
        val started = fromStart.snapshot().left
        val startedMin = assertNotNull(started.minSpl)
        assertTrue(startedMin > 0f, "Min after start was $startedMin dB SPL")
        assertTrue(started.currentSpl!! - startedMin < 3f)

        val afterSilence = quietMeter()
        afterSilence.process(FloatArray(44_100))
        afterSilence.process(sine(amplitude = 0.0003f, frames = 44_100))
        val resumed = afterSilence.snapshot().left
        val resumedMin = assertNotNull(resumed.minSpl)
        assertTrue(resumedMin > 0f, "Min after silence was $resumedMin dB SPL")
        assertTrue(resumed.currentSpl!! - resumedMin < 3f)
    }

    @Test
    fun peakCarriesSineCrestFactor() {
        val meter = SoundLevelMeter(
            weighting = FrequencyWeighting.Z,
            calibrationOffsetDb = 120f,
        )
        meter.process(sine(amplitude = 0.5f, seconds = 1.0))
        val levels = meter.snapshot().left
        val expectedPeak = 20.0 * log10(0.5) + SoundLevelMeter.CREST_FACTOR_DB + 120.0
        assertEquals(expectedPeak.toFloat(), levels.peakSpl!!, 0.2f)
        assertEquals((levels.leqSpl!! + SoundLevelMeter.CREST_FACTOR_DB).toFloat(), levels.peakSpl!!, 0.25f)
    }

    @Test
    fun steadySineFramePeakIsCrestFactorAboveTimeWeightedLevel() {
        val meter = SoundLevelMeter(
            weighting = FrequencyWeighting.Z,
            timeWeighting = TimeWeighting.Fast,
            calibrationOffsetDb = 120f,
        )
        meter.process(sine(amplitude = 0.5f, frames = 44_100))
        val frame = meter.process(sine(amplitude = 0.5f, frames = 4096))
        val levels = frame.left
        val framePeak = assertNotNull(levels.framePeakDbfs)
        val current = assertNotNull(levels.currentDbfs)
        assertEquals(SoundLevelMeter.CREST_FACTOR_DB.toFloat(), framePeak - current, 0.25f)
    }

    @Test
    fun digitalSilenceReportsNoLevels() {
        val meter = SoundLevelMeter(weighting = FrequencyWeighting.Z)
        val frame = meter.process(FloatArray(44_100))
        assertNull(frame.left.currentDbfs)
        assertNull(frame.left.currentSpl)
        assertNull(frame.left.leqSpl)
        assertNull(frame.left.maxSpl)
        assertNull(frame.left.minSpl)
        assertNull(frame.left.peakSpl)
        assertFalse(frame.left.clipped)
    }

    @Test
    fun leqAveragesEnergyIncludingSilence() {
        val meter = SoundLevelMeter(
            weighting = FrequencyWeighting.Z,
            timeWeighting = TimeWeighting.Fast,
            calibrationOffsetDb = 120f,
        )
        val tone = sine(amplitude = 0.5f, seconds = 1.0)
        meter.process(tone)
        val firstHalf = meter.snapshot().left.leqSpl!!
        meter.process(FloatArray(44_100))
        val levels = meter.snapshot().left
        // Half the time had energy and half was silence: Leq drops by 3.01 dB.
        assertEquals(firstHalf - 3.0103f, levels.leqSpl!!, 0.05f)
        assertTrue(levels.maxSpl!! > levels.minSpl!!)
    }

    @Test
    fun resetStatisticsKeepsCurrentLevelAndClearsAccumulation() {
        val meter = SoundLevelMeter(
            weighting = FrequencyWeighting.Z,
            calibrationOffsetDb = 120f,
        )
        meter.process(sine(amplitude = 0.5f, seconds = 1.0))
        val before = meter.snapshot().left
        meter.resetStatistics()
        val after = meter.snapshot().left
        assertEquals(before.currentSpl!!, after.currentSpl!!, 0.01f)
        assertNull(after.leqSpl)
        assertNull(after.maxSpl)
        assertNull(after.minSpl)
        assertNull(after.peakSpl)
    }

    @Test
    fun calibrationOffsetShiftsAllSplLevels() {
        val meter = SoundLevelMeter(
            weighting = FrequencyWeighting.Z,
            calibrationOffsetDb = 120f,
        )
        meter.process(sine(amplitude = 0.5f, seconds = 1.0))
        val before = meter.snapshot().left
        meter.setCalibrationOffsetDb(124f)
        val after = meter.snapshot().left
        assertEquals(before.currentDbfs!!, after.currentDbfs!!, 0.001f)
        assertEquals(before.currentSpl!! + 4f, after.currentSpl!!, 0.01f)
        assertEquals(before.leqSpl!! + 4f, after.leqSpl!!, 0.01f)
        assertEquals(before.peakSpl!! + 4f, after.peakSpl!!, 0.01f)
    }

    @Test
    fun calibrationFormulaSubtractsMeasuredDbfsFromReference() {
        assertEquals(120f, calibrationOffsetDb(referenceDb = 94f, measuredDbfs = -26f), 0.001f)
        assertEquals(117.5f, calibrationOffsetDb(referenceDb = 114f, measuredDbfs = -3.5f), 0.001f)
    }

    @Test
    fun fastReachesSixtyThreePercentIn125Milliseconds() {
        val meter = SoundLevelMeter(
            weighting = FrequencyWeighting.Z,
            timeWeighting = TimeWeighting.Fast,
            calibrationOffsetDb = 120f,
        )
        meter.process(sine(amplitude = 1f, seconds = 0.125))
        val level = meter.snapshot().left.currentDbfs!!
        // One time constant: 1 - exp(-1) = 0.632 of final power => -1.99 dB.
        assertEquals(-1.99f, level, 0.35f)
    }

    @Test
    fun slowReachesSixtyThreePercentInOneSecond() {
        val meter = SoundLevelMeter(
            weighting = FrequencyWeighting.Z,
            timeWeighting = TimeWeighting.Slow,
            calibrationOffsetDb = 120f,
        )
        meter.process(sine(amplitude = 1f, seconds = 1.0))
        val level = meter.snapshot().left.currentDbfs!!
        assertEquals(-1.99f, level, 0.25f)
    }

    @Test
    fun impulseAttacksFastAndDecaysSlowly() {
        val meter = SoundLevelMeter(
            weighting = FrequencyWeighting.Z,
            timeWeighting = TimeWeighting.Impulse,
            calibrationOffsetDb = 120f,
        )
        meter.process(sine(amplitude = 1f, seconds = 0.035))
        val attack = meter.snapshot().left.currentDbfs!!
        assertEquals(-1.99f, attack, 0.4f)

        meter.process(sine(amplitude = 1f, seconds = 2.0))
        val steady = meter.snapshot().left.currentDbfs!!
        // Asymmetric attack/decay rectifies a sine slightly above its RMS level.
        assertTrue(steady in -1f..4f, "Impulse level of a full-scale sine was $steady dBFS")

        meter.process(FloatArray(66_150))
        val decayed = meter.snapshot().left.currentDbfs!!
        // 1.5 s of silence: power decays by 1/e => level drops by 4.34 dB.
        assertEquals(steady - 4.343f, decayed, 1.0f)
    }

    @Test
    fun timeWeightingChangeResetsExtremaButKeepsLeqAndPeak() {
        val meter = SoundLevelMeter(
            weighting = FrequencyWeighting.Z,
            timeWeighting = TimeWeighting.Fast,
            calibrationOffsetDb = 120f,
        )
        meter.process(sine(amplitude = 0.5f, seconds = 1.0))
        val before = meter.snapshot().left
        meter.setTimeWeighting(TimeWeighting.Slow)
        val after = meter.snapshot().left
        assertEquals(before.leqSpl!!, after.leqSpl!!, 0.01f)
        assertEquals(before.peakSpl!!, after.peakSpl!!, 0.01f)
        assertNull(after.maxSpl)
        assertNull(after.minSpl)
        assertNotNull(after.currentSpl)
    }

    @Test
    fun weightingChangeResetsEverything() {
        val meter = SoundLevelMeter(
            weighting = FrequencyWeighting.Z,
            calibrationOffsetDb = 120f,
        )
        meter.process(sine(amplitude = 0.5f, seconds = 1.0))
        meter.setWeighting(FrequencyWeighting.A)
        val levels = meter.snapshot().left
        assertNull(levels.currentSpl)
        assertNull(levels.leqSpl)
        assertNull(levels.maxSpl)
        assertNull(levels.minSpl)
        assertNull(levels.peakSpl)
    }

    @Test
    fun clippingPersistsWithinHoldWindowAndClearsOnReset() {
        val meter = SoundLevelMeter(
            weighting = FrequencyWeighting.Z,
            calibrationOffsetDb = 120f,
        )
        val hot = FloatArray(512) { if (it % 2 == 0) 1.0f else -1.0f }
        meter.process(hot)
        assertTrue(meter.snapshot().left.clipped)
        meter.process(FloatArray(512))
        assertTrue(meter.snapshot().left.clipped)
        meter.resetStatistics()
        assertFalse(meter.snapshot().left.clipped)
    }

    @Test
    fun nearFullScalePcmBelowRailIsNotFlaggedAsClipping() {
        val meter = SoundLevelMeter(
            weighting = FrequencyWeighting.Z,
            calibrationOffsetDb = 120f,
        )
        val nearRail = 32_666f / 32_768f
        val hot = FloatArray(512) { if (it % 2 == 0) nearRail else -nearRail }
        meter.process(hot)
        assertFalse(meter.snapshot().left.clipped)
    }

    @Test
    fun clippingAutoClearsAfterOneSecondWithoutClippedSamples() {
        val meter = SoundLevelMeter(
            weighting = FrequencyWeighting.Z,
            calibrationOffsetDb = 120f,
        )
        val hot = FloatArray(512) { if (it % 2 == 0) 1.0f else -1.0f }
        meter.process(hot)
        assertTrue(meter.snapshot().left.clipped)

        meter.process(FloatArray(44_000))
        assertTrue(meter.snapshot().left.clipped)

        meter.process(FloatArray(200))
        assertFalse(meter.snapshot().left.clipped)
    }

    @Test
    fun framePeakCapturesShortSpikeSmoothedByTimeWeighting() {
        val meter = SoundLevelMeter(
            weighting = FrequencyWeighting.Z,
            timeWeighting = TimeWeighting.Fast,
            calibrationOffsetDb = 120f,
        )
        val spikeChunk = FloatArray(512)
        spikeChunk[10] = 0.5f
        val frame = meter.process(spikeChunk)
        val levels = frame.left

        val framePeak = assertNotNull(levels.framePeakDbfs)
        val current = assertNotNull(levels.currentDbfs)
        assertTrue(framePeak > -6f, "Spike peak was $framePeak dBFS")
        assertTrue(framePeak - current > 20f, "Peak $framePeak vs smoothed $current")
    }

    @Test
    fun stereoMeterProcessesChannelsIndependently() {
        val meter = SoundLevelMeter(
            weighting = FrequencyWeighting.Z,
            channelCount = 2,
            calibrationOffsetDb = 120f,
        )
        val frames = 44_100
        val left = sine(amplitude = 0.5f, frames = frames)
        val right = FloatArray(frames)
        val result = meter.process(left, right, frames)
        val leftLevels = result.left
        val rightLevels = result.right!!
        assertEquals((20.0 * log10(0.5) + 120.0).toFloat(), leftLevels.currentSpl!!, 0.2f)
        assertNull(rightLevels.currentSpl)
        assertNull(rightLevels.leqSpl)
        assertEquals(frames.toLong(), result.processedFrames)
    }

    @Test
    fun stereoMeterProvidesMixedSumChannel() {
        val meter = SoundLevelMeter(
            weighting = FrequencyWeighting.Z,
            timeWeighting = TimeWeighting.Fast,
            channelCount = 2,
            calibrationOffsetDb = 120f,
        )
        val frames = 44_100
        val left = sine(amplitude = 0.5f, frames = frames)
        val right = sine(amplitude = 0.25f, frames = frames)
        val result = meter.process(left, right, frames)
        val sum = assertNotNull(result.sum)
        val expectedSum = (20.0 * log10(0.375) + 120.0).toFloat()
        assertEquals(expectedSum, sum.currentSpl!!, 0.2f)
        assertEquals(2.4988f, result.left.currentSpl!! - sum.currentSpl!!, 0.2f)
        assertEquals(sum.currentSpl!!, sum.leqSpl!!, 0.2f)
        assertEquals(sum.currentSpl!!, sum.maxSpl!!, 0.1f)
    }

    @Test
    fun sumChannelIsMarkedClippedWhenEitherInputChannelClips() {
        val meter = SoundLevelMeter(
            weighting = FrequencyWeighting.Z,
            timeWeighting = TimeWeighting.Fast,
            channelCount = 2,
            calibrationOffsetDb = 120f,
        )
        val frames = 512
        val left = FloatArray(frames) { if (it % 2 == 0) 1.0f else -1.0f }
        val right = FloatArray(frames) { if (it % 2 == 0) 0.1f else -0.1f }
        val result = meter.process(left, right, frames)
        assertTrue(result.left.clipped)
        assertFalse(result.right!!.clipped)
        assertTrue(result.sum!!.clipped)

        meter.process(FloatArray(44_000), FloatArray(44_000))
        assertTrue(meter.snapshot().sum!!.clipped)
        meter.process(FloatArray(200), FloatArray(200))
        assertFalse(meter.snapshot().sum!!.clipped)
    }

    @Test
    fun monoMeterIgnoresRightArrayAndHasNoRightLevels() {
        val meter = SoundLevelMeter(weighting = FrequencyWeighting.Z)
        val frame = meter.process(sine(amplitude = 0.5f, frames = 512), FloatArray(512), 512)
        assertNull(frame.right)
        assertTrue(frame.left.currentSpl != null)
    }

    private fun sine(amplitude: Float, seconds: Double = 1.0): FloatArray =
        sine(amplitude, frames = (44_100 * seconds).toInt())

    private fun sine(amplitude: Float, frames: Int): FloatArray = FloatArray(frames) { index ->
        (amplitude * sin(2.0 * PI * 1_000.0 * index / 44_100.0)).toFloat()
    }
}
