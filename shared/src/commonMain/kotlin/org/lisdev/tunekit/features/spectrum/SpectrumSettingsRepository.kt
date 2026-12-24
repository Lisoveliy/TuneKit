package org.lisdev.tunekit.features.spectrum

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
import org.lisdev.tunekit.core.settings.SpectrumLoadResult
import org.lisdev.tunekit.core.settings.SpectrumSettings
import org.lisdev.tunekit.core.settings.SpectrumStore
import org.lisdev.tunekit.core.settings.createSpectrumStore

/**
 * Shared state holder of the spectrum analyzer settings.
 *
 * One process-wide instance backs both the global settings screen section
 * and the future spectrum screen, so edits made in either place are seen
 * immediately by the other. The repository owns the persistence gate:
 * settings are restored from [SpectrumStore] once at start and saved on
 * changes after a short trailing debounce. Edits made before the initial
 * load finishes are buffered and replayed over the loaded snapshot, so early
 * user actions are never lost. A failed load permanently disables saves, so
 * the in-memory defaults can never overwrite a possibly intact stored
 * document.
 *
 * @param store Persistent backend of the spectrum settings.
 * @param persistScope Scope of the persistence writes; it must outlive the
 * screen so the final flush still completes.
 */
internal class SpectrumSettingsRepository(
    private val store: SpectrumStore,
    private val persistScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {

    private val _settings = MutableStateFlow(SpectrumSettings())

    /** Current spectrum settings. */
    val settings: StateFlow<SpectrumSettings> = _settings.asStateFlow()

    /** Whether the initial load has been started; makes [load] idempotent. */
    private var loadStarted = false

    /** Whether the initial store load has finished, with any outcome. */
    private var loadComplete = false

    /** Whether saves may be written to the store. */
    private var canPersist = false

    /**
     * Persistent mutations made before the initial load finished; replayed
     * over the persisted snapshot once it arrives.
     */
    private val pendingMutations = mutableListOf<(SpectrumSettings) -> SpectrumSettings>()

    /** In-flight save of the persisted state; a new save cancels it. */
    private var persistJob: Job? = null

    /**
     * Restores the persisted settings once, at start. Subsequent calls
     * return immediately, so the settings screen and the spectrum screen can
     * both request the load of the shared repository. A fresh store
     * ([SpectrumLoadResult.Empty]) keeps the defaults; mutations buffered
     * while the load was in flight are replayed over the final snapshot. A
     * failed read leaves the gate closed forever: subsequent saves never
     * overwrite a document that may still be intact, while the UI keeps
     * working in memory.
     */
    suspend fun load() {
        if (loadStarted) return
        loadStarted = true
        val result = try {
            store.load()
        } catch (e: CancellationException) {
            // The load did not finish: allow a later caller (e.g. the next
            // ViewModel after the activity was recreated) to retry it instead
            // of leaving the shared repository permanently unloaded.
            loadStarted = false
            throw e
        } catch (_: Exception) {
            SpectrumLoadResult.Error
        }
        val current = _settings.value
        val restored = when (result) {
            is SpectrumLoadResult.Loaded -> result.settings
            SpectrumLoadResult.Empty, SpectrumLoadResult.Error -> current
        }
        var next = restored
        for (mutation in pendingMutations) {
            next = mutation(next)
        }
        val hadPending = pendingMutations.isNotEmpty()
        pendingMutations.clear()
        _settings.value = next
        loadComplete = true
        if (result != SpectrumLoadResult.Error) {
            canPersist = true
        }
        if (hadPending && canPersist) {
            requestPersist()
        }
    }

    /**
     * Applies a transformation to the persistent settings.
     *
     * @param transform Transformation of the settings.
     */
    fun update(transform: (SpectrumSettings) -> SpectrumSettings) {
        if (!loadComplete) {
            pendingMutations += transform
            return
        }
        _settings.update(transform)
        requestPersist()
    }

    /**
     * Restores the factory defaults of the spectrum analyzer. The snapshot
     * is persisted like any other mutation, buffered while the initial store
     * load is still in flight.
     */
    fun resetToDefaults() {
        update { SpectrumSettings() }
    }

    /**
     * Cancels the in-flight debounced save and flushes the latest settings on
     * [persistScope]. The write is non-cancellable so it completes after the
     * owner of the repository is cleared.
     */
    fun flush() {
        if (!canPersist) return
        persistJob?.cancel()
        val snapshot = _settings.value
        persistScope.launch(NonCancellable) {
            store.save(snapshot)
        }
    }

    /**
     * Schedules a debounced save of the current settings on [persistScope].
     * Every new request resets the [PERSIST_DEBOUNCE_MS] timer, so rapid
     * repeated changes produce one write instead of a write per change; the
     * latest state always wins. Does nothing while the gate is closed and
     * never throws: the store resolves its own failures to a no-op.
     */
    private fun requestPersist() {
        if (!canPersist) return
        persistJob?.cancel()
        persistJob = persistScope.launch {
            delay(PERSIST_DEBOUNCE_MS)
            store.save(_settings.value)
        }
    }
}

/**
 * Process-wide spectrum settings repository shared by the global settings
 * screen and the future spectrum screen. Lazy so the platform store is only
 * created when the settings are actually used.
 */
internal object SpectrumSettingsGraph {

    /** Shared spectrum settings repository. */
    val repository: SpectrumSettingsRepository by lazy {
        SpectrumSettingsRepository(store = createSpectrumStore())
    }
}

/**
 * Trailing debounce of the spectrum settings writes: rapid repeated changes
 * are coalesced into a single store save. An abrupt process termination
 * inside the window can lose the last edit; the regular ViewModel clear
 * path calls [SpectrumSettingsRepository.flush] to cover normal exits.
 */
internal const val PERSIST_DEBOUNCE_MS = 300L
