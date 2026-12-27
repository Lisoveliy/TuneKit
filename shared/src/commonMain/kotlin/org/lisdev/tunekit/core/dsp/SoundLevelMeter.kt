package org.lisdev.tunekit.core.dsp

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Time weighting of the sound level meter according to IEC 61672-1.
 *
 * @property attackTauSeconds Exponential time constant applied while the
 * weighted power rises, seconds.
 * @property decayTauSeconds Exponential time constant applied while the
 * weighted power falls, seconds.
 */
enum class TimeWeighting(val attackTauSeconds: Double, val decayTauSeconds: Double) {
    /** Fast weighting: 125 ms time constant. */
    Fast(0.125, 0.125),

    /** Slow weighting: 1 s time constant. */
    Slow(1.0, 1.0),

    /** Impulse weighting: 35 ms attack and 1500 ms decay. */
    Impulse(0.035, 1.5),
}

/**
 * Measurement values of one audio channel converted to sound pressure
 * levels (dB SPL) with the current calibration offset.
 *
 * Power-based fields are `null` when the measured power is below the
 * internal floor of [SoundLevelMeter.MIN_DBFS]; the UI renders them as
 * `--.-`.
 *
 * @property currentDbfs Current time-weighted level in dBFS.
 * @property currentSpl Current time-weighted level in dB SPL.
 * @property leqSpl Equivalent continuous level (Leq) since the last reset
 * in dB SPL, or `null` when no energy was integrated.
 * @property maxSpl Maximum time-weighted level in dB SPL since the last
 * reset (or time weighting change), or `null` before the first valid sample.
 * @property minSpl Minimum time-weighted level in dB SPL since the last
 * reset (or time weighting change), or `null` before the first valid sample.
 * @property peakSpl Sample peak level in dB SPL (`20·log10(max|x_w|) + K + 3.01`),
 * or `null` while no non-zero sample has been seen.
 * @property framePeakDbfs Sample peak of the last [SoundLevelMeter.process]
 * call in dBFS (sine-referenced with the +3.01 dB crest factor), or `null`
 * when the call contained only zeros. Used by the graph to show short peaks
 * that time weighting smooths away.
 * @property clipped Whether the raw input is clipped: set when a sample
 * reaches the PCM clipping rails (±32767/−32768) and cleared automatically
 * after one second without clipped samples or by [SoundLevelMeter.resetStatistics].
 * For the mixed sum channel it is set when either stereo input channel clips.
 */
data class ChannelLevels(
    val currentDbfs: Float?,
    val currentSpl: Float?,
    val leqSpl: Float?,
    val maxSpl: Float?,
    val minSpl: Float?,
    val peakSpl: Float?,
    val clipped: Boolean,
    val framePeakDbfs: Float? = null,
)

/**
 * Result of processing samples through [SoundLevelMeter].
 *
 * @property left Levels of the left (or only mono) channel.
 * @property right Levels of the right channel, or `null` for a mono meter.
 * @property processedFrames Total frames processed by this meter instance
 * since its creation.
 * @property sum Levels of the mixed `(L + R) / 2` channel for a stereo
 * meter, or `null` for a mono meter.
 */
data class SoundLevelFrame(
    val left: ChannelLevels,
    val right: ChannelLevels?,
    val processedFrames: Long,
    val sum: ChannelLevels? = null,
)

/**
 * Pure-Kotlin sound level meter engine: frequency weighting, exponential
 * time weighting, equivalent continuous level, extrema, peak and clipping
 * detection for one or two channels.
 *
 * Levels follow the sine-referenced dBFS convention shared with the
 * spectrum analyzer: a full-scale sine (amplitude 1.0) reads 0 dBFS, i.e.
 * `L_dBFS = 10·log10(2·P)` where `P` is the mean square of the weighted
 * signal. Sound pressure levels are `L_SPL = L_dBFS + K` with the additive
 * calibration offset `K` ([calibrationOffsetDb]); the default offset is
 * [DEFAULT_CALIBRATION_OFFSET_DB] and leaves the meter uncalibrated until
 * the user changes it. The sample peak level carries the sine crest factor
 * (+[CREST_FACTOR_DB]), so a 94.0 dB sine also reads a 97.0 dB peak level.
 *
 * The engine does not allocate per sample; one instance is owned by the
 * meter capture pipeline and is not thread-safe. Command methods that change
 * settings
 * ([setWeighting], [setTimeWeighting], [reset], [setCalibrationOffsetDb])
 * must be called under the same lock that serializes [process] calls.
 *
 * @param weighting Initial frequency weighting.
 * @param timeWeighting Initial time weighting.
 * @param channelCount Number of audio channels: `1` for mono or `2` for
 * stereo.
 * @param calibrationOffsetDb Calibration offset `K` in dB, added to every
 * level to obtain dB SPL.
 * @param sampleRate Sample rate in hertz; the weighted filter coefficients
 * are designed for the supported 44.1 kHz stream.
 */
