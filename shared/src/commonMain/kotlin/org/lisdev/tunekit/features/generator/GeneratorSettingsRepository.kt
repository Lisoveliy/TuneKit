package org.lisdev.tunekit.features.generator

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
import org.lisdev.tunekit.core.settings.GeneratorLoadResult
import org.lisdev.tunekit.core.settings.GeneratorSettings
import org.lisdev.tunekit.core.settings.GeneratorStore
import org.lisdev.tunekit.core.settings.createGeneratorStore

/**
 * Shared state holder of the frequency generator settings.
 *
 * One process-wide instance backs both the global settings reset and the
 * generator screen, so a reset performed in the global settings screen is
 * seen immediately by the generator. The repository owns the persistence
 * gate: settings are restored from [GeneratorStore] once at start and saved
 * on changes after a short trailing debounce. Edits made before the initial
 * load finishes are buffered and replayed over the loaded snapshot, so early
 * user actions are never lost. A failed load permanently disables saves, so
 * the in-memory defaults can never overwrite a possibly intact stored
 * document.
 *
 * @param store Persistent backend of the generator settings.
 * @param persistScope Scope of the persistence writes; it must outlive the
 * screen so the final flush still completes.
 */
internal class GeneratorSettingsRepository(
    private val store: GeneratorStore,
    private val persistScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {

    private val _settings = MutableStateFlow(GeneratorSettings())

    /** Current generator settings. */
    val settings: StateFlow<GeneratorSettings> = _settings.asStateFlow()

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
    private val pendingMutations = mutableListOf<(GeneratorSettings) -> GeneratorSettings>()

    /** In-flight save of the persisted state; a new save cancels it. */
    private var persistJob: Job? = null

    /**
     * Restores the persisted settings once, at start. Subsequent calls
     * return immediately, so the settings screen and the generator screen can
     * both request the load of the shared repository. A fresh store
     * ([GeneratorLoadResult.Empty]) keeps the defaults; mutations buffered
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
            GeneratorLoadResult.Error
        }
        val current = _settings.value
        val restored = when (result) {
            is GeneratorLoadResult.Loaded -> result.settings
            GeneratorLoadResult.Empty, GeneratorLoadResult.Error -> current
        }
        var next = restored
        for (mutation in pendingMutations) {
            next = mutation(next)
        }
        val hadPending = pendingMutations.isNotEmpty()
        pendingMutations.clear()
        _settings.value = next
        loadComplete = true
        if (result != GeneratorLoadResult.Error) {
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
    fun update(transform: (GeneratorSettings) -> GeneratorSettings) {
        if (!loadComplete) {
            pendingMutations += transform
            return
        }
        _settings.update(transform)
        requestPersist()
    }

    /**
     * Restores the factory defaults of the frequency generator. The snapshot
     * is persisted like any other mutation, buffered while the initial store
     * load is still in flight.
     */
    fun resetToDefaults() {
        update { GeneratorSettings() }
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
 * Process-wide generator settings repository shared by the global settings
 * screen and the generator screen. Lazy so the platform store is only created
 * when the settings are actually used.
 */
internal object GeneratorSettingsGraph {

    /** Shared generator settings repository. */
    val repository: GeneratorSettingsRepository by lazy {
        GeneratorSettingsRepository(store = createGeneratorStore())
    }
}

/**
 * Trailing debounce of the generator settings writes: rapid repeated changes
 * are coalesced into a single store save. An abrupt process termination
 * inside the window can lose the last edit; the regular ViewModel clear path
 * calls [GeneratorSettingsRepository.flush] to cover normal exits.
 */
internal const val PERSIST_DEBOUNCE_MS = 300L
