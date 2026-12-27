package org.lisdev.tunekit.features.noisemeter

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf
import org.lisdev.tunekit.core.audio.MicrophonePermissionStatus

/** Measuring channel selected for the value, statistics, graph and meter units. */
enum class MeterChannel {
    /** Mixed `(L + R) / 2` channel of a stereo stream (default in stereo). */
    Sum,

    /** Left channel, or the only channel of a mono stream. */
    Left,

    /** Right channel of a stereo stream. */
    Right,
}

/** Display mode of the pair of horizontal dB meters under the current value. */
enum class MeterDisplayMode {
    /** Two indicators show the left and right channels in dB SPL. */
    LeftRight,

    /** Two indicators show the selected channel in dB SPL and dBFS. */
    SplDbfs,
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
 * @property clipped Whether the raw input is clipped or clipped within the
 * last second; the state clears automatically after one second without
 * clipped samples and is also cleared by Reset.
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
 * @property peakDbfs Sample peak level within the frame in dBFS
 * (sine-referenced with the +3.01 dB crest factor), or `null` when the frame
 * had no samples; catches short spikes and clips smoothed away by time
 * weighting.
 */
@Immutable
data class NoiseGraphPoint(val timestampSeconds: Double, val levelDbfs: Float, val peakDbfs: Float? = null)

/**
 * Slowly changing UI state of the noise meter screen.
 *
 * @property microphonePermission Microphone permission reported by the
 * shared audio session.
 * @property isCapturing Whether the microphone capture pipeline is running.
 * @property hold Whether measurement is paused and the displayed value,
 * statistics and graph are frozen.
 * @property isStereo Whether the active capture stream has two channels.
 * @property selectedChannel Channel shown by the value, statistics, graph
 * and the `dB SPL`/`dBFS` meter mode: [MeterChannel.Sum] (mixed L+R, default
 * in stereo), [MeterChannel.Left] or [MeterChannel.Right]; in mono it always
 * stays [MeterChannel.Left]. In the `L/R` meter mode a row of underlined
 * `Sum`/`L`/`R` tabs selects the active channel.
 * @property meterDisplayMode Display mode of the pair of horizontal dB
 * meters: left/right channels in dB SPL or dB SPL/dBFS of the selected
 * channel.
 */
@Immutable
data class NoiseMeterUiState(
    val microphonePermission: MicrophonePermissionStatus = MicrophonePermissionStatus.NotRequested,
    val isCapturing: Boolean = false,
    val hold: Boolean = false,
    val isStereo: Boolean = false,
    val selectedChannel: MeterChannel = MeterChannel.Sum,
    val meterDisplayMode: MeterDisplayMode = MeterDisplayMode.LeftRight,
)

/**
 * Fast-changing measurement state updated on every published frame (~20 Hz).
 *
 * @property frameIndex Monotonic VM frame number, `-1` before the first frame.
 * @property timestampSeconds Measurement time of the frame, seconds.
 * @property left Levels of the left (or mono) channel.
 * @property right Levels of the right channel, or `null` in mono.
 * @property sum Levels of the mixed `(L + R) / 2` channel, or `null` in mono.
 * @property leftHistory History of the left channel in dBFS, oldest first.
 * @property rightHistory History of the right channel in dBFS, oldest first.
 * @property sumHistory History of the mixed sum channel in dBFS, oldest first.
 */
@Immutable
data class NoiseMeterFastState(
    val frameIndex: Long = -1L,
    val timestampSeconds: Double = 0.0,
    val left: NoiseChannelLevels = NoiseChannelLevels(),
    val right: NoiseChannelLevels? = null,
    val sum: NoiseChannelLevels? = null,
    val leftHistory: PersistentList<NoiseGraphPoint> = persistentListOf(),
    val rightHistory: PersistentList<NoiseGraphPoint> = persistentListOf(),
    val sumHistory: PersistentList<NoiseGraphPoint> = persistentListOf(),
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
    fun levelsFor(channel: MeterChannel): NoiseChannelLevels = when (channel) {
        MeterChannel.Sum -> sum ?: left
        MeterChannel.Left -> left
        MeterChannel.Right -> right ?: left
    }

    /**
     * Returns the graph history of the requested channel, falling back to the
     * left history in a mono session.
     *
     * @param channel Requested channel.
     */
    fun historyFor(channel: MeterChannel): PersistentList<NoiseGraphPoint> = when (channel) {
        MeterChannel.Sum -> if (sum != null) sumHistory else leftHistory
        MeterChannel.Left -> leftHistory
        MeterChannel.Right -> if (right != null) rightHistory else leftHistory
    }
}
