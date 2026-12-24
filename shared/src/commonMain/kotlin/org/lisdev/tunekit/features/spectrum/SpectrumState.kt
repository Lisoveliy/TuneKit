package org.lisdev.tunekit.features.spectrum

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf
import org.lisdev.tunekit.core.audio.MicrophonePermissionStatus
import org.lisdev.tunekit.core.dsp.LatencyBreakdown
import org.lisdev.tunekit.core.dsp.PeakHoldSnapshot
import org.lisdev.tunekit.core.dsp.SPECTRUM_FLOOR_DB
import org.lisdev.tunekit.core.dsp.SpectrumPeak
import org.lisdev.tunekit.core.settings.TunerSettings

/** Peak level in dBFS below which the analyzer reports silence. */
internal const val SPECTRUM_SILENCE_THRESHOLD_DB: Float = -80f

/** Maximum map history duration kept in memory, seconds. */
internal const val SPECTRUM_MAX_MAP_HISTORY_SECONDS: Float = 30f

/** Signal status shown in the values block of the spectrum screen. */
enum class SpectrumStatus {
    /** Main peak is at or above the silence threshold. */
    Live,

    /** Main peak is below the silence threshold. */
    Silence,
}

/**
 * Active cursor selection of the spectrum screen.
 *
 * @property frequencyHz Cursor frequency in hertz.
 * @property mapTimeSeconds Timestamp of the selected waterfall row, or
 * `null` when the cursor was placed on the graph and carries no map point.
 */
@Immutable
data class SpectrumCursor(
    val frequencyHz: Float,
    val mapTimeSeconds: Double? = null,
)

/**
 * Live readout of the active cursor, updated on every analysis frame.
 *
 * @property frameLevelDb Level interpolated across neighboring bins of the
 * current frame at the cursor frequency; `null` in map-only mode or before
 * any frame arrives.
 * @property mapLevelDb Level of the selected waterfall row at the cursor
 * frequency; `null` when no map point is selected.
 * @property mapRowAgeSeconds Age of the selected waterfall row relative to
 * the newest row, seconds; `null` when no map point is selected.
 */
@Immutable
data class SpectrumCursorReadout(
    val frameLevelDb: Float? = null,
    val mapLevelDb: Float? = null,
    val mapRowAgeSeconds: Float? = null,
)

/**
 * Result of a finished recording session shown as a short confirmation.
 *
 * @property files Saved file locations (human-readable paths or URIs).
 * @property failed Whether at least one requested file could not be saved.
 */
@Immutable
data class SpectrumRecordingResult(
    val files: List<String> = emptyList(),
    val failed: Boolean = false,
)

/**
 * Slowly changing UI state of the spectrum screen.
 *
 * @property holdEnabled Whether peak hold is displayed and accumulated.
 * @property spectrumFrozen Whether the spectrum graph is frozen at its
 * current frame; the waterfall map keeps updating.
 * @property frozenSpectrum Frozen frame snapshot captured for the Hold state,
 * or `null` when Hold is off or no frame has arrived yet.
 * @property cursor Active cursor selection or `null`.
 * @property microphonePermission Microphone permission reported by the
 * shared audio session.
 * @property isCapturing Whether the microphone capture pipeline is running.
 * @property a4ReferenceHz A4 reference pitch from the tuner settings, used
 * for the nearest note of the main peak.
 * @property isRecording Whether a recording session is active.
 * @property isFinalizing Whether the last stopped recording is still being
 * finalized and saved; a new recording cannot start until it completes.
 * @property recordingElapsedSeconds Elapsed recording time in whole
 * seconds for the `MM:SS` timer.
 * @property recordingResult Confirmation of the last finished recording,
 * or `null` when no confirmation is pending.
 */
@Immutable
data class SpectrumUiState(
    val holdEnabled: Boolean = true,
    val spectrumFrozen: Boolean = false,
    val frozenSpectrum: FrozenSpectrumSnapshot? = null,
    val cursor: SpectrumCursor? = null,
    val microphonePermission: MicrophonePermissionStatus = MicrophonePermissionStatus.NotRequested,
    val isCapturing: Boolean = false,
    val a4ReferenceHz: Float = TunerSettings.DEFAULT_A4,
    val isRecording: Boolean = false,
    val isFinalizing: Boolean = false,
    val recordingElapsedSeconds: Int = 0,
    val recordingResult: SpectrumRecordingResult? = null,
)

/**
 * One quantized row of the waterfall history.
 *
 * @property timestampSeconds Monotonic frame timestamp in seconds.
 * @property levelsQ Serialized levels in `0..255`, quantized over the
 * internal -120..0 dBFS range.
 */
@Immutable
data class SpectrumMapRow(
    val timestampSeconds: Double,
    val levelsQ: ByteArray,
)

/**
 * Immutable waterfall history snapshot exposed to the UI.
 *
 * @property rows Rows ordered from oldest to newest.
 */
@Immutable
data class SpectrumMapState(
    val rows: PersistentList<SpectrumMapRow> = persistentListOf(),
) {
    /** Timestamp of the newest row, or `null` when the history is empty. */
    val newestTimeSeconds: Double?
        get() = rows.lastOrNull()?.timestampSeconds

    /** Timestamp of the oldest row, or `null` when the history is empty. */
    val oldestTimeSeconds: Double?
        get() = rows.firstOrNull()?.timestampSeconds
}

/**
 * Fast-changing spectrum state updated on every analysis frame.
 *
 * @property frameIndex Monotonic VM frame number, starting at zero for the
 * first emitted frame.
 * @property levelsDb Averaged levels of the current frame in dBFS.
 * @property peak Interpolated main peak of the current frame.
 * @property peakFrequencyHz Main peak frequency in hertz.
 * @property peakLevelDb Main peak level in dBFS.
 * @property status Live/Silence status derived from the peak level.
 * @property peakHold Snapshot of held peaks for smooth decay rendering, or
 * `null` when peak hold is disabled or reset.
 * @property timestampSeconds Frame timestamp in seconds on the VM clock.
 * @property intervalSeconds Actual interval since the previous frame.
 * @property latency Digital latency breakdown of the frame.
 * @property map Current waterfall history snapshot.
 * @property cursorReadout Live cursor readout or `null`.
 * @property fftSizeSamples FFT size of the frame, `0` before the first frame.
 * @property sampleRateHz Sample rate of the frame, `0` before the first frame.
 */
@Immutable
data class SpectrumFastState(
    val frameIndex: Long = -1L,
    val levelsDb: FloatArray = FloatArray(0),
    val peak: SpectrumPeak? = null,
    val peakFrequencyHz: Float = 0f,
    val peakLevelDb: Float = SPECTRUM_FLOOR_DB,
    val status: SpectrumStatus = SpectrumStatus.Silence,
    val peakHold: PeakHoldSnapshot? = null,
    val timestampSeconds: Double = 0.0,
    val intervalSeconds: Float = 0f,
    val latency: LatencyBreakdown? = null,
    val map: SpectrumMapState = SpectrumMapState(),
    val cursorReadout: SpectrumCursorReadout? = null,
    val fftSizeSamples: Int = 0,
    val sampleRateHz: Int = 0,
) {
    /** Whether at least one spectrum frame has been received. */
    val hasFrame: Boolean
        get() = frameIndex >= 0L
}
