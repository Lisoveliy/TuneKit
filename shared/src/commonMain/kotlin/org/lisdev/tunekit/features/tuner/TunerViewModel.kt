package org.lisdev.tunekit.features.tuner

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.collections.immutable.PersistentList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.lisdev.tunekit.core.app.ScreenActivationAware
import org.lisdev.tunekit.core.audio.AppAudioSession
import org.lisdev.tunekit.core.audio.AudioChannelPreference
import org.lisdev.tunekit.core.audio.AudioSignal
import org.lisdev.tunekit.core.audio.AudioSourcePreference
import org.lisdev.tunekit.core.audio.HitSignal
import org.lisdev.tunekit.core.audio.MicrophonePermissionDeniedException
import org.lisdev.tunekit.core.audio.MicrophonePermissionStatus
import org.lisdev.tunekit.core.audio.appAudioSession
import org.lisdev.tunekit.core.audio.isMicrophonePermissionGranted
import org.lisdev.tunekit.core.dsp.PitchAlgorithm
import org.lisdev.tunekit.core.music.TuningNote
import org.lisdev.tunekit.core.settings.AppSettingsGraph
import org.lisdev.tunekit.core.settings.AppSettingsRepository
import org.lisdev.tunekit.core.settings.TunerMode
import org.lisdev.tunekit.core.telemetry.DebugTelemetry
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.time.TimeSource

/**
 * ViewModel of the tuner screen. Exposes the state as two flows: the
 * slowly changing settings part ([uiState]) and the per-frame measurement
 * part ([measurement]), so the ~43 Hz pitch updates never invalidate the
 * settings composition.
 *
 * The measurement-independent state (settings, tunings, editor draft,
 * microphone permission) is owned by [TuningRepository], which also handles
 * persistence; this class only wires the platform input, resolves the
 * measured pitch and exposes user actions. The A4 reference pitch is read
 * from the shared [AppSettingsRepository], where it is calibrated for every
 * tool in the general section of the settings screen.
 *
 * The measurement part is driven by the captured audio: microphone capture
 * is wrapped into a [TunerMeasurementSource], which runs the streaming
 * measurement engine; each produced pitch frame is resolved to the target
 * per the active mode. The pipeline starts only while the tuner screen is
 * displayed (see [setScreenActive]), the app is foregrounded and the
 * microphone permission is granted (both reported by the platform entry
 * point through [AppAudioSession]); it keeps polling the missing condition
 * otherwise, so a permission granted any moment after the app start brings
 * the real capture up without a process restart.
 */
