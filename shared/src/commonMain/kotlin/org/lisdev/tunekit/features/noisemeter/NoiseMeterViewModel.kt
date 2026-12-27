package org.lisdev.tunekit.features.noisemeter

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf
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
import org.lisdev.tunekit.core.dsp.ChannelLevels
import org.lisdev.tunekit.core.dsp.FrequencyWeighting
import org.lisdev.tunekit.core.dsp.SoundLevelMeter
import org.lisdev.tunekit.core.dsp.TimeWeighting
import org.lisdev.tunekit.core.settings.NoiseMeterSettings
import org.lisdev.tunekit.core.telemetry.DebugTelemetry
import kotlin.concurrent.Volatile

/**
 * ViewModel of the sound level meter screen.
 *
 * Owns the microphone capture pipeline (stereo when available, mono
 * fallback), the [SoundLevelMeter] engine and the per-channel level history.
 * Capture runs only while the screen is active, the app is in the
 * foreground and the microphone permission is granted (reported by
 * [AppAudioSession] and [setScreenActive]); leaving the screen or the
 * foreground stops the capture and returning resumes it automatically with a
 * fresh measurement session.
 *
 * Settings come from the shared [NoiseMeterSettingsGraph] repository and are
 * observed for changes: a frequency weighting change resets the engine,
 * statistics and history; a time weighting change resets extrema and history
 * while keeping Leq and peak; a calibration offset change shifts all displayed
 * levels without touching the stored dBFS history (only while a capture
 * session is active — a stopped session drops its engine and never republishes
 * stale levels); the graph window is read by the screen from the shared
 * settings. Frames are published at ~20 Hz and split into the slowly changing
 * [uiState] and the per-frame [fastState].
 *
 * @param repository Shared sound level meter settings repository.
 * @param captureFactory Factory of a fresh capture instance per attempt.
 * @param analysisDispatcher Dispatcher of the capture and analysis loop.
 * @param externalScope Scope for background work; tests inject a test scope
 * so the ViewModel never touches `Dispatchers.Main`.
 * @param audioSession Shared audio session with permission and foreground.
 */