class SoundLevelMeter(
    weighting: FrequencyWeighting = FrequencyWeighting.A,
    timeWeighting: TimeWeighting = TimeWeighting.Fast,
    val channelCount: Int = 1,
    calibrationOffsetDb: Float = DEFAULT_CALIBRATION_OFFSET_DB,
    private val sampleRate: Int = 44_100,
) {

    init {
        require(channelCount in 1..2) { "channelCount must be 1 or 2, was $channelCount" }
        require(sampleRate > 0) { "sampleRate must be positive, was $sampleRate" }
        require(calibrationOffsetDb.isFinite()) { "calibrationOffsetDb must be finite, was $calibrationOffsetDb" }
    }

    /** Frequency weighting currently applied to the channels. */
    var weighting: FrequencyWeighting = weighting
        private set

    /** Time weighting currently applied to the channels. */
    var timeWeighting: TimeWeighting = timeWeighting
        private set

    /** Calibration offset `K` in dB applied when producing dB SPL values. */
    var calibrationOffsetDb: Float = calibrationOffsetDb
        private set

    /** Channel states: index 0 is left/mono, index 1 is right. */
    private val channels: Array<ChannelState> = Array(channelCount) {
        ChannelState(weighting, timeWeighting, sampleRate)
    }

    /** Mixed `(L + R) / 2` channel of a stereo meter; `null` for mono. */
    private val sumChannel: ChannelState? = if (channelCount == 2) {
        ChannelState(weighting, timeWeighting, sampleRate)
    } else {
        null
    }

    /** Total number of frames processed since the meter was created. */
    var processedFrames: Long = 0L
        private set

    /**
     * Switches the frequency weighting and clears all accumulated state
     * (filters, time weighting, Leq, extrema, peak and clipping).
     *
     * @param newWeighting New frequency weighting.
     */
    fun setWeighting(newWeighting: FrequencyWeighting) {
        if (newWeighting == weighting) return
        weighting = newWeighting
        for (channel in channels) {
            channel.resetAll(newWeighting, timeWeighting)
        }
        sumChannel?.resetAll(newWeighting, timeWeighting)
    }

    /**
     * Switches the time weighting and resets only the state that depends on
     * it: the time-weighted power starts from zero and the Max/Min extrema
     * are cleared, while filters, Leq integration, peak and clipping are
     * preserved.
     *
     * @param newTimeWeighting New time weighting.
     */
    fun setTimeWeighting(newTimeWeighting: TimeWeighting) {
        if (newTimeWeighting == timeWeighting) return
        timeWeighting = newTimeWeighting
        for (channel in channels) {
            channel.applyTimeWeighting(newTimeWeighting)
        }
        sumChannel?.applyTimeWeighting(newTimeWeighting)
    }

    /**
     * Applies a new calibration offset `K`. Accumulated levels are stored
     * internally in power/dBFS terms, so every reported dB SPL value shifts
     * by the offset difference on the next snapshot.
     *
     * @param offsetDb New calibration offset in dB.
     */
    fun setCalibrationOffsetDb(offsetDb: Float) {
        if (!offsetDb.isFinite()) return
        calibrationOffsetDb = offsetDb
    }

    /**
     * Resets the integrated statistics (Leq, Max, Min, Peak and clipping)
     * while keeping the frequency filters and the current time-weighted
     * power, so the live reading continues without a dip.
     */
    fun resetStatistics() {
        for (channel in channels) {
            channel.resetStatistics()
        }
        sumChannel?.resetStatistics()
    }

    /**
     * Processes a block of mono or stereo samples.
     *
     * @param left Samples of the left (or only mono) channel.
     * @param right Samples of the right channel for a stereo meter; ignored
     * by a mono meter.
     * @param frameCount Number of frames to process from the arrays.
     * @return Current snapshot of both channels.
     */
    fun process(left: FloatArray, right: FloatArray? = null, frameCount: Int = left.size): SoundLevelFrame {
        require(frameCount in 0..left.size) {
            "frameCount $frameCount is outside the left array of ${left.size} samples"
        }
        if (channelCount == 2) {
            require(right != null && frameCount <= right.size) {
                "A stereo meter requires a right array with at least $frameCount samples"
            }
        }
        val leftState = channels[0]
        val rightState = if (channelCount == 2) channels[1] else null
        val sumState = sumChannel
        for (channel in channels) {
            channel.framePeakAbs = 0.0
        }
        sumState?.framePeakAbs = 0.0
        for (index in 0 until frameCount) {
            val leftSample = left[index]
            processSample(leftState, leftSample)
            if (rightState != null) {
                val rightSample = right!![index]
                processSample(rightState, rightSample)
                processSample(
                    sumState!!,
                    (leftSample + rightSample) * 0.5f,
                    clippedSample = isClippedSample(leftSample) || isClippedSample(rightSample),
                )
            }
        }
        processedFrames += frameCount.toLong()
        return snapshot()
    }

    /** Returns the current snapshot without processing new samples. */
    fun snapshot(): SoundLevelFrame = SoundLevelFrame(
        left = channels[0].levels(calibrationOffsetDb),
        right = if (channelCount == 2) channels[1].levels(calibrationOffsetDb) else null,
        processedFrames = processedFrames,
        sum = sumChannel?.levels(calibrationOffsetDb),
    )

    /** Whether one raw sample reaches the PCM clipping rails. */
    private fun isClippedSample(raw: Float): Boolean = raw <= -1f || raw >= CLIP_THRESHOLD

    /**
     * Processes one raw sample of a single channel. [clippedSample] overrides
     * the clipping detection for the mixed sum channel, which is marked
     * clipped when either stereo input reaches the rails.
     */
    private fun processSample(channel: ChannelState, raw: Float, clippedSample: Boolean = isClippedSample(raw)) {
        if (clippedSample) {
            channel.clipped = true
            channel.clipHoldRemaining = channel.clipHoldFrames
        } else if (channel.clipHoldRemaining > 0) {
            channel.clipHoldRemaining -= 1
            if (channel.clipHoldRemaining == 0) {
                channel.clipped = false
            }
        }
        val weighted = channel.filter.process(raw.toDouble())
        val power = weighted * weighted
        channel.timePower = when (timeWeighting) {
            TimeWeighting.Fast, TimeWeighting.Slow -> {
                val alpha = channel.smoothingAlpha
                channel.timePower + alpha * (power - channel.timePower)
            }

            TimeWeighting.Impulse -> {
                val alpha = if (power > channel.timePower) channel.attackAlpha else channel.decayAlpha
                channel.timePower + alpha * (power - channel.timePower)
            }
        }
        val timePower = channel.timePower
        if (timePower >= MIN_POWER) {
            if (timePower > channel.maxPower) channel.maxPower = timePower
            // Skip the artificial rise from zero/below-floor for Min: it is
            // only recorded after one attack time constant of a valid level,
            // so the startup transient cannot latch a near-floor minimum.
            if (channel.minWarmupRemaining > 0) {
                channel.minWarmupRemaining -= 1
            } else if (timePower < channel.minPower) {
                channel.minPower = timePower
            }
        } else {
            channel.minWarmupRemaining = channel.minWarmupFrames
        }
        channel.energySum += power
        channel.energySamples += 1L
        val magnitude = abs(weighted)
        if (magnitude > channel.peakAbs) channel.peakAbs = magnitude
        if (magnitude > channel.framePeakAbs) channel.framePeakAbs = magnitude
    }

    /**
     * Mutable processing state of one channel: filter, time-weighted power
     * and accumulated statistics.
     */
    private class ChannelState(
        weighting: FrequencyWeighting,
        timeWeighting: TimeWeighting,
        private val sampleRate: Int,
    ) {
        var filter: WeightingFilter = WeightingFilter(weighting)
        var smoothingAlpha: Double = smoothingAlpha(timeWeighting.attackTauSeconds, sampleRate)
        var attackAlpha: Double = smoothingAlpha(timeWeighting.attackTauSeconds, sampleRate)
        var decayAlpha: Double = smoothingAlpha(timeWeighting.decayTauSeconds, sampleRate)
        var timePower: Double = 0.0
        var energySum: Double = 0.0
        var energySamples: Long = 0L
        var maxPower: Double = Double.NEGATIVE_INFINITY
        var minPower: Double = Double.POSITIVE_INFINITY
        var peakAbs: Double = 0.0
        var framePeakAbs: Double = 0.0
        var clipped: Boolean = false
        val clipHoldFrames: Int = sampleRate
        var clipHoldRemaining: Int = 0

        /** Attack time constant of the selected weighting in samples. */
        var minWarmupFrames: Int = attackTauFrames(timeWeighting, sampleRate)

        /** Valid-level samples still required before Min starts tracking. */
        var minWarmupRemaining: Int = minWarmupFrames

        fun applyTimeWeighting(newTimeWeighting: TimeWeighting) {
            smoothingAlpha = smoothingAlpha(newTimeWeighting.attackTauSeconds, sampleRate)
            attackAlpha = smoothingAlpha(newTimeWeighting.attackTauSeconds, sampleRate)
            decayAlpha = smoothingAlpha(newTimeWeighting.decayTauSeconds, sampleRate)
            minWarmupFrames = attackTauFrames(newTimeWeighting, sampleRate)
            minWarmupRemaining = 0
            maxPower = Double.NEGATIVE_INFINITY
            minPower = Double.POSITIVE_INFINITY
        }

        fun resetAll(newWeighting: FrequencyWeighting, newTimeWeighting: TimeWeighting) {
            filter = WeightingFilter(newWeighting)
            timePower = 0.0
            applyTimeWeighting(newTimeWeighting)
            resetStatistics()
        }

        fun resetStatistics() {
            energySum = 0.0
            energySamples = 0L
            maxPower = Double.NEGATIVE_INFINITY
            minPower = Double.POSITIVE_INFINITY
            peakAbs = 0.0
            framePeakAbs = 0.0
            clipped = false
            clipHoldRemaining = 0
            minWarmupRemaining = if (timePower >= MIN_POWER) 0 else minWarmupFrames
        }

        fun levels(offsetDb: Float): ChannelLevels {
            val currentDbfs = dbfsFromPower(timePower)
            val leqPower = if (energySamples > 0L) energySum / energySamples.toDouble() else 0.0
            val leqDbfs = dbfsFromPower(leqPower)
            val maxDb = dbfsFromPower(maxPower)
            val minDb = dbfsFromPower(minPower)
            val peakDbfs = if (peakAbs > 0.0) {
                (20.0 * log10(peakAbs) + CREST_FACTOR_DB).toFloat()
            } else {
                null
            }
            val framePeakDbfs = if (framePeakAbs > 0.0) {
                (20.0 * log10(framePeakAbs) + CREST_FACTOR_DB).toFloat()
            } else {
                null
            }
            return ChannelLevels(
                currentDbfs = currentDbfs,
                currentSpl = currentDbfs?.plus(offsetDb),
                leqSpl = leqDbfs?.plus(offsetDb),
                maxSpl = maxDb?.plus(offsetDb),
                minSpl = minDb?.plus(offsetDb),
                peakSpl = peakDbfs?.plus(offsetDb),
                clipped = clipped,
                framePeakDbfs = framePeakDbfs,
            )
        }
    }

    companion object {
        /** Internal level floor in dBFS; lower powers are reported as `null`. */
        const val MIN_DBFS: Float = -120f

        /** Default uncalibrated offset `K` in dB. */
        const val DEFAULT_CALIBRATION_OFFSET_DB: Float = 120f

        /** Sine crest factor in dB (`20·log10(√2)`), added to the sample peak level. */
        const val CREST_FACTOR_DB: Double = 3.010299956639812

        /**
         * Highest positive PCM16 sample (32767/32768) treated as clipping;
         * the negative rail is −1.0. Values below these rails are not flagged.
         */
        const val CLIP_THRESHOLD: Float = 32_767f / 32_768f

        /** Mean-square power corresponding to [MIN_DBFS] in the sine-referenced convention. */
        private const val MIN_POWER: Double = 0.5 * 1.0e-12

        /** Computes the one-pole smoothing coefficient for a time constant. */
        private fun smoothingAlpha(tauSeconds: Double, sampleRate: Int): Double =
            1.0 - exp(-1.0 / (sampleRate * tauSeconds))

        /** Attack time constant in whole samples, at least one. */
        private fun attackTauFrames(timeWeighting: TimeWeighting, sampleRate: Int): Int =
            (timeWeighting.attackTauSeconds * sampleRate).roundToInt().coerceAtLeast(1)

        /** Converts a mean-square power to dBFS, or `null` below the floor. */
        private fun dbfsFromPower(power: Double): Float? {
            if (!power.isFinite() || power < MIN_POWER) return null
            val dbfs = 10.0 * log10(2.0 * power)
            return if (dbfs.isFinite()) dbfs.coerceAtLeast(MIN_DBFS.toDouble()).toFloat() else null
        }
    }
}

/**
 * Converts a calibration offset in dB SPL per dBFS to the same offset with
 * no rounding; kept as a top-level helper for tests and the calibration
 * flow that share the power-to-level math.
 *
 * @param referenceDb Reference sound pressure level of the calibration
 * source, dB SPL.
 * @param measuredDbfs Measured level of the calibration source in dBFS.
 * @return Calibration offset `K = reference − measured`, dB.
 */
fun calibrationOffsetDb(referenceDb: Float, measuredDbfs: Float): Float = referenceDb - measuredDbfs

/**
 * Converts a mean-square weighted power to dBFS using the meter convention
 * (a full-scale sine reads 0 dBFS).
 *
 * @param power Mean-square weighted signal power.
 * @return Level in dBFS, or `null` below [SoundLevelMeter.MIN_DBFS].
 */
fun dbfsFromMeanSquare(power: Double): Float? {
    if (!power.isFinite() || power < 0.5 * 10.0.pow(-12.0)) return null
    val dbfs = 10.0 * log10(2.0 * power)
    return if (dbfs.isFinite()) dbfs.coerceAtLeast(SoundLevelMeter.MIN_DBFS.toDouble()).toFloat() else null
}
