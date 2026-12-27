package org.lisdev.tunekit.features.noisemeter

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.lisdev.tunekit.core.app.ScreenActivationAware
import org.lisdev.tunekit.core.audio.AppAudioSession
import org.lisdev.tunekit.core.audio.AudioFormatSpec
import org.lisdev.tunekit.core.audio.MicrophonePermissionDeniedException
import org.lisdev.tunekit.core.audio.MicrophonePermissionStatus
import org.lisdev.tunekit.core.audio.StereoAudioChunk
import org.lisdev.tunekit.core.audio.appAudioSession
import org.lisdev.tunekit.core.dsp.SoundLevelMeter
import org.lisdev.tunekit.core.dsp.TimeWeighting
import org.lisdev.tunekit.core.dsp.calibrationOffsetDb
import org.lisdev.tunekit.core.settings.NoiseMeterSettings
import org.lisdev.tunekit.core.telemetry.DebugTelemetry
import kotlin.concurrent.Volatile

/** Phase of the calibration screen workflow. */
enum class CalibrationPhase {
    /** No measurement running and no result shown. */
    Idle,

    /** Collecting the 3-second reference measurement. */
    Measuring,

    /** Stable measurement finished; [CalibrationUiState.result] is ready to apply. */
    Success,

    /** Reference level was not stable enough (spread over 1 dB) or no signal. */
    Unstable,

    /** Computed calibration offset is outside the supported range. */
    OutOfRange,
}

/**
 * Calculated calibration result waiting for the user's confirmation.
 *
 * @property offsetDb Computed calibration offset `K = reference − measured`,
 * rounded to 0.1 dB.
 * @property referenceDb Reference level used for the measurement, dB SPL.
 */
@Immutable
data class CalibrationResult(val offsetDb: Float, val referenceDb: Float)

/**
 * UI state of the calibration screen.
 *
 * @property microphonePermission Microphone permission reported by the shared
 * audio session.
 * @property isCapturing Whether the calibration capture pipeline is running.
 * @property phase Current stage of the calibration workflow.
 * @property liveDbfs Live level of the calibration input in dBFS.
 * @property liveSpl Live level in dB SPL with the current calibration offset.
 * @property progress Progress of the 3-second measurement window in `0..1`.
 * @property result Calculated calibration result after a successful
 * measurement, otherwise `null`.
 * @property referenceDb Reference level selected for the active or last
 * measurement, dB SPL.
 */
@Immutable
data class CalibrationUiState(
    val microphonePermission: MicrophonePermissionStatus = MicrophonePermissionStatus.NotRequested,
    val isCapturing: Boolean = false,
    val phase: CalibrationPhase = CalibrationPhase.Idle,
    val liveDbfs: Float? = null,
    val liveSpl: Float? = null,
    val progress: Float = 0f,
    val result: CalibrationResult? = null,
    val referenceDb: Float = NoiseMeterSettings.DEFAULT_CALIBRATION_REFERENCE_DB,
)

/**
 * ViewModel of the full-screen calibration overlay opened from
 * `Settings → Noise`.
 *
 * The overlay lives outside the noise meter tab, so it owns its own capture
 * session (stereo with mono fallback, using the current frequency weighting
 * from the shared settings) and releases the microphone when closed or when
 * the app leaves the foreground. A measurement spans exactly the configured
 * 3-second window: the energy average gives the dBFS level used to compute
 * `K = L_ref − L_dBFS`, while the spread of the Fast-weighted level over the
 * window must stay within 1.0 dB or the result is rejected as unstable. The
 * overlay uses the left (or only mono) channel.
 *
 * @param repository Shared sound level meter settings repository.
 * @param captureFactory Factory of a fresh capture instance per attempt.
 * @param analysisDispatcher Dispatcher of the capture and analysis loop.
 * @param externalScope Scope for background work; tests inject a test scope.
 * @param audioSession Shared audio session with permission and foreground.
 */
