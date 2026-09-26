package org.lisdev.tunekit.features.tuner

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.lisdev.tunekit.core.audio.AudioCapture
import org.lisdev.tunekit.core.audio.AudioSignal
import org.lisdev.tunekit.core.music.PitchTarget
import org.lisdev.tunekit.core.music.Tuning
import org.lisdev.tunekit.core.music.TuningNote
import org.lisdev.tunekit.core.music.TuningPreset
import org.lisdev.tunekit.core.music.nearestChromatically
import org.lisdev.tunekit.core.music.nearestInTuning
import org.lisdev.tunekit.core.settings.TunerMode
import org.lisdev.tunekit.core.settings.TunerSettings
import org.lisdev.tunekit.core.settings.createTunerStore
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds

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
 * @property visible Whether the editor overlay is shown.
 * @property tuningId Identifier of the tuning being edited; `null` when a
 * new tuning is being created.
 * @property name Current value of the tuning name field.
 * @property notes Current list of tuning notes of the draft.
 */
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
 * @property settings Persistent tuner settings.
 * @property tunings Available tunings: presets followed by custom ones.
 * @property tuningPickerVisible Whether the tuning list overlay is shown.
 * @property editor Draft state of the tuning editor overlay.
 */
data class TunerUiState(
    val settings: TunerSettings = TunerSettings(),
    val tunings: List<Tuning> = Tuning.presets(),
    val tuningPickerVisible: Boolean = false,
    val editor: TuningEditorState = TuningEditorState(),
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
data class TunerMeasurementState(
    val centsOffset: Float = 0f,
    val currentFrequency: Float = 440f,
    val targetNote: String? = "A4",
    val targetFrequency: Float = 440f,
    val status: TunerStatus = TunerStatus.Silence,
    val tuningNoteIndex: Int? = null,
)

/** Reference note used by the mock data generator. */
private data class MockTarget(val note: String, val frequency: Float)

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
 * or against the selected tuning). When the capture cannot be started
 * (microphone missing or the permission denied, e.g. on an emulator), the
 * animated mock loop takes over so the screen stays functional.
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

    /** Coroutine running the measurement pipeline (and its fallbacks). */
    private var captureJob: Job? = null

    /** In-flight save of the persisted state; a new save cancels it. */
    private var persistJob: Job? = null

    /** Becomes `true` after the initial load, gating further saves. */
    private var storeReady = false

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
        _uiState.update { state ->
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
        _uiState.update { state ->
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

    /** Applies a transformation to the settings kept in the state. */
    private fun updateSettings(transform: (TunerSettings) -> TunerSettings) {
        _uiState.update { it.copy(settings = transform(it.settings)) }
        requestPersist()
    }

    /**
     * Restores the persisted settings and custom tunings once, at start.
     * A missing, unreadable or corrupted store keeps the defaults; the
     * store is marked ready either way so that saves never overwrite the
     * stored document with defaults before the load has finished.
     */
    private fun loadPersistedState() {
        viewModelScope.launch {
            val persisted = runCatching { store.load() }.getOrNull()
            if (persisted == null) {
                storeReady = true
                return@launch
            }
            _uiState.update { state ->
                state.copy(
                    settings = persisted.settings,
                    tunings = Tuning.presets() + persisted.customTunings,
                )
            }
            storeReady = true
        }
    }

    /**
     * Schedules saving the current settings and custom tunings; an in-flight
     * save is cancelled so the latest state always wins. Does nothing until
     * the store is loaded and ignores backend failures, which never get in
     * the way of the tool.
     */
    private fun requestPersist() {
        if (!storeReady) return
        persistJob?.cancel()
        persistJob = viewModelScope.launch {
            val state = _uiState.value
            val customTunings = state.tunings.filterNot { it.isPreset }
            runCatching { store.save(state.settings, customTunings) }
        }
    }

    /** Generates a unique identifier for a newly created custom tuning. */
    private fun newCustomTuningId(): String =
        "custom-${Random.nextLong().toString(16)}"

    /**
     * Starts the measurement: runs the real capture pipeline on
     * [Dispatchers.Default] with a limited number of startup attempts and
     * falls back to the mock loop when the capture cannot be started.
     */
    private fun startMeasurement() {
        captureJob = viewModelScope.launch(Dispatchers.Default) {
            val started = runCaptureWithRetries()
            if (!started && currentCoroutineContext().isActive) {
                startMockMeasurement()
            }
        }
    }

    /**
     * Attempts to run the real capture pipeline up to
     * [CAPTURE_START_ATTEMPTS] times. A failed attempt (an exception or an
     * ended stream) is retried after [CAPTURE_RETRY_MS], which covers the
     * window between the app start and the user granting the microphone
     * permission.
     *
     * @return `true` while the pipeline is running; `false` when all
     * attempts failed. The cancellation of the caller is rethrown.
     */
    private suspend fun runCaptureWithRetries(): Boolean {
        repeat(CAPTURE_START_ATTEMPTS) { attempt ->
            try {
                runCaptureLoop()
                // The stream ended on its own (e.g. a read error): fail.
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Startup failed (no permission, no microphone): retry.
            }
            if (attempt < CAPTURE_START_ATTEMPTS - 1) {
                delay(CAPTURE_RETRY_MS)
            }
        }
        return false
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
            instance.start().collect { chunk ->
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

    /** Cancels the measurement and releases the microphone resources. */
    override fun onCleared() {
        captureJob?.cancel()
        capture?.stop()
        super.onCleared()
    }

    /**
     * Runs an endless mock measurement loop. Every [FRAME_DELAY_MS] the
     * measurement part of the state is recomputed: cents sweep sinusoidally
     * for [SWEEP_SECONDS], then hold inside the threshold for
     * [IN_TUNE_HOLD_SECONDS], then go silent for [SILENCE_SECONDS]. The
     * target is resolved from the measured frequency per the active mode.
     * The mock base target advances once per full cycle. Entering the
     * in-tune status plays the confirmation beep exactly like the real
     * pipeline, so the sound switch works without a microphone.
     */
    private fun startMockMeasurement() {
        viewModelScope.launch {
            var elapsed = 0.0
            var cycleIndex = 0
            var lastCents = 0f
            var baseFrequency = MOCK_TARGETS.first().frequency
            while (true) {
                delay(FRAME_DELAY_MS.milliseconds)
                elapsed += FRAME_DELAY_MS / 1000.0

                val cycleLength = SWEEP_SECONDS + IN_TUNE_HOLD_SECONDS + SILENCE_SECONDS
                val currentCycle = (elapsed / cycleLength).toInt()
                if (currentCycle > cycleIndex) {
                    cycleIndex = currentCycle
                    baseFrequency = MOCK_TARGETS[cycleIndex % MOCK_TARGETS.size].frequency
                }
                val phase = elapsed % cycleLength
                val isSilent = phase >= SWEEP_SECONDS + IN_TUNE_HOLD_SECONDS
                val cents = when {
                    phase < SWEEP_SECONDS -> {
                        (MAX_SWEEP_CENTS * sin(2.0 * PI * phase / SWEEP_SECONDS)).toFloat()
                    }

                    isSilent -> lastCents

                    else -> {
                        (IN_TUNE_SWING_CENTS * sin(phase * IN_TUNE_SWING_SPEED)).toFloat()
                    }
                }
                if (!isSilent) {
                    lastCents = cents
                }
                val measuredFrequency = baseFrequency * 2.0.pow(cents / 1200.0).toFloat()

                if (isSilent) {
                    _measurement.update { it.copy(status = TunerStatus.Silence) }
                } else {
                    applyMeasuredFrequency(measuredFrequency, _uiState.value)
                }
            }
        }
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
        /** Number of capture start attempts before the mock fallback. */
        const val CAPTURE_START_ATTEMPTS = 3

        /** Delay between capture start attempts, milliseconds. */
        const val CAPTURE_RETRY_MS = 2_000L

        /** Delay between mock state updates, ~30 FPS. */
        const val FRAME_DELAY_MS = 33L

        /** Duration of the sinusoidal sweep across the scale, seconds. */
        const val SWEEP_SECONDS = 9.0

        /** Duration of the hold inside the hit threshold, seconds. */
        const val IN_TUNE_HOLD_SECONDS = 3.0

        /** Duration of the silence phase, seconds. */
        const val SILENCE_SECONDS = 2.0

        /** Amplitude of the sweep in cents (±45 c of the ±50 c scale). */
        const val MAX_SWEEP_CENTS = 45.0

        /** Small oscillation applied while holding inside the threshold. */
        const val IN_TUNE_SWING_CENTS = 2.5

        /** Angular speed of the in-tune oscillation. */
        const val IN_TUNE_SWING_SPEED = 8.0

        /** Rotating mock targets: note and reference frequency in hertz. */
        val MOCK_TARGETS = listOf(
            MockTarget("A4", 440.00f),
            MockTarget("E5", 659.26f),
            MockTarget("G3", 196.00f),
            MockTarget("D4", 293.66f),
            MockTarget("B3", 246.94f),
            MockTarget("E2", 82.41f),
        )
    }
}