class TunerViewModel internal constructor(
    private val repository: TuningRepository,
    private val appSettings: AppSettingsRepository,
    private val sourceFactory: () -> TunerMeasurementSource,
    private val signal: HitSignal,
    private val permissionGranted: () -> Boolean,
    private val measurementDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val externalScope: CoroutineScope? = null,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val audioSession: AppAudioSession = AppAudioSession(initialForeground = true),
) : ViewModel(),
    ScreenActivationAware {

    /**
     * Public no-argument constructor used by the platform ViewModel
     * factory; tests inject deterministic collaborators through the
     * internal constructor instead.
     */
    constructor() : this(
        repository = TunerSettingsGraph.repository,
        appSettings = AppSettingsGraph.repository,
        sourceFactory = {
            val settings = TunerSettingsGraph.repository.state.value.settings
            AudioTunerMeasurementSource(
                preferredSource = settings.audioSource,
                channel = settings.audioChannel,
                algorithm = settings.pitchAlgorithm,
            )
        },
        signal = AudioSignal(),
        permissionGranted = { isMicrophonePermissionGranted() },
        externalScope = null,
        audioSession = appAudioSession,
    )

    /**
     * Scope of the background work. Tests supply an external scope so the
     * ViewModel never touches `Dispatchers.Main`; the app uses the regular
     * `viewModelScope`.
     */
    private val scope: CoroutineScope by lazy { externalScope ?: viewModelScope }

    private val _measurement = MutableStateFlow(TunerMeasurementState())
    val measurement: StateFlow<TunerMeasurementState> = _measurement.asStateFlow()

    /** Slow-changing state shared with the settings panel and overlays. */
    val uiState: StateFlow<TunerUiState> = repository.state

    /** Capture source of the currently running attempt; `null` otherwise. */
    @Volatile
    private var source: TunerMeasurementSource? = null

    /**
     * Whether the capture pipeline is allowed to run: `true` only while the
     * tuner screen is displayed and the app is foregrounded. Starts
     * deactivated so the microphone is never opened before the screen and
     * the activity lifecycle report their state. Kept volatile so the
     * supervisor loop and the running collection observe the change without
     * additional synchronization.
     */
    @Volatile
    private var captureActive = false

    /** Whether the tuner screen is currently displayed. */
    private var screenActive = false

    /** Coroutine running the measurement pipeline with its retries. */
    private var captureJob: Job? = null

    /** Conflated wake-up signal for the measurement supervisor loop. */
    private val measurementWakeups = Channel<Unit>(Channel.CONFLATED)

    /** Pitch algorithm the running pipeline was started with. */
    private var appliedAlgorithm: PitchAlgorithm = repository.state.value.settings.pitchAlgorithm

    /** Audio source the running pipeline was started with. */
    private var appliedAudioSource: AudioSourcePreference =
        repository.state.value.settings.audioSource

    /** Audio channel the running pipeline was started with. */
    private var appliedAudioChannel: AudioChannelPreference =
        repository.state.value.settings.audioChannel

    init {
        scope.launch { repository.load() }
        scope.launch { appSettings.load() }
        scope.launch {
            audioSession.permission.collect { status ->
                repository.setMicrophonePermission(status)
                DebugTelemetry.log("vm") { "permission status=$status" }
                if (status == MicrophonePermissionStatus.Granted) {
                    retryMeasurement()
                }
            }
        }
        scope.launch {
            audioSession.foreground.collect {
                updateCaptureActive()
            }
        }
        startMeasurement()
        scope.launch {
            repository.state
                .map {
                    Triple(
                        it.settings.pitchAlgorithm,
                        it.settings.audioSource,
                        it.settings.audioChannel,
                    )
                }
                .distinctUntilChanged()
                .collect { (algorithm, audioSource, audioChannel) ->
                    if (appliedAlgorithm != algorithm ||
                        appliedAudioSource != audioSource ||
                        appliedAudioChannel != audioChannel
                    ) {
                        appliedAlgorithm = algorithm
                        appliedAudioSource = audioSource
                        appliedAudioChannel = audioChannel
                        restartMeasurement()
                    }
                }
        }
    }

    /**
     * Selects the pitch detection backend: updates the persistent settings
     * and restarts the measurement pipeline so the next capture attempt runs
     * with the newly selected detector.
     *
     * @param algorithm Selected pitch detection algorithm.
     */
    fun setPitchAlgorithm(algorithm: PitchAlgorithm) {
        if (repository.state.value.settings.pitchAlgorithm == algorithm) return
        repository.updateSettings { it.copy(pitchAlgorithm = algorithm) }
    }

    /**
     * Sets the target resolution mode.
     *
     * @param mode New mode: chromatic or automatic against the tuning.
     */
    fun setMode(mode: TunerMode) {
        repository.updateSettings { it.copy(mode = mode) }
    }

    /**
     * Sets the beep-on-hit switch.
     *
     * @param enabled Whether the sound feedback is on.
     */
    fun setSoundOnHit(enabled: Boolean) {
        repository.updateSettings { it.copy(soundOnHit = enabled) }
    }

    /** Increases the lower threshold bound by one step. */
    fun increaseMinThreshold() {
        repository.updateSettings { it.increaseMinThreshold() }
    }

    /** Decreases the lower threshold bound by one step. */
    fun decreaseMinThreshold() {
        repository.updateSettings { it.decreaseMinThreshold() }
    }

    /** Increases the upper threshold bound by one step. */
    fun increaseMaxThreshold() {
        repository.updateSettings { it.increaseMaxThreshold() }
    }

    /** Decreases the upper threshold bound by one step. */
    fun decreaseMaxThreshold() {
        repository.updateSettings { it.decreaseMaxThreshold() }
    }

    /**
     * Shows or hides the tuning list overlay.
     *
     * @param visible New visibility of the overlay.
     */
    fun setTuningPickerVisible(visible: Boolean) {
        repository.setTuningPickerVisible(visible)
    }

    /**
     * Selects a tuning and closes the tuning list overlay.
     *
     * @param tuningId Identifier of the tuning to select.
     */
    fun selectTuning(tuningId: String) {
        repository.selectTuning(tuningId)
    }

    /** Closes the tuning list and opens the editor for a new tuning. */
    fun startNewTuning() {
        repository.startNewTuning()
    }

    /**
     * Closes the tuning list and opens the editor with the contents of the
     * given custom tuning.
     *
     * @param tuningId Identifier of the custom tuning to edit.
     */
    fun editTuning(tuningId: String) {
        repository.editTuning(tuningId)
    }

    /** Closes the tuning editor discarding the draft. */
    fun closeTuningEditor() {
        repository.closeTuningEditor()
    }

    /**
     * Updates the name field of the editor draft.
     *
     * @param name New value of the name field.
     */
    fun updateEditorName(name: String) {
        repository.updateEditorName(name)
    }

    /**
     * Appends a tuning note to the editor draft.
     *
     * @param entry Tuning note to append.
     */
    fun addTuningNote(entry: TuningNote) {
        repository.addTuningNote(entry)
    }

    /**
     * Removes a tuning note from the editor draft.
     *
     * @param index Position of the note to remove.
     */
    fun removeTuningNote(index: Int) {
        repository.removeTuningNote(index)
    }

    /**
     * Replaces a tuning note in the editor draft.
     *
     * @param index Position of the note to replace.
     * @param entry New tuning note.
     */
    fun replaceTuningNote(index: Int, entry: TuningNote) {
        repository.replaceTuningNote(index, entry)
    }

    /**
     * Saves the editor draft: updates the existing custom tuning or, when
     * creating, appends a new tuning and selects it. A draft with an empty
     * name or without notes is discarded.
     */
    fun saveTuningEditor() {
        repository.saveTuningEditor()
    }

    /**
     * Deletes a custom tuning and closes the editor. When the deleted
     * tuning was selected, the selection falls back to the guitar standard
     * preset.
     *
     * @param tuningId Identifier of the tuning to delete.
     */
    fun deleteTuning(tuningId: String) {
        repository.deleteTuning(tuningId)
    }

    /**
     * Restores the factory state of the tool: default settings, preset
     * tunings only (custom tunings are deleted) and closed overlays. The
     * microphone permission status is not a setting and is kept as is.
     */
    fun resetToDefaults() {
        repository.resetToDefaults()
    }

    /**
     * Reports whether the tuner screen is currently displayed. Leaving the
     * tab stops the running capture promptly, releasing the microphone even
     * though the activity-scoped ViewModel and the app stay alive; returning
     * lets the supervisor loop resume within [PAUSED_POLL_MS].
     *
     * @param active Whether the tuner screen is displayed.
     */
    override fun setScreenActive(active: Boolean) {
        screenActive = active
        updateCaptureActive()
    }

    /**
     * Recomputes whether the capture may run from the screen visibility and
     * the shared app foreground state; deactivating stops the running
     * capture immediately.
     */
    private fun updateCaptureActive() {
        val active = screenActive && audioSession.foreground.value
        if (captureActive == active) return
        captureActive = active
        DebugTelemetry.log("vm") { "capture_active active=$active" }
        if (!active) {
            source?.stop()
        }
    }

    /**
     * Convenience entry point of the shared permission report: forwards the
     * status to [audioSession], whose collector updates the visible state
     * and restarts the capture pipeline on a fresh grant. Kept public for
     * tests and host integrations; the platform entry point talks to
     * [appAudioSession] directly.
     *
     * @param status New permission status.
     */
    fun setMicrophonePermission(status: MicrophonePermissionStatus) {
        audioSession.updatePermission(status)
    }

    /**
     * Wakes the measurement supervisor loop so a freshly granted microphone
     * permission starts capture immediately instead of waiting for the next
     * permission poll; an active capture is left alone. Waking a loop instead
     * of cancelling and replacing its job avoids starting two capture
     * sessions when the grant arrives while the loop is starting.
     */
    fun retryMeasurement() {
        if (!permissionGranted()) return
        if (source != null) return
        measurementWakeups.trySend(Unit)
    }

    /**
     * Cancels the current measurement pipeline, stops its active source and
     * starts a fresh supervisor loop, so the next source is created with the
     * current settings (e.g. after a pitch algorithm, audio source, channel
     * or loaded-settings change).
     */
    private fun restartMeasurement() {
        captureJob?.cancel()
        source?.stop()
        source = null
        startMeasurement()
    }

    /**
     * Starts the measurement: a long-running attempt loop on the injected
     * measurement dispatcher. While the screen/app visibility combination is
     * inactive (see [setScreenActive]) or the microphone permission is not
     * granted the loop idles, polling the respective condition; once both
     * hold it runs the real capture pipeline and restarts it after a short
     * pause when the stream ends or a device error occurs.
     */
    private fun startMeasurement() {
        captureJob = scope.launch(measurementDispatcher) {
            while (true) {
                if (!captureActive) {
                    // The app is in the background: no capture, polling a
                    // short interval so the return to the foreground
                    // resumes the microphone promptly.
                    pauseOrWake(PAUSED_POLL_MS)
                    continue
                }
                if (!permissionGranted()) {
                    pauseOrWake(PERMISSION_POLL_MS)
                    continue
                }
                try {
                    runCaptureLoop()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: MicrophonePermissionDeniedException) {
                    // The permission was revoked while capturing: surface
                    // the denial to the UI and fall back to the permission
                    // polling branch instead of a hot retry against a
                    // denied permission.
                    DebugTelemetry.log("vm") { "capture_error permission_denied" }
                    audioSession.updatePermission(MicrophonePermissionStatus.Denied)
                } catch (e: IllegalStateException) {
                    // Device-level startup or streaming failure (e.g. the
                    // microphone is taken by another app): retry after a
                    // short pause. Other exceptions are programming errors
                    // and are not swallowed by the retry loop.
                    DebugTelemetry.log("vm") { "capture_error device message=${e.message}" }
                }
                if (isActive) {
                    DebugTelemetry.log("vm") { "capture_retry_in_ms=$CAPTURE_RESTART_MS" }
                    pauseOrWake(CAPTURE_RESTART_MS)
                }
            }
        }
    }

    /**
     * Waits up to [timeoutMillis] for a supervisor wake-up signal, so a
     * fresh permission grant can resume the measurement promptly without
     * cancelling the supervisor job.
     */
    private suspend fun pauseOrWake(timeoutMillis: Long) {
        withTimeoutOrNull(timeoutMillis) { measurementWakeups.receive() }
    }

    /**
     * Runs the measurement source until the stream ends or the caller is
     * cancelled. Each chunk is processed and recycled by the source; this
     * method only applies the produced pitch frames to the state. When the
     * loop exits normally (e.g. a read error ended the stream), it returns
     * to the caller, which may retry.
     */
    private suspend fun runCaptureLoop() {
        currentCoroutineContext().ensureActive()
        // Drop a stale wake-up that arrived while the loop was not waiting:
        // starting the capture already consumed the condition it signalled.
        measurementWakeups.tryReceive()
        val instance = sourceFactory()
        if (!currentCoroutineContext().isActive) {
            instance.stop()
            return
        }
        source = instance
        DebugTelemetry.log("vm") { "session_start" }
        try {
            if (!captureActive) {
                // The app left the foreground before the collection began:
                // don't open the microphone at all and let the supervisor
                // loop idle until the app is visible again.
                instance.stop()
                return
            }
            currentCoroutineContext().ensureActive()
            instance.frames().collect { frame ->
                if (!captureActive) {
                    // The app went to the background mid-stream: stop the
                    // capture (ending the flow) and drop the remaining
                    // frames; the supervisor loop idles until the app is
                    // visible again.
                    instance.stop()
                    return@collect
                }
                processPitchFrame(frame)
            }
        } finally {
            if (source === instance) source = null
            DebugTelemetry.log("vm") { "session_end" }
        }
    }

    /**
     * Applies one pitch frame of the measurement source: a null frame
     * (silence or unvoiced) switches the status to silence, a valid one is
     * resolved to the target and written to the state (see
     * [applyMeasuredFrequency]).
     */
    private fun processPitchFrame(frame: PitchFrame) {
        val frequency = frame.frequencyHz
        if (frequency == null) {
            _measurement.update {
                it.copy(
                    status = TunerStatus.Silence,
                    trail = pruneTrail(it.trail),
                    inTuneLatched = it.status == TunerStatus.InTune || it.inTuneLatched,
                )
            }
            DebugTelemetry.log("vm") { "frame=silence" }
            return
        }
        applyMeasuredFrequency(frequency, repository.state.value)
    }

    /**
     * Writes a measured frequency to the measurement state: resolves the
     * target and the tuning note index from the same state snapshot,
     * derives the status and plays the confirmation beep when the frame
     * enters the in-tune status and the sound is enabled.
     *
     * In-Tune lights immediately when the frequency enters the threshold;
     * once lit, the status stays through measurement jitter within the
     * threshold widened by the hysteresis margin, and resets when the pitch
     * leaves that zone or the target changes. The beep is played
     * asynchronously, without blocking the measurement loop.
     *
     * @param measured Filtered frequency in hertz.
     * @param state Current slow-changing tuner state.
     */
    private fun applyMeasuredFrequency(measured: Float, state: TunerUiState) {
        val resolved = resolveTunerTarget(
            frequencyHz = measured,
            settings = state.settings,
            tuning = state.selectedTuning,
            a4Reference = appSettings.settings.value.a4Reference,
        )
        val previous = _measurement.value
        val targetInThreshold = resolved.status == TunerStatus.InTune
        val sameTarget = previous.targetNote == resolved.target.note &&
            abs(previous.targetFrequency - resolved.target.frequency) < TARGET_EPSILON_HZ
        val previousInTune = previous.status == TunerStatus.InTune && sameTarget
        val hysteresisHit = previousInTune && state.settings.isWithinHysteresis(resolved.target.centsOffset)
        val status = when {
            targetInThreshold || hysteresisHit -> TunerStatus.InTune
            else -> TunerStatus.Tracking
        }
        val enteredInTune = status == TunerStatus.InTune && previous.status != TunerStatus.InTune
        val trailPoint = TunerTrailPoint(
            cents = resolved.target.centsOffset,
            inTune = status == TunerStatus.InTune,
            mark = timeSource.markNow(),
        )
        _measurement.update {
            it.copy(
                centsOffset = resolved.target.centsOffset,
                currentFrequency = measured,
                targetNote = resolved.target.note,
                targetFrequency = resolved.target.frequency,
                status = status,
                tuningNoteIndex = resolved.tuningNoteIndex,
                trail = appendTrailPoint(it.trail, trailPoint),
                inTuneLatched = status == TunerStatus.InTune,
            )
        }
        if (enteredInTune && state.settings.soundOnHit) {
            signal.playHitBeep()
        }
        DebugTelemetry.log("vm") {
            "freq=$measured cents=${resolved.target.centsOffset} " +
                "target=${resolved.target.note?.label ?: "-"} targetHz=${resolved.target.frequency} " +
                "status=$status index=${resolved.tuningNoteIndex ?: "-"} beep=$enteredInTune " +
                "hyst=$hysteresisHit"
        }
    }

    /**
     * Appends a trail point after dropping the expired head points and
     * enforcing [TunerTrail.MAX_POINTS].
     *
     * @param trail Current immutable trail.
     * @param point New point to append.
     * @return Trail with the new point at the tail.
     */
    private fun appendTrailPoint(
        trail: PersistentList<TunerTrailPoint>,
        point: TunerTrailPoint,
    ): PersistentList<TunerTrailPoint> {
        var updated = pruneTrail(trail)
        if (updated.size >= TunerTrail.MAX_POINTS) {
            updated = updated.removingAt(0)
        }
        return updated.adding(point)
    }

    /**
     * Drops the expired points from the head of the trail; the points are
     * chronologically ordered, so the scan stops at the first live one.
     *
     * @param trail Current immutable trail.
     * @return Trail without expired head points.
     */
    private fun pruneTrail(trail: PersistentList<TunerTrailPoint>): PersistentList<TunerTrailPoint> {
        var updated = trail
        var expired = 0
        for (point in updated) {
            if (point.mark.elapsedNow() > TunerTrail.MAX_AGE) expired++ else break
        }
        repeat(expired) { updated = updated.removingAt(0) }
        return updated
    }

    /**
     * Cancels the measurement and releases the microphone resources, then
     * flushes the final state to the store: the last debounced save would
     * otherwise be cancelled together with the scope, losing the most
     * recent user edit. The flush runs on the repository scope, which
     * outlives the ViewModel, so the write completes after clearing.
     */
    override fun onCleared() {
        DebugTelemetry.log("vm") { "cleared" }
        captureJob?.cancel()
        source?.stop()
        signal.cancel()
        repository.flush()
        super.onCleared()
    }

    private companion object {
        /** Poll interval of the microphone permission while it is denied. */
        const val PERMISSION_POLL_MS = 2_000L

        /** Poll interval while the app is hidden (capture inactive). */
        const val PAUSED_POLL_MS = 200L

        /** Pause before restarting the capture after a device error. */
        const val CAPTURE_RESTART_MS = 1_000L

        /** Tolerance comparing target frequencies for the same target. */
        const val TARGET_EPSILON_HZ = 0.01f
    }
}