class NoiseMeterCalibrationViewModel internal constructor(
    private val repository: NoiseMeterSettingsRepository,
    private val captureFactory: () -> NoiseCapture,
    private val analysisDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val externalScope: CoroutineScope? = null,
    private val audioSession: AppAudioSession = AppAudioSession(initialForeground = true),
) : ViewModel(),
    ScreenActivationAware {

    /**
     * Public no-argument constructor used by the platform ViewModel factory;
     * tests inject deterministic collaborators through the internal constructor.
     */
    constructor() : this(
        repository = NoiseMeterSettingsGraph.repository,
        captureFactory = {
            AudioNoiseCapture(NoiseMeterSettingsGraph.repository.settings.value.audioSource)
        },
        externalScope = null,
        audioSession = appAudioSession,
    )

    /** Scope of the background work. */
    private val scope: CoroutineScope by lazy { externalScope ?: viewModelScope }

    /** Serializes engine and measurement mutations. */
    private val analysisMutex = Mutex()

    /** Shared persistent sound level meter settings. */
    val settings: StateFlow<NoiseMeterSettings> = repository.settings

    private val _uiState = MutableStateFlow(
        CalibrationUiState(microphonePermission = audioSession.permission.value),
    )

    /** Current calibration screen state. */
    val uiState: StateFlow<CalibrationUiState> = _uiState.asStateFlow()

    /** Capture source of the current attempt; `null` when not capturing. */
    @Volatile
    private var activeSource: NoiseCapture? = null

    /** Coroutine of the capture supervisor loop. */
    private var captureJob: Job? = null

    /** Whether capture is currently allowed by screen, foreground and permission. */
    @Volatile
    private var captureActive = false

    /** Whether the calibration overlay is displayed. */
    private var screenActive = false

    /** Engine of the current capture session; guarded by [analysisMutex]. */
    private var engine: SoundLevelMeter? = null

    /** Whether a measurement window is being collected; guarded by [analysisMutex]. */
    private var measuring = false

    /** Frames processed in the active measurement window; guarded by [analysisMutex]. */
    private var measurementFrames: Long = 0L

    /** Frames processed since the last live-state publish; guarded by [analysisMutex]. */
    private var framesSincePublish: Long = 0L

    /** Minimum and maximum Fast level samples during the measurement window. */
    private var stabilityMinDbfs: Float = Float.POSITIVE_INFINITY
    private var stabilityMaxDbfs: Float = Float.NEGATIVE_INFINITY
    private var stabilityValid: Boolean = true

    init {
        scope.launch { repository.load() }
        scope.launch {
            audioSession.permission.collect { status ->
                _uiState.update { it.copy(microphonePermission = status) }
                DebugTelemetry.log("noisemeter") { "calibration_permission status=$status" }
                updateCaptureGate()
            }
        }
        scope.launch {
            audioSession.foreground.collect {
                updateCaptureGate()
            }
        }
    }

    /**
     * Reports whether the calibration overlay is displayed. Entering starts a
     * fresh capture session and clears the previous result; leaving stops the
     * capture and releases the microphone.
     *
     * @param active Whether the overlay is displayed.
     */
    override fun setScreenActive(active: Boolean) {
        if (screenActive == active) return
        screenActive = active
        if (active) {
            _uiState.update {
                it.copy(
                    phase = CalibrationPhase.Idle,
                    liveDbfs = null,
                    liveSpl = null,
                    progress = 0f,
                    result = null,
                )
            }
        } else {
            scope.launch {
                analysisMutex.withLock {
                    measuring = false
                    engine = null
                    _uiState.update {
                        it.copy(
                            phase = CalibrationPhase.Idle,
                            liveDbfs = null,
                            liveSpl = null,
                            progress = 0f,
                            result = null,
                        )
                    }
                }
            }
        }
        updateCaptureGate()
    }

    /**
     * Starts a 3-second calibration measurement with the given reference
     * level. Does nothing when the reference is outside the supported range
     * or capture is not active.
     *
     * @param referenceDb Reference sound pressure level, dB SPL.
     */
    fun startMeasurement(referenceDb: Float) {
        if (!referenceDb.isFinite() || referenceDb !in NoiseMeterSettings.REFERENCE_RANGE) return
        if (!captureActive) return
        val reference = NoiseMeterSettings.sanitizeReference(referenceDb)
        scope.launch {
            analysisMutex.withLock {
                if (!captureActive) return@withLock
                engine?.resetStatistics()
                measuring = true
                measurementFrames = 0L
                stabilityMinDbfs = Float.POSITIVE_INFINITY
                stabilityMaxDbfs = Float.NEGATIVE_INFINITY
                stabilityValid = true
                _uiState.update {
                    it.copy(
                        phase = CalibrationPhase.Measuring,
                        progress = 0f,
                        result = null,
                        referenceDb = reference,
                    )
                }
                DebugTelemetry.log("noisemeter") { "calibration_start ref=$reference" }
            }
        }
    }

    /** Cancels an active measurement and clears its result. */
    fun cancelMeasurement() {
        scope.launch {
            analysisMutex.withLock {
                measuring = false
                measurementFrames = 0L
                _uiState.update {
                    it.copy(
                        phase = CalibrationPhase.Idle,
                        progress = 0f,
                        result = null,
                    )
                }
                DebugTelemetry.log("noisemeter") { "calibration_cancel" }
            }
        }
    }

    /** Dismisses a finished result without applying it. */
    fun dismissResult() {
        if (_uiState.value.phase == CalibrationPhase.Measuring) return
        _uiState.update {
            it.copy(
                phase = CalibrationPhase.Idle,
                progress = 0f,
                result = null,
            )
        }
    }

    /**
     * Applies the calculated calibration result: stores the offset, marks the
     * meter as calibrated, remembers the reference level and flushes the
     * settings immediately.
     */
    fun applyResult() {
        val state = _uiState.value
        val result = state.result ?: return
        if (state.phase != CalibrationPhase.Success) return
        val offset = NoiseMeterSettings.sanitizeOffset(result.offsetDb)
        repository.update {
            it.withCalibrationOffsetDb(offset)
                .withLastCalibrationReferenceDb(result.referenceDb)
                .copy(calibrated = true)
        }
        repository.flush()
        DebugTelemetry.log("noisemeter") {
            "calibration_applied k=$offset ref=${result.referenceDb} manual=false"
        }
        _uiState.update {
            it.copy(
                phase = CalibrationPhase.Idle,
                progress = 0f,
                result = null,
            )
        }
    }

    /**
     * Applies a manually entered calibration offset directly.
     *
     * @param offsetDb Offset `K` in dB within the supported range.
     * @return `true` when the offset was valid and applied.
     */
    fun applyManualOffset(offsetDb: Float): Boolean {
        if (!offsetDb.isFinite() || offsetDb !in NoiseMeterSettings.OFFSET_RANGE) return false
        val sanitized = NoiseMeterSettings.sanitizeOffset(offsetDb)
        repository.update {
            it.withCalibrationOffsetDb(sanitized).copy(calibrated = true)
        }
        repository.flush()
        DebugTelemetry.log("noisemeter") { "calibration_applied k=$sanitized manual=true" }
        _uiState.update {
            it.copy(
                phase = CalibrationPhase.Idle,
                progress = 0f,
                result = null,
            )
        }
        return true
    }

    /**
     * Convenience entry point forwarding a permission status to the shared
     * audio session.
     *
     * @param status New microphone permission status.
     */
    fun setMicrophonePermission(status: MicrophonePermissionStatus) {
        audioSession.updatePermission(status)
    }

    override fun onCleared() {
        captureActive = false
        stopActiveCapture()
        repository.flush()
        super.onCleared()
    }

    /** Recomputes the capture gate from screen, foreground and permission. */
    private fun updateCaptureGate() {
        val active = screenActive &&
            audioSession.foreground.value &&
            audioSession.permission.value == MicrophonePermissionStatus.Granted
        if (captureActive == active) return
        captureActive = active
        DebugTelemetry.log("noisemeter") { "calibration_capture_gate active=$active" }
        if (active) {
            startCaptureLoop()
        } else {
            stopActiveCapture()
        }
    }

    /** Cancels the current capture loop and releases its source. */
    private fun stopActiveCapture() {
        captureJob?.cancel()
        captureJob = null
        val source = activeSource
        activeSource = null
        source?.stop()
        val wasMeasuring = _uiState.value.phase == CalibrationPhase.Measuring
        _uiState.update { state ->
            if (state.phase == CalibrationPhase.Measuring) {
                state.copy(
                    isCapturing = false,
                    phase = CalibrationPhase.Idle,
                    progress = 0f,
                    result = null,
                    liveDbfs = null,
                    liveSpl = null,
                )
            } else {
                state.copy(
                    isCapturing = false,
                    liveDbfs = null,
                    liveSpl = null,
                )
            }
        }
        if (wasMeasuring) {
            DebugTelemetry.log("noisemeter") { "calibration_cancel reason=capture_stopped" }
        }
        scope.launch {
            analysisMutex.withLock {
                measuring = false
                measurementFrames = 0L
                framesSincePublish = 0L
            }
        }
    }

    /** Starts a fresh capture loop on the analysis dispatcher. */
    private fun startCaptureLoop() {
        if (!captureActive) return
        captureJob?.cancel()
        captureJob = scope.launch(analysisDispatcher) {
            runCaptureSupervisor()
        }
    }

    /** Long-running retry loop of the calibration capture pipeline. */
    private suspend fun runCaptureSupervisor() {
        while (captureActive) {
            try {
                runCaptureSession()
            } catch (e: CancellationException) {
                throw e
            } catch (e: MicrophonePermissionDeniedException) {
                DebugTelemetry.log("noisemeter") { "calibration_error permission_denied" }
                audioSession.updatePermission(MicrophonePermissionStatus.Denied)
            } catch (e: IllegalStateException) {
                DebugTelemetry.log("noisemeter") { "calibration_error device message=${e.message}" }
            }
            if (captureActive) {
                delay(CAPTURE_RESTART_MS)
            }
        }
    }

    /** Runs one calibration capture session. */
    private suspend fun runCaptureSession() {
        analysisMutex.withLock {
            engine = null
            measuring = false
            measurementFrames = 0L
            framesSincePublish = 0L
            _uiState.update { state ->
                if (state.phase == CalibrationPhase.Measuring) {
                    state.copy(
                        phase = CalibrationPhase.Idle,
                        progress = 0f,
                        result = null,
                        liveDbfs = null,
                        liveSpl = null,
                    )
                } else {
                    state
                }
            }
        }
        val capture = captureFactory()
        activeSource = capture
        _uiState.update { it.copy(isCapturing = true) }
        DebugTelemetry.log("noisemeter") { "calibration_capture_start" }
        try {
            if (!captureActive) {
                capture.stop()
                return
            }
            capture.start().collect { chunk ->
                if (!captureActive) {
                    capture.stop()
                    return@collect
                }
                try {
                    analysisMutex.withLock {
                        processChunkLocked(chunk)
                    }
                } finally {
                    capture.recycle(chunk)
                }
            }
        } finally {
            if (activeSource === capture) {
                activeSource = null
                _uiState.update { it.copy(isCapturing = false) }
            }
            DebugTelemetry.log("noisemeter") { "calibration_capture_stop" }
        }
    }

    /** Processes one captured chunk and updates live/measurement state. */
    private fun processChunkLocked(chunk: StereoAudioChunk) {
        val frames = chunk.frameCount
        if (frames <= 0) return
        if (NoiseMeterCaptureStatus.update(chunk.processedSource)) {
            DebugTelemetry.log("noisemeter") {
                "processed_source=${chunk.processedSource} source=calibration"
            }
        }
        val targetChannels = if (chunk.right != null) 2 else 1
        var activeEngine = engine
        if (activeEngine == null || activeEngine.channelCount != targetChannels) {
            val current = repository.settings.value
            activeEngine = SoundLevelMeter(
                weighting = current.weighting,
                timeWeighting = TimeWeighting.Fast,
                channelCount = targetChannels,
                calibrationOffsetDb = current.calibrationOffsetDb,
            )
            engine = activeEngine
        }
        val result = activeEngine.process(chunk.left, chunk.right, frames)
        framesSincePublish += frames.toLong()
        if (measuring) {
            measurementFrames += frames.toLong()
            val level = result.left.currentDbfs
            if (level == null) {
                stabilityValid = false
            } else {
                if (level < stabilityMinDbfs) stabilityMinDbfs = level
                if (level > stabilityMaxDbfs) stabilityMaxDbfs = level
            }
            if (measurementFrames >= CALIBRATION_WINDOW_FRAMES) {
                finishMeasurementLocked(activeEngine, result)
            }
        }
        if (framesSincePublish >= PUBLISH_INTERVAL_FRAMES) {
            framesSincePublish -= PUBLISH_INTERVAL_FRAMES
            val state = _uiState.value
            val progress = if (measuring) {
                (measurementFrames.toFloat() / CALIBRATION_WINDOW_FRAMES).coerceIn(0f, 1f)
            } else {
                state.progress
            }
            _uiState.update {
                it.copy(
                    liveDbfs = result.left.currentDbfs,
                    liveSpl = result.left.currentSpl,
                    progress = progress,
                )
            }
        }
    }

    /** Validates stability and computes the calibration offset at the end of the window. */
    private fun finishMeasurementLocked(
        activeEngine: SoundLevelMeter,
        result: org.lisdev.tunekit.core.dsp.SoundLevelFrame,
    ) {
        measuring = false
        val state = _uiState.value
        val reference = state.referenceDb
        val spread = if (stabilityValid) stabilityMaxDbfs - stabilityMinDbfs else Float.POSITIVE_INFINITY
        val leqSpl = result.left.leqSpl
        val nextPhase: CalibrationPhase
        val computed: CalibrationResult?
        if (!stabilityValid || !spread.isFinite() || spread > MAX_STABILITY_SPREAD_DB || leqSpl == null) {
            nextPhase = CalibrationPhase.Unstable
            computed = null
        } else {
            val measuredDbfs = leqSpl - activeEngine.calibrationOffsetDb
            val rawOffset = calibrationOffsetDb(reference, measuredDbfs)
            if (!rawOffset.isFinite() || rawOffset !in NoiseMeterSettings.OFFSET_RANGE) {
                nextPhase = CalibrationPhase.OutOfRange
                computed = null
            } else {
                nextPhase = CalibrationPhase.Success
                computed = CalibrationResult(
                    offsetDb = NoiseMeterSettings.sanitizeOffset(rawOffset),
                    referenceDb = reference,
                )
            }
        }
        _uiState.update {
            it.copy(
                phase = nextPhase,
                progress = 1f,
                result = computed,
                liveDbfs = result.left.currentDbfs,
                liveSpl = result.left.currentSpl,
            )
        }
        DebugTelemetry.log("noisemeter") {
            "calibration_finish phase=$nextPhase spread=$spread ref=$reference " +
                "leqSpl=$leqSpl result=${computed?.offsetDb}"
        }
    }

    private companion object {
        /** Pause before retrying a failed capture session, milliseconds. */
        const val CAPTURE_RESTART_MS = 500L

        /** Samples between live-state publications: 50 ms at 44.1 kHz. */
        const val PUBLISH_INTERVAL_FRAMES = 2_205L

        /** Length of the calibration measurement window: 3.0 s at 44.1 kHz. */
        const val CALIBRATION_WINDOW_FRAMES = AudioFormatSpec.SAMPLE_RATE * 3L

        /** Maximum allowed peak-to-peak spread of the Fast level during calibration, dB. */
        const val MAX_STABILITY_SPREAD_DB = 1.0f
    }
}
