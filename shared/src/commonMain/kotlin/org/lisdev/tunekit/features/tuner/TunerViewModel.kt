package org.lisdev.tunekit.features.tuner

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.lisdev.tunekit.core.audio.AudioCapture
import org.lisdev.tunekit.core.audio.AudioSignal
import org.lisdev.tunekit.core.audio.MicrophonePermissionDeniedException
import org.lisdev.tunekit.core.audio.MicrophonePermissionStatus
import org.lisdev.tunekit.core.audio.isMicrophonePermissionGranted
import org.lisdev.tunekit.core.music.PitchTarget
import org.lisdev.tunekit.core.music.Tuning
import org.lisdev.tunekit.core.music.TuningNote
import org.lisdev.tunekit.core.music.TuningPreset
import org.lisdev.tunekit.core.music.nearestChromatically
import org.lisdev.tunekit.core.music.nearestInTuning
import org.lisdev.tunekit.core.settings.TunerLoadResult
import org.lisdev.tunekit.core.settings.TunerMode
import org.lisdev.tunekit.core.settings.TunerSettings
import org.lisdev.tunekit.core.settings.createTunerStore
import kotlin.concurrent.Volatile
import kotlin.random.Random

/** Measurement status of the tuner matching the states from the specification. */
enum class TunerStatus {
    /** No signal or the signal is below the level. */
    Silence,

    /** Signal is being measured; the marker follows the current pitch. */
    Tracking,

    /** The measured pitch is inside the hit threshold. */
    InTune,
}

/**
 * Draft state of the tuning editor overlay.
 *
 * Marked [Immutable] so the Compose compiler treats it as stable: the draft
 * holds a `List<TuningNote>`, which would otherwise be inferred as unstable
 * and disable skipping of the editor overlay.
 *
 * @property visible Whether the editor overlay is shown.
 * @property tuningId Identifier of the tuning being edited; `null` when a
 * new tuning is being created.
 * @property name Current value of the tuning name field.
 * @property notes Current list of tuning notes of the draft.
 */
@Immutable
data class TuningEditorState(
    val visible: Boolean = false,
    val tuningId: String? = null,
    val name: String = "",
    val notes: List<TuningNote> = emptyList(),
)

/**
 * Immutable UI state of the tuner screen exposed by [TunerViewModel].
 *
 * Holds the slowly changing part of the screen: settings, tunings and the
 * overlay draft states. The fast-changing measurement values live in a
 * separate [TunerMeasurementState] flow so that the audio pipeline updates
 * (~43 Hz) never invalidate the settings part of the composition.
 *
 * Marked [Immutable] so the Compose compiler treats the class as stable at
 * compile time: its `List<Tuning>` and the nested [TuningEditorState]
 * `List<TuningNote>` would otherwise keep the state runtime-stable at best
 * and cost an identity check on every settings recomposition.
 *
 * @property settings Persistent tuner settings.
 * @property tunings Available tunings: presets followed by custom ones.
 * @property tuningPickerVisible Whether the tuning list overlay is shown.
 * @property editor Draft state of the tuning editor overlay.
 * @property microphonePermission State of the microphone permission
 * reported by the platform; gates the capture pipeline and drives the
 * permission pop-up.
 */
@Immutable
data class TunerUiState(
    val settings: TunerSettings = TunerSettings(),
    val tunings: List<Tuning> = Tuning.presets(),
    val tuningPickerVisible: Boolean = false,
    val editor: TuningEditorState = TuningEditorState(),
    val microphonePermission: MicrophonePermissionStatus = MicrophonePermissionStatus.NotRequested,
) {

    /** Tuning currently selected in [settings], resolved from [tunings]. */
    val selectedTuning: Tuning?
        get() = tunings.firstOrNull { it.id == settings.selectedTuningId }
}

/**
 * Fast-changing measurement part of the tuner state, updated on every
 * pitch frame of the measurement engine (~43 Hz) through a dedicated flow.
 *
 * @property centsOffset Current deviation from the target in cents.
 * @property currentFrequency Currently measured frequency in hertz.
 * @property targetNote Display name of the target note, e.g. `A4`; `null`
 * when the target is defined by an explicit frequency in the tuning.
 * @property targetFrequency Reference frequency of the target in hertz.
 * @property status Current measurement status.
 * @property tuningNoteIndex Index of the current target within the notes
 * of the selected tuning; `null` when the target is not resolved against
 * a tuning (chromatic mode, no tuning selected) or no tuning entry
 * matches. Keeps the value of the last measurement while silent.
 */
