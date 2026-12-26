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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.lisdev.tunekit.core.app.ScreenActivationAware
import org.lisdev.tunekit.core.audio.AppAudioSession
import org.lisdev.tunekit.core.audio.AudioFormatSpec
import org.lisdev.tunekit.core.audio.MicrophonePermissionDeniedException
import org.lisdev.tunekit.core.audio.MicrophonePermissionStatus
import org.lisdev.tunekit.core.audio.appAudioSession
import org.lisdev.tunekit.core.dsp.PeakHoldSnapshot
import org.lisdev.tunekit.core.dsp.SPECTRUM_FLOOR_DB
import org.lisdev.tunekit.core.dsp.SmoothPeakHoldTracker
import org.lisdev.tunekit.core.dsp.SpectrumAnalyzer
import org.lisdev.tunekit.core.dsp.SpectrumFrame
import org.lisdev.tunekit.core.dsp.quantizeDbfs
import org.lisdev.tunekit.core.dsp.waterfallCapacityRows
import org.lisdev.tunekit.core.settings.A4Reference
import org.lisdev.tunekit.core.settings.AppSettingsGraph
import org.lisdev.tunekit.core.settings.SpectrumRecordFormat
import org.lisdev.tunekit.core.settings.SpectrumSettings
import org.lisdev.tunekit.core.settings.SpectrumViewMode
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
 * @param a4Source Live stream of the shared A4 reference pitch; the shared
 * application settings repository emits every change immediately, without
 * waiting for the debounced DataStore write.
 * @param analysisDispatcher Dispatcher of the capture and analysis loop.
 * @param externalScope Scope for background work; tests inject a test scope
 * so the ViewModel never touches `Dispatchers.Main`.
 * @param timeSource Monotonic clock used for frame timestamps.
 * @param audioSession Shared audio session with permission and foreground.
 * @param recordingBackend Platform backend that publishes WAV and PNG files.
 * @param recordingDispatcher Dispatcher of the post-recording finalization
 * and background PNG rendering.
 * @param requestLegacyStoragePermission Invokes the platform storage
 * permission request when needed on Android API 24–28.
 */
