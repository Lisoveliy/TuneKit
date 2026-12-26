package org.lisdev.tunekit.features.noisemeter

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf
import org.lisdev.tunekit.core.audio.MicrophonePermissionStatus

/** Measuring channel selected on the horizontal dB meter. */
enum class MeterChannel {
    /** Left channel, or the only channel of a mono stream. */
    Left,

    /** Right channel of a stereo stream. */
    Right,
}

/** Assignment of one of the two horizontal dB meter slots. */
enum class MeterSlotMode {
    /** Stereo view: two bars for the left and right channels (or one mono bar). */
    Stereo,

    /** Current selected-channel level in dB SPL with the calibration offset. */
    Spl,

    /** Current selected-channel level in dBFS (sine-referenced). */
    Dbfs,
}

/** One of the two assignable horizontal dB meter slots under the value. */
enum class MeterSlot {
    /** Upper meter slot. */
    First,

    /** Lower meter slot. */
    Second,
}

/**
 * Levels of one channel as shown in the UI, in both dBFS and dB SPL.
 *
 * @property currentDbfs Current time-weighted level in dBFS, or `null` below
 * the internal floor.
 * @property currentSpl Current time-weighted level in dB SPL, or `null` below
 * the internal floor.
 * @property leqSpl Integrated equivalent level since the last reset, or
 * `null` when no energy was integrated.
 * @property maxSpl Maximum time-weighted level since the last reset or time
 * weighting change, or `null` before the first valid sample.
 * @property minSpl Minimum time-weighted level since the last reset or time
 * weighting change, or `null` before the first valid sample.
 * @property peakSpl Sample peak level in dB SPL, or `null` while no non-zero
 * sample has been seen.
 * @property clipped Whether the raw input clipped since the last reset.
 */
@Immutable
data class NoiseChannelLevels(
    val currentDbfs: Float? = null,
    val currentSpl: Float? = null,
    val leqSpl: Float? = null,
    val maxSpl: Float? = null,
    val minSpl: Float? = null,
    val peakSpl: Float? = null,
    val clipped: Boolean = false,
)

/**
 * One point of the level history graph in dBFS.
 *
 * @property timestampSeconds Measurement time on the current timeline,
 * seconds.
 * @property levelDbfs Current time-weighted level in dBFS at that time.
 */
@Immutable
data class NoiseGraphPoint(val timestampSeconds: Double, val levelDbfs: Float)

/**
 * Slowly changing UI state of the noise meter screen.
 *
 * @property microphonePermission Microphone permission reported by the
 * shared audio session.
 * @property isCapturing Whether the microphone capture pipeline is running.
 * @property hold Whether measurement is paused and the displayed value,
 * statistics and graph are frozen.
 * @property isStereo Whether the active capture stream has two channels.
 * @property selectedChannel Channel shown by the value, statistics and
 * graph; in mono it always stays [MeterChannel.Left]. In the stereo meter
 * slot tapping the `L`/`R` labels selects the active channel.
 * @property firstMeterMode Assignment of the upper horizontal meter slot.
 * @property secondMeterMode Assignment of the lower horizontal meter slot.
 * @property processedSource Whether the active capture fell back to a
 * processed audio source (not `UNPROCESSED`), whose AGC or noise suppression
 * may skew the measured level.
 */
@Immutable
data class NoiseMeterUiState(
    val microphonePermission: MicrophonePermissionStatus = MicrophonePermissionStatus.NotRequested,
    val isCapturing: Boolean = false,
    val hold: Boolean = false,
    val isStereo: Boolean = false,
    val selectedChannel: MeterChannel = MeterChannel.Left,
    val firstMeterMode: MeterSlotMode = MeterSlotMode.Stereo,
    val secondMeterMode: MeterSlotMode = MeterSlotMode.Spl,
    val processedSource: Boolean = false,
)

/**
 * Fast-changing measurement state updated on every published frame (~20 Hz).
 *
 * @property frameIndex Monotonic VM frame number, `-1` before the first frame.
 * @property timestampSeconds Measurement time of the frame, seconds.
 * @property left Levels of the left (or mono) channel.
 * @property right Levels of the right channel, or `null` in mono.
 * @property leftHistory History of the left channel in dBFS, oldest first.
 * @property rightHistory History of the right channel in dBFS, oldest first.
 * @property graphWindowSeconds Visible history window selected in settings.
 */
@Immutable
data class NoiseMeterFastState(
    val frameIndex: Long = -1L,
    val timestampSeconds: Double = 0.0,
    val left: NoiseChannelLevels = NoiseChannelLevels(),
    val right: NoiseChannelLevels? = null,
    val leftHistory: PersistentList<NoiseGraphPoint> = persistentListOf(),
    val rightHistory: PersistentList<NoiseGraphPoint> = persistentListOf(),
    val graphWindowSeconds: Int = 60,
) {
    /** Whether at least one frame has been published. */
    val hasFrame: Boolean
        get() = frameIndex >= 0L

    /**
     * Returns the levels of the requested channel, falling back to the left
     * channel in a mono session.
     *
     * @param channel Requested channel.
     */
    fun levelsFor(channel: MeterChannel): NoiseChannelLevels =
        if (channel == MeterChannel.Right) right ?: left else left

    /**
     * Returns the graph history of the requested channel.
     *
     * @param channel Requested channel.
     */
    fun historyFor(channel: MeterChannel): PersistentList<NoiseGraphPoint> =
        if (channel == MeterChannel.Right && right != null) rightHistory else leftHistory
}