@Immutable
data class TunerMeasurementState(
    val centsOffset: Float = 0f,
    val currentFrequency: Float = 440f,
    val targetNote: String? = "A4",
    val targetFrequency: Float = 440f,
    val status: TunerStatus = TunerStatus.Silence,
    val tuningNoteIndex: Int? = null,
) {

    /**
     * Slow-changing slice of this measurement: everything a composable needs
     * to render the target rather than the live pitch. See [TunerTargetState].
     */
    val target: TunerTargetState
        get() = TunerTargetState(
            status = status,
            targetNote = targetNote,
            targetFrequency = targetFrequency,
            tuningNoteIndex = tuningNoteIndex,
        )
}

/**
 * Slow-changing target slice of [TunerMeasurementState]: what the tuner
 * measures against instead of how far the current pitch is from it.
 *
 * `centsOffset` and `currentFrequency` change on nearly every audio frame,
 * while the target changes rarely (a new note, a new status or a different
 * tuning entry). Composables that render only the target — the target
 * values block and the tuner settings panel — receive this slice instead of
 * the full measurement, so they skip the ~43 Hz updates and recompose only
 * when the target itself changes.
 *
 * @property status Current measurement status.
 * @property targetNote Display name of the target note, e.g. `A4`; `null`
 * when the target is defined by an explicit frequency in the tuning.
 * @property targetFrequency Reference frequency of the target in hertz.
 * @property tuningNoteIndex Index of the current target within the notes
 * of the selected tuning; `null` outside the automatic mode or when no
 * tuning entry matches.
 */
@Immutable
data class TunerTargetState(
    val status: TunerStatus = TunerStatus.Silence,
    val targetNote: String? = "A4",
    val targetFrequency: Float = 440f,
    val tuningNoteIndex: Int? = null,
)

/**
 * ViewModel of the tuner screen. Exposes the state as two flows: the
 * slowly changing settings part ([uiState]) and the per-frame measurement
 * part ([measurement]), so the ~43 Hz pitch updates never invalidate the
 * settings composition. Holds the tuner settings along with the available
 * tunings and persists them. Settings and user-defined tunings are
 * restored from the created [org.lisdev.tunekit.core.settings.TunerStore]
 * on start and saved on every change; the editor draft stays transient.
 *
 * The measurement part of the state is driven by the real audio pipeline:
 * microphone capture ([AudioCapture]) is fed into the streaming
 * [TunerMeasurementEngine], which runs the sliding YIN window, the silence
 * gate and the frequency smoothing on [Dispatchers.Default]; each produced
 * pitch frame is resolved to the target per the active mode (chromatically
 * or against the selected tuning). The pipeline starts only while the app
 * is visible (reported by the platform entry point through
 * [setCaptureActive]) and the microphone permission is granted, and keeps
 * polling the missing condition otherwise, so a permission granted any
 * moment after the app start brings the real capture up without a process
 * restart.
 */
class TunerViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(TunerUiState())
    val uiState: StateFlow<TunerUiState> = _uiState.asStateFlow()

    private val _measurement = MutableStateFlow(TunerMeasurementState())
    val measurement: StateFlow<TunerMeasurementState> = _measurement.asStateFlow()

    private val engine = TunerMeasurementEngine()

    private val signal = AudioSignal()

    private val store = createTunerStore()

    /** Capture instance of the currently running attempt; `null` otherwise. */
    @Volatile
    private var capture: AudioCapture? = null

    /**
     * Whether the capture pipeline is allowed to run: `false` while the app
     * is not visible (see [setCaptureActive]). Starts deactivated so the
     * microphone is never opened before the activity lifecycle reports the
     * first `STARTED` event. Kept volatile so the supervisor loop and the
     * running collection observe the change without additional
     * synchronization.
     */
    @Volatile
    private var captureActive = false

    /** Coroutine running the measurement pipeline with its retries. */
    private var captureJob: Job? = null

    /** In-flight save of the persisted state; a new save cancels it. */
    private var persistJob: Job? = null

    /**
     * Scope of the persistence writes. It lives outside [viewModelScope] so
     * the final flush scheduled from [onCleared] still runs after the scope
     * of the ViewModel is cancelled; the [SupervisorJob] is inert once the
     * last write completes.
     */
    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Whether the initial store load has finished, with any outcome. */
    private var storeLoadComplete = false

    /** Becomes `true` after a successful load, gating saves. */
    private var storeReady = false

    /**
     * State mutations made before the initial store load has finished;
     * replayed over the persisted snapshot once it arrives so early edits
     * are never overwritten by the loaded state.
     */
    private val pendingMutations = PendingStateMutations<TunerUiState>()

    init {
        loadPersistedState()
        startMeasurement()
    }

    /**
     * Sets the target resolution mode.
     *
     * @param mode New mode: chromatic or automatic against the tuning.
     */
    fun setMode(mode: TunerMode) {
        updateSettings { it.copy(mode = mode) }
    }

    /**
     * Sets the beep-on-hit switch.
     *
     * @param enabled Whether the sound feedback is on.
     */
    fun setSoundOnHit(enabled: Boolean) {
        updateSettings { it.copy(soundOnHit = enabled) }
    }

    /** Increases the A4 reference by one step. */
    fun increaseA4() {
        updateSettings { it.increaseA4() }
    }

    /** Decreases the A4 reference by one step. */
    fun decreaseA4() {
        updateSettings { it.decreaseA4() }
    }

    /** Increases the lower threshold bound by one step. */
    fun increaseMinThreshold() {
        updateSettings { it.increaseMinThreshold() }
    }

    /** Decreases the lower threshold bound by one step. */
    fun decreaseMinThreshold() {
        updateSettings { it.decreaseMinThreshold() }
    }

    /** Increases the upper threshold bound by one step. */
    fun increaseMaxThreshold() {
        updateSettings { it.increaseMaxThreshold() }
    }

    /** Decreases the upper threshold bound by one step. */
    fun decreaseMaxThreshold() {
        updateSettings { it.decreaseMaxThreshold() }
    }

    /**
     * Shows or hides the tuning list overlay.
     *
     * @param visible New visibility of the overlay.
     */
    fun setTuningPickerVisible(visible: Boolean) {
        _uiState.update { it.copy(tuningPickerVisible = visible) }
    }

    /**
     * Selects a tuning and closes the tuning list overlay.
     *
     * @param tuningId Identifier of the tuning to select.
     */
    fun selectTuning(tuningId: String) {
        updateSettings { it.copy(selectedTuningId = tuningId) }
        setTuningPickerVisible(false)
    }

    /** Closes the tuning list and opens the editor for a new tuning. */
    fun startNewTuning() {
        _uiState.update {
            it.copy(
                tuningPickerVisible = false,
                editor = TuningEditorState(visible = true),
            )
        }
    }

    /**
     * Closes the tuning list and opens the editor with the contents of the
     * given custom tuning.
     *
     * @param tuningId Identifier of the custom tuning to edit.
     */
    fun editTuning(tuningId: String) {
        val tuning = _uiState.value.tunings.firstOrNull { it.id == tuningId } ?: return
        _uiState.update {
            it.copy(
                tuningPickerVisible = false,
                editor = TuningEditorState(
                    visible = true,
                    tuningId = tuning.id,
                    name = tuning.customName,
                    notes = tuning.notes,
                ),
            )
        }
    }

    /** Closes the tuning editor discarding the draft. */
    fun closeTuningEditor() {
        _uiState.update { it.copy(editor = TuningEditorState()) }
    }

    /**
     * Updates the name field of the editor draft.
     *
     * @param name New value of the name field.
     */
    fun updateEditorName(name: String) {
        _uiState.update { it.copy(editor = it.editor.copy(name = name)) }
    }

    /**
     * Appends a tuning note to the editor draft.
     *
     * @param entry Tuning note to append.
     */
    fun addTuningNote(entry: TuningNote) {
        _uiState.update { it.copy(editor = it.editor.copy(notes = it.editor.notes + entry)) }
    }

    /**
     * Removes a tuning note from the editor draft.
     *
     * @param index Position of the note to remove.
     */
    fun removeTuningNote(index: Int) {
        _uiState.update {
            val notes = it.editor.notes.toMutableList()
            if (index in notes.indices) notes.removeAt(index)
            it.copy(editor = it.editor.copy(notes = notes))
        }
    }

    /**
     * Replaces a tuning note in the editor draft.
     *
     * @param index Position of the note to replace.
     * @param entry New tuning note.
     */
    fun replaceTuningNote(index: Int, entry: TuningNote) {
        _uiState.update {
            val notes = it.editor.notes.toMutableList()
            if (index in notes.indices) notes[index] = entry
            it.copy(editor = it.editor.copy(notes = notes))
        }
    }

    /**
     * Saves the editor draft: updates the existing custom tuning or, when
     * creating, appends a new tuning and selects it. A draft with an empty
     * name or without notes is discarded.
     */
    fun saveTuningEditor() {
        val editor = _uiState.value.editor
        val name = editor.name.trim()
        if (!editor.visible || name.isEmpty() || editor.notes.isEmpty()) return
        val saved = Tuning(
            id = editor.tuningId ?: newCustomTuningId(),
            customName = name,
            notes = editor.notes,
        )
        applyStateMutation { state ->
            val updated = if (state.tunings.any { it.id == saved.id }) {
                state.tunings.map { if (it.id == saved.id) saved else it }
            } else {
                state.tunings + saved
            }
            state.copy(
                tunings = updated,
                settings = state.settings.copy(selectedTuningId = saved.id),
                editor = TuningEditorState(),
            )
        }
        requestPersist()
    }

    /**
     * Deletes a custom tuning and closes the editor. When the deleted
     * tuning was selected, the selection falls back to the guitar standard
     * preset.
     *
     * @param tuningId Identifier of the tuning to delete.
     */
    fun deleteTuning(tuningId: String) {
        applyStateMutation { state ->
            val settings = if (state.settings.selectedTuningId == tuningId) {
                state.settings.copy(selectedTuningId = TuningPreset.GUITAR_STANDARD.id)
            } else {
                state.settings
            }
            state.copy(
                tunings = state.tunings.filterNot { it.id == tuningId },
                settings = settings,
                editor = TuningEditorState(),
            )
        }
        requestPersist()
    }

    /**
     * Restores the factory state of the tool: default settings, preset
     * tunings only (custom tunings are deleted) and closed overlays. The
     * microphone permission status is not a setting and is kept as is. The
     * snapshot is persisted like any other mutation, buffered while the
     * initial store load is still in flight.
     */
    fun resetToDefaults() {
        applyStateMutation {
            it.copy(
                settings = TunerSettings(),
                tunings = Tuning.presets(),
                tuningPickerVisible = false,
                editor = TuningEditorState(),
            )
        }
        requestPersist()
    }

    /** Applies a transformation to the settings kept in the state. */
    private fun updateSettings(transform: (TunerSettings) -> TunerSettings) {
        applyStateMutation { it.copy(settings = transform(it.settings)) }
        requestPersist()
    }

    /**
     * Applies a UI mutation to the state: immediately when the initial
     * store load has finished, buffered in [pendingMutations] while it is
     * still in flight so the mutation is replayed on top of the persisted
     * snapshot and never lost.
     *
     * @param mutation Transformation of the UI state.
     */
    private fun applyStateMutation(mutation: (TunerUiState) -> TunerUiState) {
        if (!storeLoadComplete) {
            pendingMutations.record(mutation)
            return
        }
        _uiState.update(mutation)
    }

    /**
     * Restores the persisted settings and custom tunings once, at start.
     * Settings and tunings take [TunerLoadResult.Loaded]; a fresh store
     * ([TunerLoadResult.Empty]) keeps the defaults. Mutations buffered in
     * [pendingMutations] while the load was in flight are replayed over the
     * final snapshot, so early user edits are never erased by the loaded
     * state. A failed read ([TunerLoadResult.Error]) leaves the store
     * unready forever: subsequent saves never overwrite a document that
     * may still be intact, while the UI keeps working in memory.
     */
    private fun loadPersistedState() {
        viewModelScope.launch {
            val result = try {
                store.load()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                TunerLoadResult.Error
            }
            _uiState.value = when (result) {
                is TunerLoadResult.Loaded -> pendingMutations.replay(
                    _uiState.value.copy(
                        settings = result.state.settings,
                        tunings = Tuning.presets() + result.state.customTunings,
                    ),
                )

                TunerLoadResult.Empty, TunerLoadResult.Error ->
                    pendingMutations.replay(_uiState.value)
            }
            val hadPending = pendingMutations.hasPending
            pendingMutations.clear()
            storeLoadComplete = true
            if (result is TunerLoadResult.Error) {
                // storeReady stays false: saves never overwrite the store.
                return@launch
            }
            storeReady = true
            if (hadPending) {
                requestPersist()
            }
        }
    }

    /**
     * Schedules saving the current settings and custom tunings on the
     * dedicated [persistScope]; an in-flight save is cancelled so the
     * latest state always wins. Does nothing until the store is loaded and
     * never throws: the store resolves its own failures to a no-op (see
     * [org.lisdev.tunekit.core.settings.TunerStore.save]). After a failed
     * load the store stays unready forever, so a save can never overwrite
     * the stored document.
     */
    private fun requestPersist() {
        if (!storeReady) return
        persistJob?.cancel()
        persistJob = persistScope.launch {
            val state = _uiState.value
            val customTunings = state.tunings.filterNot { it.isPreset }
            store.save(state.settings, customTunings)
        }
    }

    /** Generates a unique identifier for a newly created custom tuning. */
    private fun newCustomTuningId(): String =
        "custom-${Random.nextLong().toString(16)}"

    /**
     * Starts the measurement: a long-running attempt loop on
     * [Dispatchers.Default]. While the app is not visible (see
     * [setCaptureActive]) or the microphone permission is not granted the
     * loop idles, polling the respective condition; once both hold it runs
     * the real capture pipeline and restarts it after a short pause when
     * the stream ends or a device error occurs.
     */
    private fun startMeasurement() {
        captureJob = viewModelScope.launch(Dispatchers.Default) {
            while (true) {
                if (!captureActive) {
                    // The app is in the background: no capture, polling a
                    // short interval so the return to the foreground
                    // resumes the microphone promptly.
                    delay(PAUSED_POLL_MS)
                    continue
                }
                if (!isMicrophonePermissionGranted()) {
                    delay(PERMISSION_POLL_MS)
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
                    _uiState.update { it.copy(microphonePermission = MicrophonePermissionStatus.Denied) }
                } catch (_: Exception) {
                    // Startup or streaming failed (e.g. the microphone was
                    // taken by another app): retry after a short pause.
                }
                if (isActive) {
                    delay(CAPTURE_RESTART_MS)
                }
            }
        }
    }

    /**
     * Pauses or resumes the capture pipeline per the visibility of the app,
     * reported by the platform entry point from the activity lifecycle.
     * Deactivating stops the running capture promptly, releasing the
     * microphone while the app is hidden; activating lets the idle
     * supervisor loop resume the capture within [PAUSED_POLL_MS].
     *
     * @param active Whether the app is visible and the capture may run.
     */
    fun setCaptureActive(active: Boolean) {
        if (captureActive == active) return
        captureActive = active
        if (!active) {
            capture?.stop()
        }
    }

    /**
     * Updates the microphone permission status reported by the platform
     * entry point (permission request results and `onResume` re-checks). A
     * freshly granted permission restarts the capture pipeline immediately
     * instead of waiting for the next permission poll.
     *
     * @param status New permission status.
     */
    fun setMicrophonePermission(status: MicrophonePermissionStatus) {
        _uiState.update { it.copy(microphonePermission = status) }
        if (status == MicrophonePermissionStatus.Granted) {
            retryMeasurement()
        }
    }

    /**
     * Restarts the capture pipeline when it is not running yet and the
     * microphone permission is granted; an active capture is left alone.
     */
    fun retryMeasurement() {
        if (_uiState.value.microphonePermission != MicrophonePermissionStatus.Granted) return
        if (capture != null) return
        captureJob?.cancel()
        startMeasurement()
    }

    /**
     * Runs the real measurement loop until the capture ends or the caller
     * is cancelled. Chunks are fed into the measurement engine, which
     * buffers them into a sliding YIN window and returns the pitch frames
     * it produced; each chunk buffer is recycled back to the capture as
     * soon as its data is consumed by the engine. When the loop exits
     * normally (e.g. a read error ended the stream), it returns to the
     * caller, which may retry.
     */
    private suspend fun runCaptureLoop() {
        val instance = AudioCapture()
        capture = instance
        try {
            if (!captureActive) {
                // The app left the foreground before the collection began:
                // don't open the microphone at all and let the supervisor
                // loop idle until the app is visible again.
                instance.stop()
                return
            }
            instance.start().collect { chunk ->
                if (!captureActive) {
                    // The app went to the background mid-stream: stop the
                    // capture (ending the flow) and drop the remaining
                    // chunks; the supervisor loop idles until the app is
                    // visible again.
                    instance.stop()
                    instance.recycle(chunk)
                    return@collect
                }
                val frames = engine.process(chunk)
                instance.recycle(chunk)
                for (frame in frames) {
                    processPitchFrame(frame)
                }
            }
        } finally {
            if (capture === instance) capture = null
        }
    }

    /**
     * Applies one pitch frame of the measurement engine: a null frame
     * (silence or unvoiced) switches the status to silence, a valid one is
     * resolved to the target and written to the state (see
     * [applyMeasuredFrequency]).
     */
    private fun processPitchFrame(frame: PitchFrame) {
        val frequency = frame.frequencyHz
        if (frequency == null) {
            _measurement.update { it.copy(status = TunerStatus.Silence) }
            return
        }
        applyMeasuredFrequency(frequency, _uiState.value)
    }

    /**
     * Writes a measured frequency to the measurement state: resolves the
     * target and the tuning note index from the same state snapshot,
     * derives the status from the in-tune threshold and plays the
     * confirmation beep when the frame enters the in-tune status and the
     * sound is enabled. The beep is played asynchronously, without blocking
     * the measurement loop.
     */
    private fun applyMeasuredFrequency(measured: Float, state: TunerUiState) {
        val target = resolveTarget(measured, state)
        val inTune = state.settings.isInTune(target.centsOffset)
        val status = if (inTune) TunerStatus.InTune else TunerStatus.Tracking
        val enteredInTune = inTune && _measurement.value.status != TunerStatus.InTune
        val tuningNoteIndex = resolveTuningNoteIndex(state, measured)
        _measurement.update {
            it.copy(
                centsOffset = target.centsOffset,
                currentFrequency = measured,
                targetNote = target.note?.label,
                targetFrequency = target.frequency,
                status = status,
                tuningNoteIndex = tuningNoteIndex,
            )
        }
        if (enteredInTune && state.settings.soundOnHit) {
            signal.playHitBeep()
        }
    }

    /**
     * Resolves the index of the current target among the notes of the
     * selected tuning. Must be called with the same state snapshot and
     * frequency as [resolveTarget], so the returned index always points at
     * the very entry the target was resolved from.
     *
     * @param state Snapshot the target is resolved against.
     * @param frequency Frequency the target was resolved from in hertz.
     * @return Index within `selectedTuning.notes`, or `null` outside the
     * [TunerMode.AutoByTuning] mode, without a selected tuning or when the
     * tuning contains no notes.
     */
    private fun resolveTuningNoteIndex(state: TunerUiState, frequency: Float): Int? {
        val settings = state.settings
        if (settings.mode != TunerMode.AutoByTuning) return null
        val tuning = state.selectedTuning ?: return null
        return tuningNoteIndexOf(frequency, settings.a4Reference, tuning)
    }

    /**
     * Cancels the measurement and releases the microphone resources, then
     * flushes the final state to the store: the last debounced save would
     * otherwise be cancelled together with [viewModelScope], losing the
     * most recent user edit. The flush runs on [persistScope], which
     * outlives the ViewModel, so the write completes after clearing.
     */
    override fun onCleared() {
        captureJob?.cancel()
        capture?.stop()
        signal.cancel()
        persistJob?.cancel()
        if (storeReady) {
            val state = _uiState.value
            val customTunings = state.tunings.filterNot { it.isPreset }
            persistScope.launch(NonCancellable) { store.save(state.settings, customTunings) }
        }
        super.onCleared()
    }

    /**
     * Resolves the target pitch for a measured frequency per the active
     * mode. In the chromatic mode the nearest equal-temperament note is
     * used; in the automatic mode the nearest note of the selected tuning
     * (falling back to the chromatic resolution when no tuning is selected
     * or the tuning is empty).
     */
    private fun resolveTarget(frequency: Float, state: TunerUiState): PitchTarget {
        val settings = state.settings
        return when (settings.mode) {
            TunerMode.Chromatic -> nearestChromatically(frequency, settings.a4Reference)

            TunerMode.AutoByTuning -> {
                val tuning = state.selectedTuning
                tuning?.let { nearestInTuning(frequency, settings.a4Reference, it) }
                    ?: nearestChromatically(frequency, settings.a4Reference)
            }
        }
    }

    private companion object {
        /** Poll interval of the microphone permission while it is denied. */
        const val PERMISSION_POLL_MS = 2_000L

        /** Poll interval while the app is hidden (capture inactive). */
        const val PAUSED_POLL_MS = 200L

        /** Pause before restarting the capture after a device error. */
        const val CAPTURE_RESTART_MS = 1_000L
    }
}
