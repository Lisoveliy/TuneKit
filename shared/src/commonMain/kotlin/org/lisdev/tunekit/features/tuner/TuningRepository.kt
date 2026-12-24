package org.lisdev.tunekit.features.tuner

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
import kotlinx.coroutines.launch
import org.lisdev.tunekit.core.audio.MicrophonePermissionStatus
import org.lisdev.tunekit.core.music.Tuning
import org.lisdev.tunekit.core.music.TuningNote
import org.lisdev.tunekit.core.music.TuningPreset
import org.lisdev.tunekit.core.settings.TunerLoadResult
import org.lisdev.tunekit.core.settings.TunerSettings
import org.lisdev.tunekit.core.settings.TunerStore
import kotlin.uuid.Uuid

/**
 * State holder of the tuner settings, tunings, editor draft and the
 * measurement-independent UI state.
 *
 * The repository owns the persistence gate: settings and custom tunings are
 * restored from [TunerStore] once at start and saved on persistent changes
 * after a short trailing debounce. Edits made before the initial load
 * finishes are buffered and replayed over the loaded snapshot, so early
 * user actions are never lost.
 * A failed load permanently disables saves, so the in-memory defaults can
 * never overwrite a possibly intact stored document.
 *
 * The measurement pipeline is not part of this class: it only reads
 * [state] and reports the microphone permission.
 *
 * @param store Persistent backend of the settings and custom tunings.
 * @param persistScope Scope of the persistence writes; it must outlive the
 * screen so the final flush still completes.
 * @param newTuningId Generates an identifier for a newly created tuning.
 */
