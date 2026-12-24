package org.lisdev.tunekit.features.spectrum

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
import org.lisdev.tunekit.core.audio.appAudioSession
import org.lisdev.tunekit.core.dsp.PeakHoldSnapshot
import org.lisdev.tunekit.core.dsp.PeakHoldTracker
import org.lisdev.tunekit.core.dsp.SPECTRUM_FLOOR_DB
import org.lisdev.tunekit.core.dsp.SpectrumAnalyzer
import org.lisdev.tunekit.core.dsp.SpectrumFrame
import org.lisdev.tunekit.core.dsp.quantizeDbfs
import org.lisdev.tunekit.core.dsp.waterfallCapacityRows
import org.lisdev.tunekit.core.settings.SpectrumSettings
import org.lisdev.tunekit.core.settings.SpectrumViewMode
import org.lisdev.tunekit.core.settings.TunerLoadResult
import org.lisdev.tunekit.core.settings.TunerSettings
import org.lisdev.tunekit.core.settings.createTunerStore
import org.lisdev.tunekit.core.telemetry.DebugTelemetry
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.time.TimeSource

/**
 * ViewModel of the spectrum analyzer screen.
 *
 * Owns the microphone capture pipeline and the streaming spectrum analysis:
 * capture runs only while the screen is active, the app is in the
 * foreground and the microphone permission is granted (all reported by
 * [AppAudioSession] and [setScreenActive]); leaving the screen or the
 * foreground stops the capture and returning resumes it automatically.
 *
 * Settings come from the shared [SpectrumSettingsGraph] repository and are
 * observed for changes: switching the view mode, frequency scale, FFT size
 * or peak-hold duration clears the cursor where required, and an FFT size
 * change also resets the held peaks and the waterfall history. Analysis
 * frames arrive on [analysisDispatcher]; the resulting state is split into
 * the slowly changing [uiState] and the per-frame [fastState] so that frame
 * updates never invalidate settings-only compositions.
 *
 * @param repository Shared spectrum settings repository.
 * @param captureFactory Factory of a fresh capture instance per attempt.
 * @param a4Loader Loads the A4 reference pitch from the tuner settings.
 * @param analysisDispatcher Dispatcher of the capture and analysis loop.
 * @param externalScope Scope for background work; tests inject a test scope
 * so the ViewModel never touches `Dispatchers.Main`.
 * @param timeSource Monotonic clock used for frame timestamps.
 * @param audioSession Shared audio session with permission and foreground.
 */