class SpectrumViewModel internal constructor(
    private val repository: SpectrumSettingsRepository,
    private val captureFactory: () -> SpectrumCapture,
    private val a4Source: Flow<Float> = flowOf(A4Reference.DEFAULT_HZ),
    private val analysisDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val externalScope: CoroutineScope? = null,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val audioSession: AppAudioSession = AppAudioSession(initialForeground = true),
    private val recordingBackend: SpectrumRecordingBackend = createSpectrumRecordingBackend(),
    private val recordingDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val requestLegacyStoragePermission: () -> Unit = {
        requestLegacyStoragePermissionIfNeeded()
    },
) : ViewModel(),
    ScreenActivationAware {

    /**
     * Public no-argument constructor used by the platform ViewModel
     * factory; tests inject deterministic collaborators through the internal
     * constructor instead.
     */
    constructor() : this(
        repository = SpectrumSettingsGraph.repository,
        captureFactory = {
            val settings = SpectrumSettingsGraph.repository.settings.value
            AudioSpectrumCapture(
                preferredSource = settings.audioSource,
                channel = settings.audioChannel,
            )
        },
        a4Source = AppSettingsGraph.observeA4Reference(),
        externalScope = null,
        audioSession = appAudioSession,
    )

    /** Scope of the background work. */
    private val scope: CoroutineScope by lazy { externalScope ?: viewModelScope }

    /**
     * Scope of the recording finalization. Independent of [scope], so the
     * WAV/PNG finalization completes even when the ViewModel is cleared and
     * its viewModelScope is already cancelled.
     */
    private val finalizeScope: CoroutineScope = CoroutineScope(SupervisorJob() + recordingDispatcher)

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
    private var peakHoldTracker: SmoothPeakHoldTracker = createPeakHoldTracker(previousSettings)

    /**
     * Pending clear of [peakHoldTracker] requested by the UI. Consumed under
     * [analysisMutex] either by the next analysis frame or by the reset
     * coroutine, so no frame can reintroduce stale peaks after the clear.
     */
    @Volatile
    private var pendingHoldReset = false

    /** Waterfall rows; guarded by [analysisMutex]. */
    private var mapRows: PersistentList<SpectrumMapRow> = persistentListOf()

    /** Active recording session, or `null` when not recording. */
    @Volatile
    private var recording: ActiveRecording? = null

    /** Whether a recording session currently accepts samples and frames. */
    @Volatile
    private var recordingActive = false

    /** Ticker updating the recording timer in the slow UI state. */
    private var recordingTickerJob: Job? = null

    init {
        scope.launch { repository.load() }
        scope.launch {
            try {
                a4Source.collect { reference ->
                    if (reference.isFinite() && reference > 0f) {
                        _uiState.update { it.copy(a4ReferenceHz = reference) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep the last valid A4 reference if the source fails.
            }
        }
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
        if (recordingActive) return
        repository.update { it.withFloorDb(floorDb) }
    }

    /**
     * Sets the visible map history in seconds, clamped to the supported
     * slider range and persisted through the shared repository. Ignored
     * while a recording locks the spectrum controls.
     *
     * @param seconds Requested map history in seconds.
     */
    fun setMapHistorySeconds(seconds: Int) {
        if (recordingActive) return
        repository.update { it.withMapHistorySeconds(seconds) }
    }

    /**
     * Starts a recording session in the format selected in the settings.
     *
     * Recording requires the microphone permission and an active capture
     * pipeline; the analysis parameters (FFT, overlap, averaging, scale and
     * floor) are locked at their current values for the whole recording. On
     * Android API 24–28 the legacy storage permission is requested
     * asynchronously; files that cannot be published to the shared
     * collections fall back to the app-specific directory.
     */
    fun startRecording() {
        if (recordingActive || _uiState.value.isFinalizing) return
        if (audioSession.permission.value != MicrophonePermissionStatus.Granted) return
        if (!captureActive) return
        val currentSettings = repository.settings.value
        val format = currentSettings.recordFormat
        val session = try {
            recordingBackend.openSession(format)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DebugTelemetry.log("spectrum") { "recording_error open=${e.message}" }
            null
        }
        if (session == null) {
            DebugTelemetry.log("spectrum") { "recording_error open_failed format=$format" }
            _uiState.update { it.copy(recordingResult = SpectrumRecordingResult(failed = true)) }
            return
        }
        val includeWav = format == SpectrumRecordFormat.Wav ||
            format == SpectrumRecordFormat.WavAndPng
        val includePng = format == SpectrumRecordFormat.Png ||
            format == SpectrumRecordFormat.WavAndPng
        val mapBuffer = if (includePng) {
            try {
                recordingBackend.openMapBuffer(currentSettings.fftSize.samples)
            } catch (e: CancellationException) {
                runCatching { session.cancel() }
                throw e
            } catch (e: Exception) {
                DebugTelemetry.log("spectrum") { "recording_error map_open=${e.message}" }
                runCatching { session.cancel() }
                _uiState.update { it.copy(recordingResult = SpectrumRecordingResult(failed = true)) }
                return
            }
        } else {
            null
        }
        val active = ActiveRecording(
            session = session,
            format = format,
            settings = currentSettings,
            includeWav = includeWav,
            includePng = includePng,
            startElapsedSeconds = currentElapsedSeconds(),
            mapBuffer = mapBuffer,
        )
        recording = active
        recordingActive = true
        _uiState.update {
            it.copy(
                isRecording = true,
                recordingElapsedSeconds = 0,
                recordingResult = null,
            )
        }
        startRecordingTicker()
        requestLegacyStoragePermission()
        DebugTelemetry.log("spectrum") {
            "recording_start format=$format fft=${currentSettings.fftSize.samples} " +
                "overlap=${currentSettings.overlap.percent} averagingMs=${currentSettings.averaging.tauMs} " +
                "scale=${currentSettings.scale} floorDb=${currentSettings.floorDb}"
        }
    }

    /**
     * Stops the active recording session and finalizes its files in the
     * background. Called by the Stop button and automatically when the
     * screen leaves the composition, the app goes to the background or the
     * microphone permission is revoked. Idempotent.
     */
    fun stopRecording() {
        if (!recordingActive && recording == null) return
        recordingActive = false
        recordingTickerJob?.cancel()
        recordingTickerJob = null
        val active = recording
        recording = null
        if (active == null) {
            _uiState.update {
                it.copy(isRecording = false, isFinalizing = false, recordingElapsedSeconds = 0)
            }
            return
        }
        active.endElapsedSeconds = currentElapsedSeconds()
        _uiState.update {
            it.copy(
                isRecording = false,
                isFinalizing = true,
                recordingElapsedSeconds = 0,
            )
        }
        DebugTelemetry.log("spectrum") { "recording_stop_requested" }
        finalizeScope.launch { finalizeRecording(active) }
    }

    /** Dismisses the recording confirmation dialog after it was shown. */
    fun dismissRecordingResult() {
        _uiState.update { it.copy(recordingResult = null) }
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
        requestPeakHoldReset()
    }

    /**
     * Freezes or unfreezes the spectrum graph at its current display frame.
     * The waterfall map, capture pipeline and analysis frames keep updating.
     *
     * @param frozen Whether the spectrum graph is frozen.
     */
    fun setSpectrumFrozen(frozen: Boolean) {
        if (_uiState.value.spectrumFrozen == frozen) return
        if (!frozen) {
            _uiState.update { it.copy(spectrumFrozen = false, frozenSpectrum = null) }
        } else {
            val fast = _fastState.value
            val snapshot = if (fast.hasFrame) {
                val holdElapsed = (currentElapsedSeconds() - fast.timestampSeconds)
                    .coerceAtLeast(0.0)
                frozenSpectrumFromFrame(fast, holdElapsed)
            } else {
                null
            }
            _uiState.update { it.copy(spectrumFrozen = true, frozenSpectrum = snapshot) }
        }
        DebugTelemetry.log("spectrum") { "spectrum_freeze frozen=$frozen" }
    }

    /**
     * Clears all held peaks and the active cursor; accumulation continues
     * from the next frame.
     */
    fun resetPeakHold() {
        clearCursor()
        requestPeakHoldReset()
    }

    /**
     * Requests clearing of all held peaks. The visible state is cleared
     * immediately, including the peak-hold curve of a frozen graph snapshot;
     * the tracker itself is reset under [analysisMutex] so an in-flight
     * frame can never publish stale peaks after the reset.
     */
    private fun requestPeakHoldReset() {
        pendingHoldReset = true
        _fastState.update { it.copy(peakHold = null) }
        clearFrozenPeakHold()
        scope.launch {
            analysisMutex.withLock {
                if (pendingHoldReset) {
                    peakHoldTracker.reset()
                    pendingHoldReset = false
                    _fastState.update { it.copy(peakHold = null) }
                }
            }
        }
    }

    /** Consumes a pending peak-hold reset while already holding [analysisMutex]. */
    private fun applyPendingHoldResetLocked() {
        if (!pendingHoldReset) return
        peakHoldTracker.reset()
        pendingHoldReset = false
        _fastState.update { it.copy(peakHold = null) }
    }

    /** Removes the peak-hold curve from the frozen graph snapshot, if any. */
    private fun clearFrozenPeakHold() {
        _uiState.update { state ->
            val frozen = state.frozenSpectrum ?: return@update state
            if (frozen.peakHold == null) {
                state
            } else {
                state.copy(
                    frozenSpectrum = FrozenSpectrumSnapshot(
                        levelsDb = frozen.levelsDb,
                        peakFrequencyHz = frozen.peakFrequencyHz,
                        peakLevelDb = frozen.peakLevelDb,
                        peakHold = null,
                        holdElapsedSeconds = frozen.holdElapsedSeconds,
                    ),
                )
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
     * Moves an existing spectrum cursor horizontally across the graph.
     * Unlike [onSpectrumTap] this never creates, places or toggles the
     * cursor: it is a no-op when no cursor is active, so the cursor position
     * is only set by a tap. In Both mode an existing map point keeps its
     * selected row time.
     *
     * @param frequencyHz New absolute frequency in hertz, computed by the
     * graph from the relative drag offset.
     */
    fun onSpectrumDrag(frequencyHz: Float) {
        if (repository.settings.value.viewMode == SpectrumViewMode.Map) return
        val current = _uiState.value.cursor ?: return
        updateCursor(
            SpectrumCursor(
                frequencyHz = clampCursorFrequency(frequencyHz),
                mapTimeSeconds = current.mapTimeSeconds,
            ),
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

    /**
     * Moves an existing cursor while the user drags across the waterfall.
     * Never creates or places a cursor; a map-less graph cursor keeps its
     * `null` row time, while a map cursor snaps the selected time to the
     * nearest stored row.
     *
     * @param frequencyHz New absolute frequency in hertz.
     * @param timeSeconds New absolute time in seconds, or `null` to keep
     * the cursor without a map row point.
     */
    fun onMapDrag(frequencyHz: Float, timeSeconds: Double?) {
        if (repository.settings.value.viewMode == SpectrumViewMode.Spectrum) return
        val current = _uiState.value.cursor ?: return
        val frequency = clampCursorFrequency(frequencyHz)
        val currentRowTime = current.mapTimeSeconds
        val rowTime = if (currentRowTime != null && timeSeconds != null) {
            nearestMapRowTime(_fastState.value.map.rows, timeSeconds) ?: currentRowTime
        } else {
            currentRowTime
        }
        updateCursor(
            SpectrumCursor(
                frequencyHz = frequency,
                mapTimeSeconds = rowTime,
            ),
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
        stopRecording()
        captureActive = false
        stopActiveCapture()
        repository.flush()
        super.onCleared()
    }

    /** Monotonic clock value in seconds on the ViewModel frame clock. */
    private fun currentElapsedSeconds(): Double = startMark.elapsedNow().inWholeNanoseconds / NANOS_PER_SECOND

    /** Launches the coroutine that refreshes the recording timer. */
    private fun startRecordingTicker() {
        recordingTickerJob?.cancel()
        recordingTickerJob = scope.launch {
            while (recordingActive) {
                val active = recording
                val elapsed = if (active != null) {
                    (currentElapsedSeconds() - active.startElapsedSeconds).coerceAtLeast(0.0)
                } else {
                    0.0
                }
                _uiState.update { state ->
                    if (state.isRecording) {
                        state.copy(recordingElapsedSeconds = elapsed.toInt())
                    } else {
                        state
                    }
                }
                delay(RECORDING_TICK_MS)
            }
        }
    }

    /**
     * Finalizes WAV, renders the PNG map in the background and publishes
     * the recording confirmation.
     */
    private suspend fun finalizeRecording(active: ActiveRecording) {
        val durationSeconds = (active.endElapsedSeconds - active.startElapsedSeconds)
            .coerceAtLeast(0.0)
            .toFloat()
        val saved = mutableListOf<String>()
        var failed = false
        var rowsSource: SpectrumRecordedRows = EmptySpectrumRecordedRows
        try {
            // Always wait for an in-flight chunk append before touching the
            // session. WAV-only sessions need this lock too: otherwise
            // finishWav() can race with appendWav(). The failed flag is also
            // read under the lock so a write or append failure recorded by
            // the analysis thread is visible here.
            failed = analysisMutex.withLock { active.failed }
            withContext(recordingDispatcher) {
                if (active.includeWav) {
                    val path = try {
                        active.session.finishWav()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        DebugTelemetry.log("spectrum") {
                            "recording_error wav_finish=${e.message}"
                        }
                        null
                    }
                    if (path != null) saved += path else failed = true
                }
                if (active.includePng) {
                    val openedRows = try {
                        active.mapBuffer?.openRows() ?: EmptySpectrumRecordedRows
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        DebugTelemetry.log("spectrum") {
                            "recording_error png_rows=${e.message}"
                        }
                        failed = true
                        null
                    }
                    if (openedRows != null) {
                        rowsSource = openedRows
                        val model = SpectrumPngModel(
                            rows = rowsSource,
                            fftSize = active.settings.fftSize.samples,
                            sampleRate = AudioFormatSpec.SAMPLE_RATE,
                            scale = active.settings.scale.toAxisScale(),
                            floorDb = active.settings.floorDb,
                            durationSeconds = durationSeconds,
                            dbfsScale = active.settings.dbfsScale,
                        )
                        val path = try {
                            active.session.savePng(model)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            DebugTelemetry.log("spectrum") {
                                "recording_error png_save=${e.message}"
                            }
                            null
                        }
                        if (path != null) saved += path else failed = true
                    }
                }
            }
        } catch (e: CancellationException) {
            failed = true
            throw e
        } catch (e: Exception) {
            failed = true
            DebugTelemetry.log("spectrum") { "recording_error finalize=${e.message}" }
        } finally {
            runCatching { rowsSource.close() }
            runCatching { active.mapBuffer?.close() }
            try {
                active.session.cancel()
            } catch (_: Exception) {
                // Cleanup failures must not turn a saved recording into an error.
            }
            _uiState.update {
                it.copy(
                    isFinalizing = false,
                    recordingResult = SpectrumRecordingResult(
                        files = saved.toList(),
                        failed = failed,
                    ),
                )
            }
            DebugTelemetry.log("spectrum") {
                "recording_stop files=${saved.size} failed=$failed " +
                    "durationMs=${(durationSeconds * 1000f).toLong()}"
            }
        }
    }

    /** Recomputes the capture gate from screen, foreground and permission. */
    private fun updateCaptureGate() {
        val active = screenActive &&
            audioSession.foreground.value &&
            audioSession.permission.value == MicrophonePermissionStatus.Granted
        if (!active && recordingActive) {
            stopRecording()
        }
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
        _uiState.update {
            it.copy(isCapturing = false, spectrumFrozen = false, frozenSpectrum = null)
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
                        val activeRecording = recording?.takeIf { recordingActive }
                        if (activeRecording != null && activeRecording.includeWav) {
                            try {
                                activeRecording.session.appendWav(chunk)
                            } catch (e: Exception) {
                                activeRecording.failed = true
                                DebugTelemetry.log("spectrum") {
                                    "recording_error wav_append=${e.message}"
                                }
                            }
                        }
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
        val expectedHop = settingsNow.overlap.hopSamples(settingsNow.fftSize)
        if (frame.latency.fftSamples != settingsNow.fftSize.samples ||
            frame.latency.hopSamples != expectedHop ||
            frame.latency.averagingTauMs != settingsNow.averaging.tauMs
        ) {
            // A frame from a capture session whose analysis settings have
            // already been replaced; never mix it into the new state.
            return
        }
        applyPendingHoldResetLocked()
        val ui = _uiState.value

        val activeRecording = recording?.takeIf { recordingActive }
        if (activeRecording != null && activeRecording.includePng && !activeRecording.mapWriteFailed) {
            try {
                activeRecording.mapBuffer?.addRow(
                    timeSeconds = (frame.timestampSeconds - activeRecording.startElapsedSeconds)
                        .coerceAtLeast(0.0),
                    levelsDb = frame.levelsDb,
                )
            } catch (e: Exception) {
                activeRecording.mapWriteFailed = true
                activeRecording.failed = true
                DebugTelemetry.log("spectrum") {
                    "recording_error map_append=${e.message}"
                }
            }
        }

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

        val fast = SpectrumFastState(
            frameIndex = frameCounter++,
            levelsDb = frame.levelsDb,
            peak = peak,
            peakFrequencyHz = peak?.frequencyHz ?: 0f,
            peakLevelDb = peakLevel,
            peakHold = holdSnapshot,
            timestampSeconds = frame.timestampSeconds,
            intervalSeconds = frame.intervalSeconds,
            latency = frame.latency,
            map = SpectrumMapState(rows = rows),
            cursorReadout = cursorReadout,
            fftSizeSamples = frame.latency.fftSamples,
            sampleRateHz = frame.latency.sampleRate,
        )
        // A reset requested by the UI while this frame was in flight must win:
        // publish the frame but suppress the peak-hold curve accumulated before
        // the reset. Reading the flag inside update() keeps the check atomic
        // with the UI's own peak-hold clear.
        _fastState.update { _ ->
            if (pendingHoldReset) fast.copy(peakHold = null) else fast
        }
        val stateAfterFrame = _uiState.value
        if (stateAfterFrame.spectrumFrozen && stateAfterFrame.frozenSpectrum == null) {
            val frozen = frozenSpectrumFromFrame(fast, holdElapsedSeconds = 0.0)
            if (frozen != null) {
                _uiState.update { state ->
                    if (state.spectrumFrozen && state.frozenSpectrum == null) {
                        state.copy(frozenSpectrum = frozen)
                    } else {
                        state
                    }
                }
            }
        }
        DebugTelemetry.log("spectrum") {
            "fft=${frame.latency.fftSamples} overlap=${settingsNow.overlap.percent} " +
                "peakHz=${peak?.frequencyHz ?: 0f} peakDb=$peakLevel " +
                "sampleDelay=${frame.latency.sampleDelaySamples} hop=${frame.latency.hopSamples} " +
                "avg=${frame.latency.averagingTauMs} fftMs=${frame.latency.fftMs} " +
                "hopMs=${frame.latency.hopMs} avgMs=${frame.latency.averagingMs} " +
                "latencyMs=${frame.latency.latencyMs}"
        }
    }

    /** Quantizes the frame levels for compact waterfall storage. */
    private fun quantizeRow(levelsDb: FloatArray): ByteArray =
        ByteArray(levelsDb.size) { bin -> quantizeDbfs(levelsDb[bin]).toByte() }

    /** Reacts to persistent settings changes from the shared repository. */
    private suspend fun handleSettingsChange(incoming: SpectrumSettings) {
        val old = previousSettings
        if (incoming == old) return
        var newSettings = incoming
        if (recordingActive) {
            val locked = recording?.settings
            if (locked != null) {
                val lockedFieldsSame = incoming.fftSize == locked.fftSize &&
                    incoming.overlap == locked.overlap &&
                    incoming.averaging == locked.averaging &&
                    incoming.scale == locked.scale &&
                    incoming.dbfsScale == locked.dbfsScale &&
                    incoming.floorDb == locked.floorDb &&
                    incoming.mapHistorySeconds == locked.mapHistorySeconds
                if (!lockedFieldsSame) {
                    newSettings = incoming.copy(
                        fftSize = locked.fftSize,
                        overlap = locked.overlap,
                        averaging = locked.averaging,
                        scale = locked.scale,
                        dbfsScale = locked.dbfsScale,
                        floorDb = locked.floorDb,
                        mapHistorySeconds = locked.mapHistorySeconds,
                    )
                    repository.update {
                        it.copy(
                            fftSize = locked.fftSize,
                            overlap = locked.overlap,
                            averaging = locked.averaging,
                            scale = locked.scale,
                            dbfsScale = locked.dbfsScale,
                            floorDb = locked.floorDb,
                            mapHistorySeconds = locked.mapHistorySeconds,
                        )
                    }
                }
            }
        }
        if (newSettings == old) return
        previousSettings = newSettings

        val fftChanged = old.fftSize != newSettings.fftSize
        val scaleChanged = old.scale != newSettings.scale
        val viewModeChanged = old.viewMode != newSettings.viewMode
        val peakHoldChanged = old.peakHold != newSettings.peakHold
        val overlapChanged = old.overlap != newSettings.overlap
        val analysisChanged = fftChanged || overlapChanged || old.averaging != newSettings.averaging
        val captureSourceChanged = old.audioSource != newSettings.audioSource ||
            old.audioChannel != newSettings.audioChannel

        if (fftChanged || scaleChanged || viewModeChanged) {
            clearCursor()
        }
        if (fftChanged) {
            _uiState.update { it.copy(spectrumFrozen = false, frozenSpectrum = null) }
        }

        val needsReset = fftChanged || peakHoldChanged || overlapChanged
        if ((analysisChanged || captureSourceChanged) && captureActive) {
            analysisMutex.withLock {
                // Cancel the old session and wait until it finishes before
                // resetting the analysis state, so an in-flight frame from
                // the previous geometry can never reach the new tracker.
                val previousJob = captureJob
                stopActiveCapture()
                previousJob?.join()
                if (needsReset) {
                    applyAnalysisResetLocked(newSettings, fftChanged, peakHoldChanged)
                }
            }
            if (captureActive) {
                startCaptureLoop()
            }
        } else if (needsReset) {
            analysisMutex.withLock {
                applyAnalysisResetLocked(newSettings, fftChanged, peakHoldChanged)
            }
        }
    }

    /** Resets analysis state after FFT, peak-hold or overlap settings changed. */
    private fun applyAnalysisResetLocked(
        newSettings: SpectrumSettings,
        fftChanged: Boolean,
        peakHoldChanged: Boolean,
    ) {
        if (fftChanged) {
            mapRows = persistentListOf()
            pendingHoldReset = false
            peakHoldTracker = createPeakHoldTracker(newSettings)
            _fastState.value = SpectrumFastState()
            return
        }
        if (peakHoldChanged) {
            pendingHoldReset = false
            peakHoldTracker = createPeakHoldTracker(newSettings)
            _fastState.update { it.copy(peakHold = null) }
            clearFrozenPeakHold()
        }
        val capacityRows = waterfallCapacityRows(
            sampleRate = AudioFormatSpec.SAMPLE_RATE,
            hopSamples = newSettings.overlap.hopSamples(newSettings.fftSize),
            historySeconds = SPECTRUM_MAX_MAP_HISTORY_SECONDS,
        )
        if (mapRows.size > capacityRows) {
            var trimmed = mapRows
            while (trimmed.size > capacityRows) {
                trimmed = trimmed.removingAt(0)
            }
            mapRows = trimmed
            _fastState.update { it.copy(map = it.map.copy(rows = trimmed)) }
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

    /** Builds a smoothed peak-hold tracker matching the FFT geometry and hold time. */
    private fun createPeakHoldTracker(settings: SpectrumSettings): SmoothPeakHoldTracker = SmoothPeakHoldTracker(
        fftSize = settings.fftSize.samples,
        sampleRate = AudioFormatSpec.SAMPLE_RATE,
        holdSeconds = settings.peakHold.seconds?.toFloat(),
    )

    /** Active recording session and its locked analysis snapshot. */
    private class ActiveRecording(
        val session: SpectrumRecordingSession,
        val format: SpectrumRecordFormat,
        val settings: SpectrumSettings,
        val includeWav: Boolean,
        val includePng: Boolean,
        val startElapsedSeconds: Double,
        val mapBuffer: RecordingMapBuffer?,
    ) {
        var failed: Boolean = false
        var mapWriteFailed: Boolean = false
        var endElapsedSeconds: Double = startElapsedSeconds
    }

    private companion object {
        /** Pause before retrying a failed capture session, milliseconds. */
        const val CAPTURE_RESTART_MS = 500L

        /** Recording timer refresh interval, milliseconds. */
        const val RECORDING_TICK_MS = 250L

        /** Nanoseconds in one second as a double. */
        const val NANOS_PER_SECOND = 1_000_000_000.0
    }
}