internal class TuningRepository(
    private val store: TunerStore,
    private val persistScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val newTuningId: () -> String = { "custom-${Uuid.random()}" },
) {

    private val _state = MutableStateFlow(TunerUiState())

    /** Current measurement-independent state of the tuner. */
    val state: StateFlow<TunerUiState> = _state.asStateFlow()

    private val gate = TunerPersistenceGate()

    /**
     * Persistent mutations made before the initial load finished; replayed
     * over the persisted snapshot once it arrives.
     */
    private val pendingMutations = PendingStateMutations<TunerUiState>()

    /** In-flight save of the persisted state; a new save cancels it. */
    private var persistJob: Job? = null

    /** Whether the initial load has been started; makes [load] idempotent. */
    private var loadStarted = false

    /**
     * Restores the persisted settings and custom tunings once, at start.
     * Settings and tunings take [TunerLoadResult.Loaded]; a fresh store
     * ([TunerLoadResult.Empty]) keeps the defaults. Mutations buffered
     * while the load was in flight are replayed over the final snapshot.
     * A failed read leaves the gate closed forever: subsequent saves never
     * overwrite a document that may still be intact, while the UI keeps
     * working in memory. Subsequent calls return immediately, so the shared
     * process-wide repository can be loaded by both the tuner and the
     * spectrum analyzer; a cancelled load resets the flag so a later caller
     * can retry it.
     */
    suspend fun load() {
        if (loadStarted) return
        loadStarted = true
        val result = try {
            store.load()
        } catch (e: CancellationException) {
            loadStarted = false
            throw e
        } catch (_: Exception) {
            TunerLoadResult.Error
        }
        val current = _state.value
        val restored = when (result) {
            is TunerLoadResult.Loaded -> current.copy(
                settings = result.state.settings,
                tunings = Tuning.presets() + result.state.customTunings.filterNot {
                    it.isPreset || TuningPreset.fromId(it.id) != null
                },
            )

            TunerLoadResult.Empty, TunerLoadResult.Error -> current
        }
        _state.value = pendingMutations.replay(restored)
        val hadPending = pendingMutations.hasPending
        pendingMutations.clear()
        gate.onLoadResult(result)
        if (hadPending && gate.canPersist) {
            requestPersist()
        }
    }

    /**
     * Applies a transformation to the persistent settings.
     *
     * @param transform Transformation of the settings.
     */
    fun updateSettings(transform: (TunerSettings) -> TunerSettings) {
        mutatePersistent { it.copy(settings = transform(it.settings)) }
    }

    /**
     * Shows or hides the tuning list overlay.
     *
     * @param visible New visibility of the overlay.
     */
    fun setTuningPickerVisible(visible: Boolean) {
        _state.update { it.copy(tuningPickerVisible = visible) }
    }

    /**
     * Selects a tuning, closes the tuning list and persists the settings.
     *
     * @param tuningId Identifier of the tuning to select.
     */
    fun selectTuning(tuningId: String) {
        _state.update { it.copy(tuningPickerVisible = false) }
        mutatePersistent { it.copy(settings = it.settings.copy(selectedTuningId = tuningId)) }
    }

    /** Closes the tuning list and opens the editor for a new tuning. */
    fun startNewTuning() {
        _state.update {
            it.copy(
                tuningPickerVisible = false,
                editor = TuningEditorState(visible = true),
            )
        }
    }

    /**
     * Closes the tuning list and opens the editor with the contents of the
     * given custom tuning. Built-in presets cannot be edited: a preset
     * identifier leaves the state unchanged.
     *
     * @param tuningId Identifier of the custom tuning to edit.
     */
    fun editTuning(tuningId: String) {
        val tuning = _state.value.tunings.firstOrNull { it.id == tuningId } ?: return
        if (tuning.isPreset || TuningPreset.fromId(tuningId) != null) return
        _state.update {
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
        _state.update { it.copy(editor = TuningEditorState()) }
    }

    /**
     * Updates the name field of the editor draft.
     *
     * @param name New value of the name field.
     */
    fun updateEditorName(name: String) {
        _state.update { it.copy(editor = it.editor.withName(name)) }
    }

    /**
     * Appends a tuning note to the editor draft.
     *
     * @param entry Tuning note to append.
     */
    fun addTuningNote(entry: TuningNote) {
        _state.update { it.copy(editor = it.editor.withAddedNote(entry)) }
    }

    /**
     * Removes a tuning note from the editor draft.
     *
     * @param index Position of the note to remove.
     */
    fun removeTuningNote(index: Int) {
        _state.update { it.copy(editor = it.editor.withRemovedNote(index)) }
    }

    /**
     * Replaces a tuning note in the editor draft.
     *
     * @param index Position of the note to replace.
     * @param entry New tuning note.
     */
    fun replaceTuningNote(index: Int, entry: TuningNote) {
        _state.update { it.copy(editor = it.editor.withReplacedNote(index, entry)) }
    }

    /**
     * Saves the editor draft: updates the existing custom tuning or, when
     * creating, appends a new tuning and selects it. A draft with an empty
     * name, without notes or targeting a built-in preset is discarded.
     */
    fun saveTuningEditor() {
        val saved = _state.value.editor.toTuning(newTuningId) ?: return
        mutatePersistent { it.withSavedTuning(saved) }
    }

    /**
     * Deletes a custom tuning and closes the editor. When the deleted
     * tuning was selected, the selection falls back to the guitar standard
     * preset. Built-in presets cannot be deleted: a preset identifier
     * leaves the state unchanged.
     *
     * @param tuningId Identifier of the tuning to delete.
     */
    fun deleteTuning(tuningId: String) {
        if (TuningPreset.fromId(tuningId) != null) return
        val existing = _state.value.tunings.firstOrNull { it.id == tuningId }
        if (existing?.isPreset == true) return
        mutatePersistent { it.withDeletedTuning(tuningId) }
    }

    /**
     * Restores the factory state of the tool: default settings, preset
     * tunings only (custom tunings are deleted) and closed overlays. The
     * microphone permission status is not a setting and is kept as is.
     * The snapshot is persisted like any other mutation, buffered while the
     * initial store load is still in flight.
     */
    fun resetToDefaults() {
        mutatePersistent { it.withResetToDefaults() }
    }

    /**
     * Updates the microphone permission status reported by the platform.
     * The status is transient and is never persisted.
     *
     * @param status New permission status.
     */
    fun setMicrophonePermission(status: MicrophonePermissionStatus) {
        _state.update { it.copy(microphonePermission = status) }
    }

    /**
     * Cancels the in-flight debounced save and flushes the latest settings
     * and custom tunings on [persistScope]. The write is non-cancellable so
     * it completes after the owner of the repository is cleared.
     */
    fun flush() {
        if (!gate.canPersist) return
        persistJob?.cancel()
        val state = _state.value
        persistScope.launch(NonCancellable) {
            store.save(state.settings, state.customTunings())
        }
    }

    /**
     * Applies a persistent mutation: immediately after the initial load, or
     * buffered while the load is still in flight so the mutation is replayed
     * on top of the persisted snapshot and never lost.
     */
    private fun mutatePersistent(mutation: (TunerUiState) -> TunerUiState) {
        if (!gate.loadComplete) {
            pendingMutations.record(mutation)
            return
        }
        _state.update(mutation)
        requestPersist()
    }

    /**
     * Schedules a debounced save of the current settings and custom tunings
     * on [persistScope]. Every new request resets the [PERSIST_DEBOUNCE_MS]
     * timer, so rapid repeated changes, such as tapping a stepper button
     * several times, produce one write instead of a write per step; the
     * latest state always wins. Does nothing while the gate is closed and
     * never throws: the store resolves its own failures to a no-op.
     */
    private fun requestPersist() {
        if (!gate.canPersist) return
        persistJob?.cancel()
        persistJob = persistScope.launch {
            delay(PERSIST_DEBOUNCE_MS)
            val state = _state.value
            store.save(state.settings, state.customTunings())
        }
    }
}

/**
 * Trailing debounce of the settings writes: rapid repeated changes, such as
 * several stepper taps, are coalesced into a single store save. An abrupt
 * process termination inside the window can lose the last edit; the regular
 * ViewModel clear path calls [TuningRepository.flush] to cover normal exits.
 */
internal const val PERSIST_DEBOUNCE_MS = 300L

/** Custom tunings of the state in display order; presets are not stored. */
private fun TunerUiState.customTunings(): List<Tuning> = tunings.filterNot { it.isPreset }