class SpectrumViewModel internal constructor(
    private val repository: SpectrumSettingsRepository,
    private val captureFactory: () -> SpectrumCapture,
    private val a4Loader: suspend () -> Float,
    private val analysisDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val externalScope: CoroutineScope? = null,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val audioSession: AppAudioSession = AppAudioSession(initialForeground = true),
) : ViewModel(), ScreenActivationAware {

    /**
     * Public no-argument constructor used by the platform ViewModel
     * factory; tests inject deterministic collaborators through the internal
     * constructor instead.
     */
    constructor() : this(
        repository = SpectrumSettingsGraph.repository,
        captureFactory = { AudioSpectrumCapture() },
        a4Loader = { loadTunerA4Reference() },
        externalScope = null,
        audioSession = appAudioSession,
    )

    /** Scope of the background work. */
    private val scope: CoroutineScope by lazy { externalScope ?: viewModelScope }

    /** Origin of the monotonic frame clock. */
    private val startMark = timeSource.markNow()

    /** Serializes analysis-state mutations between the analysis loop and UI commands. */
    private val analysisMutex = Mutex()

    /** Shared persistent spectrum settings. */
    val settings: StateFlow<SpectrumSettings> = repository.settings

    private val _uiState = MutableStateFlow(
        SpectrumUiState(microphonePermission = audioSession.permission.value),
    )

    /** Slowly changing UI state: cursor, hold toggle, permission, capture flag, A4. */
    val uiState: StateFlow<SpectrumUiState> = _uiState.asStateFlow()

    private val _fastState = MutableStateFlow(SpectrumFastState())

    /** Per-frame state: levels, peak, peak hold snapshot, map history, latency. */
    val fastState: StateFlow<SpectrumFastState> = _fastState.asStateFlow()

    /** Capture source of the current attempt; `null` when not capturing. */
    @Volatile
    private var activeSource: SpectrumCapture? = null

    /** Coroutine of the capture supervisor loop. */
    private var captureJob: Job? = null

    /** Whether capture is currently allowed by screen, foreground and permission. */
    @Volatile
    private var captureActive = false

    /** Whether the spectrum screen is displayed. */
    private var screenActive = false

    /** Settings snapshot used to detect changes from the shared repository. */
    private var previousSettings: SpectrumSettings = repository.settings.value

    /** Monotonic VM frame counter exposed in [SpectrumFastState.frameIndex]. */
    private var frameCounter: Long = 0L

    /** Held-peak tracker; guarded by [analysisMutex]. */
    private var peakHoldTracker: PeakHoldTracker = createPeakHoldTracker(previousSettings)

    /** Waterfall rows; guarded by [analysisMutex]. */
    private var mapRows: PersistentList<SpectrumMapRow> = persistentListOf()

    init {
        scope.launch { repository.load() }
        scope.launch { reloadA4() }
        scope.launch {
            audioSession.permission.collect { status ->
                _uiState.update { it.copy(microphonePermission = status) }
                DebugTelemetry.log("spectrum") { "permission status=$status" }
                updateCaptureGate()
            }
        }
        scope.launch {
            audioSession.foreground.collect {
                updateCaptureGate()
            }
        }
        scope.launch {
            repository.settings.collect { settings ->
                handleSettingsChange(settings)
            }
        }
    }

    /**
     * Reports whether the spectrum screen is displayed. Leaving the screen
     * stops the capture immediately; returning resumes it when the app is
     * in the foreground and the permission is granted.
     *
     * @param active Whether the spectrum screen is displayed.
     */
    override fun setScreenActive(active: Boolean) {
        screenActive = active
        updateCaptureGate()
        if (active) {
            scope.launch { reloadA4() }
        }
    }

    /**
     * Selects the display mode and persists it. Changing the mode clears
     * the active cursor.
     *
     * @param mode New display mode.
     */
    fun setViewMode(mode: SpectrumViewMode) {
        if (repository.settings.value.viewMode == mode) return
        clearCursor()
        repository.update { it.copy(viewMode = mode) }
    }

    /**
     * Sets the bottom of the dBFS scale, clamped to the supported range and
     * snapped to the step by [SpectrumSettings.withFloorDb], and persists
     * the change through the shared repository.
     *
     * @param floorDb Requested floor in dBFS.
     */
    fun setFloorDb(floorDb: Float) {
        repository.update { it.withFloorDb(floorDb) }
    }

    /**
     * Enables or disables peak-hold display and accumulation. Disabling and
     * re-enabling clear the held peaks so accumulation restarts from the
     * next frame.
     *
     * @param enabled Whether peak hold is on.
     */
    fun setHoldEnabled(enabled: Boolean) {
        if (_uiState.value.holdEnabled == enabled) return
        _uiState.update { it.copy(holdEnabled = enabled) }
        _fastState.update { it.copy(peakHold = null) }
        scope.launch {
            analysisMutex.withLock {
                peakHoldTracker.reset()
            }
        }
    }

    /** Clears all held peaks; accumulation continues from the next frame. */
    fun resetPeakHold() {
        _fastState.update { it.copy(peakHold = null) }
        scope.launch {
            analysisMutex.withLock {
                peakHoldTracker.reset()
            }
        }
    }

    /**
     * Handles a tap on the spectrum graph: places a vertical frequency
     * cursor, or clears it when the same point is tapped again. Ignored in
     * map-only mode.
     *
     * @param frequencyHz Frequency at the tap position in hertz.
     */
    fun onSpectrumTap(frequencyHz: Float) {
        if (repository.settings.value.viewMode == SpectrumViewMode.Map) return
        val frequency = clampCursorFrequency(frequencyHz)
        val current = _uiState.value.cursor
        val samePoint = current != null &&
            current.mapTimeSeconds == null &&
            abs(current.frequencyHz - frequency) <= CURSOR_FREQUENCY_EPSILON_HZ
        updateCursor(
            if (samePoint) null else SpectrumCursor(frequencyHz = frequency, mapTimeSeconds = null),
        )
    }

    /**
     * Handles a tap on the waterfall map: places a crosshair at the tapped
     * frequency and nearest row time, or clears it when the same point is
     * tapped again. Ignored in spectrum-only mode and when the map is still
     * empty.
     *
     * @param frequencyHz Frequency at the tap position in hertz.
     * @param timeSeconds Time at the tap position in seconds.
     */
    fun onMapTap(frequencyHz: Float, timeSeconds: Double) {
        if (repository.settings.value.viewMode == SpectrumViewMode.Spectrum) return
        val rowTime = nearestMapRowTime(_fastState.value.map.rows, timeSeconds) ?: return
        val frequency = clampCursorFrequency(frequencyHz)
        val current = _uiState.value.cursor
        val samePoint = current != null &&
            current.mapTimeSeconds != null &&
            abs(current.frequencyHz - frequency) <= CURSOR_FREQUENCY_EPSILON_HZ &&
            abs(current.mapTimeSeconds - rowTime) <= CURSOR_TIME_EPSILON_SECONDS
        updateCursor(
            if (samePoint) {
                null
            } else {
                SpectrumCursor(frequencyHz = frequency, mapTimeSeconds = rowTime)
            },
        )
    }

    /** Clears the active cursor and its readout. */
    fun clearCursor() {
        if (_uiState.value.cursor == null && _fastState.value.cursorReadout == null) return
        _uiState.update { it.copy(cursor = null) }
        _fastState.update { it.copy(cursorReadout = null) }
    }

    /**
     * Convenience entry point forwarding a permission status to the shared
     * audio session; the session collector updates the visible state and
     * starts or stops the capture gate accordingly.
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

    /** Reloads the A4 reference pitch from the tuner settings. */
    private suspend fun reloadA4() {
        val reference = try {
            a4Loader()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            TunerSettings.DEFAULT_A4
        }
        if (reference.isFinite() && reference > 0f) {
            _uiState.update { it.copy(a4ReferenceHz = reference) }
        }
    }

    /** Recomputes the capture gate from screen, foreground and permission. */
    private fun updateCaptureGate() {
        val active = screenActive &&
            audioSession.foreground.value &&
            audioSession.permission.value == MicrophonePermissionStatus.Granted
        if (captureActive == active) return
        captureActive = active
        DebugTelemetry.log("spectrum") { "capture_gate active=$active" }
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
        _uiState.update { it.copy(isCapturing = false) }
    }

    /** Starts a fresh capture loop on the analysis dispatcher. */
    private fun startCaptureLoop() {
        if (!captureActive) return
        captureJob?.cancel()
        captureJob = scope.launch(analysisDispatcher) {
            runCaptureSupervisor()
        }
    }

    /** Restarts capture after an analysis-affecting settings change. */
    private fun restartCapture() {
        if (!captureActive) return
        stopActiveCapture()
        startCaptureLoop()
    }

    /** Long-running retry loop of the capture pipeline. */
    private suspend fun runCaptureSupervisor() {
        while (captureActive) {
            try {
                runCaptureSession()
            } catch (e: CancellationException) {
                throw e
            } catch (e: MicrophonePermissionDeniedException) {
                DebugTelemetry.log("spectrum") { "capture_error permission_denied" }
                audioSession.updatePermission(MicrophonePermissionStatus.Denied)
            } catch (e: IllegalStateException) {
                DebugTelemetry.log("spectrum") { "capture_error device message=${e.message}" }
            }
            if (captureActive) {
                DebugTelemetry.log("spectrum") { "capture_retry_in_ms=$CAPTURE_RESTART_MS" }
                delay(CAPTURE_RESTART_MS)
            }
        }
    }

    /** Runs one capture session with an analyzer matching the current settings. */
    private suspend fun runCaptureSession() {
        val sessionSettings = repository.settings.value
        val fftSize = sessionSettings.fftSize
        val analyzer = SpectrumAnalyzer(
            fftSize = fftSize.samples,
            sampleRate = AudioFormatSpec.SAMPLE_RATE,
            hopSamples = sessionSettings.overlap.hopSamples(fftSize),
            averagingTauMs = sessionSettings.averaging.tauMs,
        )
        val capture = captureFactory()
        activeSource = capture
        _uiState.update { it.copy(isCapturing = true) }
        DebugTelemetry.log("spectrum") {
            "capture_start fft=${fftSize.samples} overlap=${sessionSettings.overlap.percent} " +
                "averagingMs=${sessionSettings.averaging.tauMs}"
        }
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
                val timestampNanos = startMark.elapsedNow().inWholeNanoseconds
                try {
                    analysisMutex.withLock {
                        val frames = analyzer.feed(chunk, timestampNanos = timestampNanos)
                        for (frame in frames) {
                            applyFrameLocked(frame)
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
            DebugTelemetry.log("spectrum") { "capture_stop" }
        }
    }

    /** Applies one analysis frame to the fast state, hold tracker and map. */
    private fun applyFrameLocked(frame: SpectrumFrame) {
        val settingsNow = repository.settings.value
        val ui = _uiState.value

        val holdSnapshot: PeakHoldSnapshot? = if (ui.holdEnabled) {
            peakHoldTracker.update(frame.levelsDb, frame.timestampSeconds)
            peakHoldTracker.snapshot(frame.timestampSeconds)
        } else {
            null
        }

        val capacityRows = waterfallCapacityRows(
            sampleRate = frame.latency.sampleRate,
            hopSamples = frame.latency.hopSamples,
            historySeconds = SPECTRUM_MAX_MAP_HISTORY_SECONDS,
        )
        val row = SpectrumMapRow(
            timestampSeconds = frame.timestampSeconds,
            levelsQ = quantizeRow(frame.levelsDb),
        )
        var rows = mapRows.adding(row)
        while (rows.size > capacityRows) {
            rows = rows.removingAt(0)
        }
        mapRows = rows

        val peak = frame.peak
        val peakLevel = peak?.levelDb ?: SPECTRUM_FLOOR_DB
        val status = if (peakLevel < SPECTRUM_SILENCE_THRESHOLD_DB) {
            SpectrumStatus.Silence
        } else {
            SpectrumStatus.Live
        }
        val cursorReadout = ui.cursor?.let { cursor ->
            computeCursorReadout(
                cursor = cursor,
                viewMode = settingsNow.viewMode,
                levelsDb = frame.levelsDb,
                fftSizeSamples = frame.latency.fftSamples,
                sampleRate = frame.latency.sampleRate,
                rows = rows,
            )
        }

        _fastState.value = SpectrumFastState(
            frameIndex = frameCounter++,
            levelsDb = frame.levelsDb,
            peak = peak,
            peakFrequencyHz = peak?.frequencyHz ?: 0f,
            peakLevelDb = peakLevel,
            status = status,
            peakHold = holdSnapshot,
            timestampSeconds = frame.timestampSeconds,
            intervalSeconds = frame.intervalSeconds,
            latency = frame.latency,
            map = SpectrumMapState(rows = rows),
            cursorReadout = cursorReadout,
            fftSizeSamples = frame.latency.fftSamples,
            sampleRateHz = frame.latency.sampleRate,
        )
        DebugTelemetry.log("spectrum") {
            "fft=${frame.latency.fftSamples} overlap=${settingsNow.overlap.percent} " +
                "peakHz=${peak?.frequencyHz ?: 0f} peakDb=$peakLevel status=$status " +
                "sampleDelay=${frame.latency.sampleDelaySamples} " +
                "fftMs=${frame.latency.fftMs} hopMs=${frame.latency.hopMs} " +
                "avgMs=${frame.latency.averagingMs} latencyMs=${frame.latency.latencyMs}"
        }
    }

    /** Quantizes the frame levels for compact waterfall storage. */
    private fun quantizeRow(levelsDb: FloatArray): ByteArray =
        ByteArray(levelsDb.size) { bin -> quantizeDbfs(levelsDb[bin]).toByte() }

    /** Reacts to persistent settings changes from the shared repository. */
    private suspend fun handleSettingsChange(newSettings: SpectrumSettings) {
        val old = previousSettings
        if (newSettings == old) return
        previousSettings = newSettings

        val fftChanged = old.fftSize != newSettings.fftSize
        val scaleChanged = old.scale != newSettings.scale
        val viewModeChanged = old.viewMode != newSettings.viewMode
        val peakHoldChanged = old.peakHold != newSettings.peakHold
        val overlapChanged = old.overlap != newSettings.overlap
        val analysisChanged = fftChanged || overlapChanged || old.averaging != newSettings.averaging

        if (fftChanged || scaleChanged || viewModeChanged) {
            clearCursor()
        }

        if (fftChanged || peakHoldChanged || overlapChanged) {
            analysisMutex.withLock {
                val capacityRows = waterfallCapacityRows(
                    sampleRate = AudioFormatSpec.SAMPLE_RATE,
                    hopSamples = newSettings.overlap.hopSamples(newSettings.fftSize),
                    historySeconds = SPECTRUM_MAX_MAP_HISTORY_SECONDS,
                )
                if (fftChanged) {
                    mapRows = persistentListOf()
                    peakHoldTracker = createPeakHoldTracker(newSettings)
                    _fastState.value = SpectrumFastState()
                } else {
                    if (peakHoldChanged) {
                        peakHoldTracker = createPeakHoldTracker(newSettings)
                        _fastState.update { it.copy(peakHold = null) }
                    }
                    if (mapRows.size > capacityRows) {
                        var trimmed = mapRows
                        while (trimmed.size > capacityRows) {
                            trimmed = trimmed.removingAt(0)
                        }
                        mapRows = trimmed
                        _fastState.update { it.copy(map = it.map.copy(rows = trimmed)) }
                    }
                }
            }
        }

        if (analysisChanged && captureActive) {
            restartCapture()
        }
    }

    /** Replaces the cursor and immediately recomputes its live readout. */
    private fun updateCursor(cursor: SpectrumCursor?) {
        _uiState.update { it.copy(cursor = cursor) }
        val fast = _fastState.value
        val readout = if (cursor == null) {
            null
        } else {
            computeCursorReadout(
                cursor = cursor,
                viewMode = repository.settings.value.viewMode,
                levelsDb = fast.levelsDb,
                fftSizeSamples = fast.fftSizeSamples,
                sampleRate = fast.sampleRateHz,
                rows = fast.map.rows,
            )
        }
        _fastState.update { it.copy(cursorReadout = readout) }
    }

    /** Builds a peak-hold tracker matching the FFT geometry and hold time. */
    private fun createPeakHoldTracker(settings: SpectrumSettings): PeakHoldTracker =
        PeakHoldTracker(
            binCount = settings.fftSize.samples / 2 + 1,
            holdSeconds = settings.peakHold.seconds?.toFloat(),
        )

    private companion object {
        /** Pause before retrying a failed capture session, milliseconds. */
        const val CAPTURE_RESTART_MS = 500L
    }
}

/**
 * Loads the A4 reference pitch from the persisted tuner settings; falls back
 * to the default concert pitch when the store is empty, broken or fails.
 *
 * @return A4 reference frequency in hertz.
 */
internal suspend fun loadTunerA4Reference(): Float {
    val result = try {
        createTunerStore().load()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        return TunerSettings.DEFAULT_A4
    }
    return when (result) {
        is TunerLoadResult.Loaded -> result.state.settings.a4Reference
        TunerLoadResult.Empty,
        TunerLoadResult.Error,
        -> TunerSettings.DEFAULT_A4
    }
}