class NoiseMeterViewModel internal constructor(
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

    /** Serializes engine/statistics mutations between the analysis loop and UI commands. */
    private val analysisMutex = Mutex()

    /** Shared persistent sound level meter settings. */
    val settings: StateFlow<NoiseMeterSettings> = repository.settings

    private val _uiState = MutableStateFlow(
        NoiseMeterUiState(microphonePermission = audioSession.permission.value),
    )

    /** Slowly changing UI state: permission, capture, hold, stereo, meter mode. */
    val uiState: StateFlow<NoiseMeterUiState> = _uiState.asStateFlow()

    private val _fastState = MutableStateFlow(NoiseMeterFastState())

    /** Per-frame state: levels and histories. */
    val fastState: StateFlow<NoiseMeterFastState> = _fastState.asStateFlow()

    /** Capture source of the current attempt; `null` when not capturing. */
    @Volatile
    private var activeSource: NoiseCapture? = null

    /** Coroutine of the capture supervisor loop. */
    private var captureJob: Job? = null

    /** Whether capture is currently allowed by screen, foreground and permission. */
    @Volatile
    private var captureActive = false

    /** Whether the noise meter screen is displayed. */
    private var screenActive = false

    /** Settings snapshot used to detect changes from the shared repository. */
    private var previousSettings: NoiseMeterSettings = repository.settings.value

    /**
     * Channel selected for stereo streams; mono streams always show
     * [MeterChannel.Left] without overwriting this stereo preference.
     */
    private var stereoChannel: MeterChannel = MeterChannel.Sum

    /** Active meter engine; guarded by [analysisMutex]. */
    private var engine: SoundLevelMeter? = null

    /** Measurement time in processed frames since the session/weighting reset; guarded by [analysisMutex]. */
    private var measurementFrames: Long = 0L

    /** Frames processed since the last published frame; guarded by [analysisMutex]. */
    private var framesSincePublish: Long = 0L

    /** Monotonic published frame counter; guarded by [analysisMutex]. */
    private var frameCounter: Long = 0L

    /** History of the left channel in dBFS; guarded by [analysisMutex]. */
    private var leftHistory: PersistentList<NoiseGraphPoint> = persistentListOf()

    /** History of the right channel in dBFS; guarded by [analysisMutex]. */
    private var rightHistory: PersistentList<NoiseGraphPoint> = persistentListOf()

    /** History of the mixed sum channel in dBFS; guarded by [analysisMutex]. */
    private var sumHistory: PersistentList<NoiseGraphPoint> = persistentListOf()

    /** Max sample peak (dBFS) of the left channel since the last publish; guarded by [analysisMutex]. */
    private var pendingPeakLeftDbfs: Float? = null

    /** Max sample peak (dBFS) of the right channel since the last publish; guarded by [analysisMutex]. */
    private var pendingPeakRightDbfs: Float? = null

    /** Max sample peak (dBFS) of the sum channel since the last publish; guarded by [analysisMutex]. */
    private var pendingPeakSumDbfs: Float? = null

    init {
        scope.launch { repository.load() }
        scope.launch {
            audioSession.permission.collect { status ->
                _uiState.update { it.copy(microphonePermission = status) }
                DebugTelemetry.log("noisemeter") { "permission status=$status" }
                updateCaptureGate()
            }
        }
        scope.launch {
            audioSession.foreground.collect {
                updateCaptureGate()
            }
        }
        scope.launch {
            repository.settings.collect { incoming ->
                handleSettingsChange(incoming)
            }
        }
    }

    /**
     * Reports whether the noise meter screen is displayed. Leaving the screen
     * stops the capture immediately; returning resumes it when the app is in
     * the foreground and the permission is granted.
     *
     * @param active Whether the noise meter screen is displayed.
     */
    override fun setScreenActive(active: Boolean) {
        screenActive = active
        updateCaptureGate()
    }

    /**
     * Selects the frequency weighting A/C/Z and persists it. The settings
     * collector resets the engine, statistics and history.
     *
     * @param weighting New frequency weighting.
     */
    fun setWeighting(weighting: FrequencyWeighting) {
        if (repository.settings.value.weighting == weighting) return
        repository.update { it.copy(weighting = weighting) }
    }

    /**
     * Selects the time weighting Fast/Slow/Impulse and persists it. The
     * settings collector resets extrema and history while keeping Leq and peak.
     *
     * @param timeWeighting New time weighting.
     */
    fun setTimeWeighting(timeWeighting: TimeWeighting) {
        if (repository.settings.value.timeWeighting == timeWeighting) return
        repository.update { it.copy(timeWeighting = timeWeighting) }
    }

    /**
     * Pauses or resumes measurement. While held, incoming chunks are
     * discarded without touching the engine, so the displayed levels,
     * statistics, graph and time axis freeze; capture itself stays open.
     *
     * @param hold Whether measurement should be paused.
     */
    fun setHold(hold: Boolean) {
        if (_uiState.value.hold == hold) return
        _uiState.update { it.copy(hold = hold) }
        DebugTelemetry.log("noisemeter") { "hold=$hold" }
    }

    /**
     * Clears Leq, Max, Min, Peak, clipping and the graph history and restarts
     * integration; the current live level keeps updating. Releases Hold.
     */
    fun reset() {
        _uiState.update { it.copy(hold = false) }
        DebugTelemetry.log("noisemeter") { "reset" }
        scope.launch {
            analysisMutex.withLock {
                leftHistory = persistentListOf()
                rightHistory = persistentListOf()
                sumHistory = persistentListOf()
                pendingPeakLeftDbfs = null
                pendingPeakRightDbfs = null
                pendingPeakSumDbfs = null
                val activeEngine = engine
                activeEngine?.resetStatistics()
                val snapshot = activeEngine?.snapshot()
                _fastState.update { state ->
                    state.copy(
                        left = snapshot?.left?.toUi() ?: NoiseChannelLevels(),
                        right = snapshot?.right?.toUi(),
                        sum = snapshot?.sum?.toUi(),
                        leftHistory = persistentListOf(),
                        rightHistory = persistentListOf(),
                        sumHistory = persistentListOf(),
                    )
                }
            }
        }
    }

    /**
     * Selects the active measurement channel shown by the value, statistics
     * and graph. Ignored in mono or when the channel is already selected.
     *
     * @param channel Channel to select.
     */
    fun selectMeterChannel(channel: MeterChannel) {
        val state = _uiState.value
        if (!state.isStereo || state.selectedChannel == channel) return
        stereoChannel = channel
        _uiState.update { it.copy(selectedChannel = channel) }
        DebugTelemetry.log("noisemeter") { "channel=$channel" }
    }

    /**
     * Switches the display mode of the pair of horizontal dB meters.
     *
     * @param mode New meter pair display mode.
     */
    fun setMeterDisplayMode(mode: MeterDisplayMode) {
        if (_uiState.value.meterDisplayMode == mode) return
        _uiState.update { it.copy(meterDisplayMode = mode) }
        DebugTelemetry.log("noisemeter") { "meter_mode=$mode" }
    }

    /**
     * Sets the visible history window of the level graph, clamped to the
     * supported slider range and persisted through the shared repository.
     *
     * @param seconds Requested graph window in seconds.
     */
    fun setGraphWindowSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(
            NoiseMeterSettings.GRAPH_WINDOW_MIN_SECONDS,
            NoiseMeterSettings.GRAPH_WINDOW_MAX_SECONDS,
        )
        if (repository.settings.value.graphWindowSeconds == clamped) return
        repository.update { it.withGraphWindowSeconds(clamped) }
    }

    /**
     * Sets the bottom of the level graph's dB SPL scale, clamped and snapped
     * to the slider step and persisted through the shared repository.
     *
     * @param floorDb Requested graph scale floor in dB SPL.
     */
    fun setGraphFloorDb(floorDb: Float) {
        val target = repository.settings.value.withGraphFloorDb(floorDb).graphFloorDb
        if (repository.settings.value.graphFloorDb == target) return
        repository.update { it.withGraphFloorDb(target) }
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
        DebugTelemetry.log("noisemeter") { "capture_gate active=$active" }
        if (active) {
            startCaptureLoop()
        } else {
            stopActiveCapture()
        }
    }

    /** Cancels the current capture loop and releases its capture source. */
    private fun stopActiveCapture() {
        captureJob?.cancel()
        captureJob = null
        val source = activeSource
        activeSource = null
        source?.stop()
        _uiState.update {
            it.copy(
                isCapturing = false,
                hold = false,
                isStereo = false,
            )
        }
        _fastState.value = NoiseMeterFastState()
        // Drop the engine and accumulated history of the stopped session once
        // any in-flight chunk finishes, so later settings updates cannot
        // publish stale levels and the next session starts from a clean engine.
        scope.launch {
            analysisMutex.withLock {
                resetMeasurementStateLocked()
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

    /** Long-running retry loop of the capture pipeline. */
    private suspend fun runCaptureSupervisor() {
        while (captureActive) {
            try {
                runCaptureSession()
            } catch (e: CancellationException) {
                throw e
            } catch (e: MicrophonePermissionDeniedException) {
                DebugTelemetry.log("noisemeter") { "capture_error permission_denied" }
                audioSession.updatePermission(MicrophonePermissionStatus.Denied)
            } catch (e: IllegalStateException) {
                DebugTelemetry.log("noisemeter") { "capture_error device message=${e.message}" }
            }
            if (captureActive) {
                DebugTelemetry.log("noisemeter") { "capture_retry_in_ms=$CAPTURE_RESTART_MS" }
                delay(CAPTURE_RESTART_MS)
            }
        }
    }

    /** Runs one capture session with a fresh engine and measurement state. */
    private suspend fun runCaptureSession() {
        analysisMutex.withLock {
            resetMeasurementStateLocked()
        }
        val capture = captureFactory()
        activeSource = capture
        _uiState.update { it.copy(isCapturing = true) }
        DebugTelemetry.log("noisemeter") { "capture_start" }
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
                    if (!_uiState.value.hold) {
                        analysisMutex.withLock {
                            processChunkLocked(chunk)
                        }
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
            DebugTelemetry.log("noisemeter") { "capture_stop" }
        }
    }

    /** Processes one captured chunk into the engine and publishes a frame when due. */
    private fun processChunkLocked(chunk: StereoAudioChunk) {
        val stereo = chunk.right != null
        val currentState = _uiState.value
        val targetChannel = if (stereo) stereoChannel else MeterChannel.Left
        if (currentState.isStereo != stereo || currentState.selectedChannel != targetChannel) {
            _uiState.update {
                it.copy(
                    isStereo = stereo,
                    selectedChannel = targetChannel,
                )
            }
            DebugTelemetry.log("noisemeter") { "stereo=$stereo channel=$targetChannel" }
        }
        if (NoiseMeterCaptureStatus.update(chunk.processedSource)) {
            DebugTelemetry.log("noisemeter") {
                "processed_source=${chunk.processedSource}"
            }
        }
        val targetChannels = if (stereo) 2 else 1
        var activeEngine = engine
        if (activeEngine == null || activeEngine.channelCount != targetChannels) {
            val current = repository.settings.value
            activeEngine = SoundLevelMeter(
                weighting = current.weighting,
                timeWeighting = current.timeWeighting,
                channelCount = targetChannels,
                calibrationOffsetDb = current.calibrationOffsetDb,
            )
            engine = activeEngine
        }
        val frames = chunk.frameCount
        if (frames <= 0) return
        val result = activeEngine.process(chunk.left, chunk.right, frames)
        result.left.framePeakDbfs?.let { peak ->
            val current = pendingPeakLeftDbfs
            if (current == null || peak > current) pendingPeakLeftDbfs = peak
        }
        result.right?.framePeakDbfs?.let { peak ->
            val current = pendingPeakRightDbfs
            if (current == null || peak > current) pendingPeakRightDbfs = peak
        }
        result.sum?.framePeakDbfs?.let { peak ->
            val current = pendingPeakSumDbfs
            if (current == null || peak > current) pendingPeakSumDbfs = peak
        }
        measurementFrames += frames.toLong()
        framesSincePublish += frames.toLong()
        if (framesSincePublish >= PUBLISH_INTERVAL_FRAMES) {
            framesSincePublish -= PUBLISH_INTERVAL_FRAMES
            publishFrameLocked(result)
        }
    }

    /** Converts an engine snapshot to fast UI state and appends history points. */
    private fun publishFrameLocked(result: org.lisdev.tunekit.core.dsp.SoundLevelFrame) {
        val timestamp = measurementFrames.toDouble() / AudioFormatSpec.SAMPLE_RATE
        val leftLevels = result.left.toUi()
        val rightLevels = result.right?.toUi()
        val sumLevels = result.sum?.toUi()
        val leftPeak = pendingPeakLeftDbfs
        val rightPeak = pendingPeakRightDbfs
        val sumPeak = pendingPeakSumDbfs
        pendingPeakLeftDbfs = null
        pendingPeakRightDbfs = null
        pendingPeakSumDbfs = null
        result.left.currentDbfs?.let { level ->
            leftHistory = appendHistory(leftHistory, NoiseGraphPoint(timestamp, level, peakDbfs = leftPeak))
        }
        result.right?.currentDbfs?.let { level ->
            rightHistory = appendHistory(rightHistory, NoiseGraphPoint(timestamp, level, peakDbfs = rightPeak))
        }
        result.sum?.currentDbfs?.let { level ->
            sumHistory = appendHistory(sumHistory, NoiseGraphPoint(timestamp, level, peakDbfs = sumPeak))
        }
        val currentSettings = repository.settings.value
        _fastState.value = NoiseMeterFastState(
            frameIndex = frameCounter++,
            timestampSeconds = timestamp,
            left = leftLevels,
            right = rightLevels,
            sum = sumLevels,
            leftHistory = leftHistory,
            rightHistory = rightHistory,
            sumHistory = sumHistory,
        )
        val selected = when (_uiState.value.selectedChannel) {
            MeterChannel.Sum -> sumLevels ?: leftLevels
            MeterChannel.Right -> rightLevels ?: leftLevels
            MeterChannel.Left -> leftLevels
        }
        DebugTelemetry.log("noisemeter") {
            "weighting=${currentSettings.weighting} time=${currentSettings.timeWeighting} " +
                "k=${currentSettings.calibrationOffsetDb} calibrated=${currentSettings.calibrated} " +
                "curDb=${selected.currentDbfs} curSpl=${selected.currentSpl} leq=${selected.leqSpl} " +
                "max=${selected.maxSpl} min=${selected.minSpl} peak=${selected.peakSpl} " +
                "clip=${selected.clipped} stereo=${rightLevels != null}"
        }
    }

    /** Appends one point to a history list and trims it to the maximum window. */
    private fun appendHistory(
        history: PersistentList<NoiseGraphPoint>,
        point: NoiseGraphPoint,
    ): PersistentList<NoiseGraphPoint> {
        var next = history.adding(point)
        val oldestAllowed = point.timestampSeconds - MAX_HISTORY_SECONDS
        while (next.isNotEmpty() && next.first().timestampSeconds < oldestAllowed) {
            next = next.removingAt(0)
        }
        while (next.size > MAX_HISTORY_POINTS) {
            next = next.removingAt(0)
        }
        return next
    }

    /** Reacts to persistent settings changes from the shared repository. */
    private suspend fun handleSettingsChange(incoming: NoiseMeterSettings) {
        val old = previousSettings
        if (incoming == old) return
        previousSettings = incoming
        val weightingChanged = old.weighting != incoming.weighting
        val timeChanged = old.timeWeighting != incoming.timeWeighting
        val offsetChanged = old.calibrationOffsetDb != incoming.calibrationOffsetDb
        val sourceChanged = old.audioSource != incoming.audioSource

        analysisMutex.withLock {
            if (weightingChanged) {
                resetMeasurementStateLocked()
                return@withLock
            }
            // No live engine while capture is stopped: the engine of the
            // previous session must not leak stale levels back into fastState
            // (e.g. after calibration in Settings); the next session creates a
            // fresh engine from the current repository settings anyway.
            if (!captureActive) return@withLock
            val activeEngine = engine
            if (timeChanged) {
                activeEngine?.setTimeWeighting(incoming.timeWeighting)
                leftHistory = persistentListOf()
                rightHistory = persistentListOf()
                sumHistory = persistentListOf()
                pendingPeakLeftDbfs = null
                pendingPeakRightDbfs = null
                pendingPeakSumDbfs = null
                val snapshot = activeEngine?.snapshot()
                _fastState.update { state ->
                    state.copy(
                        left = snapshot?.left?.toUi() ?: NoiseChannelLevels(),
                        right = snapshot?.right?.toUi(),
                        sum = snapshot?.sum?.toUi(),
                        leftHistory = persistentListOf(),
                        rightHistory = persistentListOf(),
                        sumHistory = persistentListOf(),
                    )
                }
            }
            if (offsetChanged) {
                activeEngine?.setCalibrationOffsetDb(incoming.calibrationOffsetDb)
                val snapshot = activeEngine?.snapshot()
                if (snapshot != null) {
                    _fastState.update { state ->
                        state.copy(
                            left = snapshot.left.toUi(),
                            right = snapshot.right?.toUi(),
                            sum = snapshot.sum?.toUi(),
                        )
                    }
                }
            }
        }
        if (sourceChanged && captureActive) {
            // Reopen the microphone with the newly selected audio source; the
            // next session reads the preference from the shared repository.
            DebugTelemetry.log("noisemeter") { "audio_source=${incoming.audioSource}" }
            stopActiveCapture()
            startCaptureLoop()
        }
    }

    /** Clears engine, clock, counters, history and fast state; must hold [analysisMutex]. */
    private fun resetMeasurementStateLocked() {
        engine = null
        measurementFrames = 0L
        framesSincePublish = 0L
        frameCounter = 0L
        leftHistory = persistentListOf()
        rightHistory = persistentListOf()
        sumHistory = persistentListOf()
        pendingPeakLeftDbfs = null
        pendingPeakRightDbfs = null
        pendingPeakSumDbfs = null
        _fastState.value = NoiseMeterFastState()
    }

    private companion object {
        /** Pause before retrying a failed capture session, milliseconds. */
        const val CAPTURE_RESTART_MS = 500L

        /** Samples between published measurement frames: 50 ms at 44.1 kHz. */
        const val PUBLISH_INTERVAL_FRAMES = 2_205L

        /** Maximum history window kept in memory, seconds. */
        const val MAX_HISTORY_SECONDS = 120.0

        /** Maximum points kept per channel (120 s at 20 Hz plus slack). */
        const val MAX_HISTORY_POINTS = 2_460
    }
}

/** Converts engine channel levels to the immutable UI model. */
private fun ChannelLevels.toUi(): NoiseChannelLevels = NoiseChannelLevels(
    currentDbfs = currentDbfs,
    currentSpl = currentSpl,
    leqSpl = leqSpl,
    maxSpl = maxSpl,
    minSpl = minSpl,
    peakSpl = peakSpl,
    clipped = clipped,
)
