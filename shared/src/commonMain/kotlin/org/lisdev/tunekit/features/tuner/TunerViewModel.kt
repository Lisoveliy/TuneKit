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
import org.lisdev.tunekit.core.dsp.Yin
import org.lisdev.tunekit.core.music.PitchTarget
import org.lisdev.tunekit.core.music.Tuning
import org.lisdev.tunekit.core.music.TuningNote
import org.lisdev.tunekit.core.music.TuningPreset
import org.lisdev.tunekit.core.music.centsBetween
import org.lisdev.tunekit.core.music.nearestChromatically
import org.lisdev.tunekit.core.music.nearestInTuning
import org.lisdev.tunekit.core.settings.TunerMode
import org.lisdev.tunekit.core.settings.TunerSettings
import org.lisdev.tunekit.core.settings.createTunerStore
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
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
 * @property centsOffset Current deviation from the target in cents.
 * @property currentFrequency Currently measured frequency in hertz.
 * @property targetNote Display name of the target note, e.g. `A4`; `null`
 * when the target is defined by an explicit frequency in the tuning.
 * @property targetFrequency Reference frequency of the target in hertz.
 * @property status Current measurement status.
 * @property settings Persistent tuner settings.
 * @property tunings Available tunings: presets followed by custom ones.
 * @property tuningPickerVisible Whether the tuning list overlay is shown.
 * @property editor Draft state of the tuning editor overlay.
 * @property tuningNoteIndex Index of the current target within the notes
 * of the selected tuning; `null` when the target is not resolved against
 * a tuning (chromatic mode, no tuning selected) or no tuning entry
 * matches. Keeps the value of the last measurement while silent.
 */
data class TunerUiState(
    val centsOffset: Float = 0f,
    val currentFrequency: Float = 440f,
    val targetNote: String? = "A4",
    val targetFrequency: Float = 440f,
    val status: TunerStatus = TunerStatus.Silence,
    val settings: TunerSettings = TunerSettings(),
    val tunings: List<Tuning> = Tuning.presets(),
    val tuningPickerVisible: Boolean = false,
    val editor: TuningEditorState = TuningEditorState(),
    val tuningNoteIndex: Int? = null,
) {

    /** Tuning currently selected in [settings], resolved from [tunings]. */
    val selectedTuning: Tuning?
        get() = tunings.firstOrNull { it.id == settings.selectedTuningId }
}

/** Reference note used by the mock data generator. */
private data class MockTarget(val note: String, val frequency: Float)

/**
 * ViewModel of the tuner screen. Exposes the measurement [TunerUiState]
 * through a [StateFlow], holds the tuner settings along with the available
 * tunings and persists them. Settings and user-defined tunings are restored
 * from the created [org.lisdev.tunekit.core.settings.TunerStore] on start
 * and saved on every change; the editor draft stays transient.
 *
 * The measurement part of the state is driven by the real audio pipeline:
 * microphone capture ([AudioCapture]) is buffered into a sliding YIN
 * window, the pitch is estimated with [Yin] on [Dispatchers.Default] and
 * the target is resolved per the active mode (chromatically or against the
 * selected tuning). When the capture cannot be started (microphone missing
 * or the permission denied, e.g. on an emulator), the animated mock loop
 * takes over so the screen stays functional.
 */
class TunerViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(TunerUiState())
    val uiState: StateFlow<TunerUiState> = _uiState.asStateFlow()

    private val yin = Yin()

    private val signal = AudioSignal()

    /**
     * Last smoothed frequency estimate of the live pipeline; `null` until
     * the first valid frame and after every silence/unvoiced frame.
     */
    private var smoothedFrequency: Float? = null

    /** Consecutive live frames rejected by the octave guard. */
    private var outlierStreak = 0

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
     * is cancelled. Chunks are buffered into a sliding [Yin] window; every
     * time the window is full the frame is analyzed and the loop advances
     * by [ANALYSIS_HOP] samples. When the loop exits normally (e.g. a read
     * error ended the stream), it returns to the caller, which may retry.
     */
    private suspend fun runCaptureLoop() {
        val instance = AudioCapture()
        capture = instance
        try {
            val window = FloatArray(Yin.DEFAULT_WINDOW_SIZE)
            var fill = 0
            instance.start().collect { chunk ->
                fill = appendChunk(window, fill, chunk)
                if (fill < window.size) return@collect
                processWindow(window.copyOf())
                window.copyInto(window, 0, ANALYSIS_HOP, window.size)
                fill = window.size - ANALYSIS_HOP
            }
        } finally {
            if (capture === instance) capture = null
        }
    }

    /**
     * Appends a chunk to the sliding window, dropping the oldest samples
     * when they would overflow the window.
     *
     * @return The new number of valid samples in the window.
     */
    private fun appendChunk(window: FloatArray, fill: Int, chunk: FloatArray): Int {
        if (chunk.isEmpty()) return fill
        if (chunk.size >= window.size) {
            chunk.copyInto(window, 0, chunk.size - window.size, chunk.size)
            return window.size
        }
        if (fill + chunk.size <= window.size) {
            chunk.copyInto(window, fill)
            return fill + chunk.size
        }
        val keep = window.size - chunk.size
        window.copyInto(window, 0, fill - keep, fill)
        chunk.copyInto(window, keep)
        return window.size
    }

    /**
     * Analyzes one window of captured audio: a low RMS marks the frame as
     * silence, otherwise the YIN estimate is smoothed (see
     * [smoothFrequency]) and resolved to the target; the resolution and
     * the target index always use the same snapshot of the state. The
     * smoothing is dropped on a silent or unvoiced frame so the next tone
     * starts from a fresh estimate. When the frame enters the in-tune
     * status and the sound is enabled, the confirmation beep is played
     * (asynchronously, without blocking the capture loop).
     */
    private fun processWindow(samples: FloatArray) {
        if (rms(samples) < SILENCE_RMS_THRESHOLD) {
            resetSmoothing()
            _uiState.update { it.copy(status = TunerStatus.Silence) }
            return
        }
        val frequency = yin.findPitch(samples, SAMPLE_RATE)
        if (frequency == null) {
            resetSmoothing()
            _uiState.update { it.copy(status = TunerStatus.Silence) }
            return
        }
        val smoothed = smoothFrequency(frequency)
        val state = _uiState.value
        val target = resolveTarget(smoothed, state)
        val inTune = state.settings.isInTune(target.centsOffset)
        val status = if (inTune) TunerStatus.InTune else TunerStatus.Tracking
        val enteredInTune = inTune && state.status != TunerStatus.InTune
        val tuningNoteIndex = resolveTuningNoteIndex(state, smoothed)
        _uiState.update {
            it.copy(
                centsOffset = target.centsOffset,
                currentFrequency = smoothed,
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

    /** Drops the smoothing state after silence or a failed estimate. */
    private fun resetSmoothing() {
        smoothedFrequency = null
        outlierStreak = 0
    }

    /**
     * Smooths a raw YIN estimate with an exponential moving average (EMA)
     * so the displayed pitch does not jump between the frames: the raw
     * estimate of a single frame contributes only [FREQUENCY_SMOOTHING_ALPHA],
     * reaching ~95% of a step in about seven frames (~0.3 s at
     * [SAMPLE_RATE] / [ANALYSIS_HOP] frames per second).
     *
     * A typical YIN octave error shows up as a sudden jump of about
     * `1200` cents in both directions. When the estimate deviates from the
     * smoothed pitch by more than [OCTAVE_GUARD_CENTS], the smoothed value
     * is frozen instead of being dragged towards the outlier; a sustained
     * jump (e.g. the player moved to another string) re-seeds the smoother
     * after [OCTAVE_GUARD_STREAK] consecutive outliers.
     *
     * @param measured Frequency estimated for the current frame in hertz.
     * @return Smoothed frequency in hertz.
     */
    private fun smoothFrequency(measured: Float): Float {
        val previous = smoothedFrequency
        val smoothed = if (previous == null) {
            measured
        } else if (abs(centsBetween(measured, previous)) > OCTAVE_GUARD_CENTS) {
            outlierStreak += 1
            if (outlierStreak >= OCTAVE_GUARD_STREAK) measured else previous
        } else {
            outlierStreak = 0
            FREQUENCY_SMOOTHING_ALPHA * measured + (1f - FREQUENCY_SMOOTHING_ALPHA) * previous
        }
        smoothedFrequency = smoothed
        return smoothed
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
     * Root mean square of the samples, used as the silence/level gate.
     *
     * @return RMS of the given frame in the `0f..1f` scale.
     */
    private fun rms(samples: FloatArray): Float {
        var sum = 0.0
        for (sample in samples) {
            sum += sample.toDouble() * sample
        }
        return sqrt(sum / samples.size).toFloat()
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

                val state = _uiState.value
                val target = resolveTarget(measuredFrequency, state)
                val status = when {
                    isSilent -> TunerStatus.Silence
                    state.settings.isInTune(target.centsOffset) -> TunerStatus.InTune
                    else -> TunerStatus.Tracking
                }
                val tuningNoteIndex = resolveTuningNoteIndex(state, measuredFrequency)

                _uiState.update {
                    it.copy(
                        centsOffset = target.centsOffset,
                        currentFrequency = measuredFrequency,
                        targetNote = target.note?.label,
                        targetFrequency = target.frequency,
                        status = status,
                        tuningNoteIndex = tuningNoteIndex,
                    )
                }
                val enteredInTune = status == TunerStatus.InTune && state.status != TunerStatus.InTune
                if (enteredInTune && state.settings.soundOnHit) {
                    signal.playHitBeep()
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
        /** Sample rate of the captured audio in hertz. */
        const val SAMPLE_RATE = 44_100

        /** RMS gate: windows below this level are treated as silence. */
        const val SILENCE_RMS_THRESHOLD = 0.005f

        /** Sliding window hop in samples: half of the YIN window. */
        const val ANALYSIS_HOP = Yin.DEFAULT_WINDOW_SIZE / 2

        /**
         * EMA mixing factor applied to the measured frequency per frame.
         * `0.35` keeps the marker noticeably calmer than the raw ~5 c
         * YIN jitter while still reaching a new pitch within ~0.3 s.
         */
        const val FREQUENCY_SMOOTHING_ALPHA = 0.35f

        /**
         * Octave guard in cents: a raw estimate farther than half an
         * octave from the smoothed pitch is treated as a YIN octave error
         * and frozen out instead of being mixed in.
         */
        const val OCTAVE_GUARD_CENTS = 600f

        /** Consecutive guarded outliers after which a new pitch wins. */
        const val OCTAVE_GUARD_STREAK = 2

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