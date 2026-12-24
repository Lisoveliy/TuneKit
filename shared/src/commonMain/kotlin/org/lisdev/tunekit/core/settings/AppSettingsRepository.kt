package org.lisdev.tunekit.core.settings

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Process-wide state holder of the application-level settings shared by the
 * settings screen and every tool: interface language, note naming convention
 * and the A4 reference pitch.
 *
 * One process-wide instance backs both the settings screen and every tool
 * screen, so edits made in either place are seen immediately by the others
 * without waiting for the debounced store write. The repository owns the
 * persistence gate: settings are restored from [AppSettingsStore] once at
 * start and saved on changes after a short trailing debounce. Edits made
 * before the initial load finishes are buffered and replayed over the loaded
 * snapshot, so early user actions are never lost. A failed load permanently
 * disables saves, so the in-memory defaults can never overwrite a possibly
 * intact stored document.
 *
 * @param store Persistent backend of the application settings.
 * @param persistScope Scope of the persistence writes; it must outlive the
 * screen so the final flush still completes.
 */
internal class AppSettingsRepository(
    private val store: AppSettingsStore,
    private val persistScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {

    private val _settings = MutableStateFlow(AppSettings())

    /** Current application settings. */
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    /** Serializes the initial load so concurrent callers wait for its outcome. */
    private val loadMutex = Mutex()

    /** Whether the initial store load has finished, with any outcome. */
    private var loadComplete = false

    /** Whether saves may be written to the store. */
    private var canPersist = false

    /**
     * Persistent mutations made before the initial load finished; replayed
     * over the persisted snapshot once it arrives.
     */
    private val pendingMutations = mutableListOf<(AppSettings) -> AppSettings>()

    /** In-flight save of the persisted state; a new save cancels it. */
    private var persistJob: Job? = null

    /**
     * Restores the stored settings once, at start. Subsequent calls return
     * immediately, so the settings screen and every tool can share the load;
     * a caller that arrives while the initial load is still in flight waits
     * for it and observes the loaded state instead of the defaults. Edits
     * buffered while the load was in flight are replayed over the loaded
     * snapshot. A failed read leaves the gate closed forever: later saves
     * never overwrite a document that may still be intact, while the UI
     * keeps working in memory. A cancelled load leaves the repository
     * unloaded, so a later caller retries it.
     */
    suspend fun load() {
        loadMutex.withLock {
            if (loadComplete) return
            val result = try {
                store.load()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                AppSettingsLoadResult.Error
            }
            val loaded = (result as? AppSettingsLoadResult.Loaded)?.settings
            var next = loaded ?: _settings.value
            for (mutation in pendingMutations) {
                next = mutation(next)
            }
            val hadPending = pendingMutations.isNotEmpty()
            pendingMutations.clear()
            _settings.value = next
            loadComplete = true
            canPersist = loaded != null
            if (hadPending && canPersist) {
                requestPersist()
            }
        }
    }

    /**
     * Applies a transformation to the settings: immediately after the initial
     * load, or buffered while the load is still in flight so the mutation is
     * replayed on top of the persisted snapshot and never lost.
     *
     * @param transform Transformation of the settings.
     */
    fun update(transform: (AppSettings) -> AppSettings) {
        if (!loadComplete) {
            pendingMutations += transform
            return
        }
        _settings.update(transform)
        requestPersist()
    }

    /**
     * Restores the A4 reference to [A4Reference.DEFAULT_HZ] while keeping the
     * language and the note naming convention unchanged. The snapshot is
     * persisted like any other mutation, buffered while the initial store
     * load is still in flight.
     */
    fun resetA4ToDefault() {
        update { it.copy(a4Reference = A4Reference.DEFAULT_HZ) }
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
     * Every new request resets the [APP_SETTINGS_DEBOUNCE_MS] timer, so rapid
     * repeated changes, such as tapping a stepper button several times,
     * produce one write instead of a write per change; the latest state
     * always wins. Does nothing while the gate is closed and never throws:
     * the store resolves its own failures to a no-op.
     */
    private fun requestPersist() {
        if (!canPersist) return
        persistJob?.cancel()
        persistJob = persistScope.launch {
            delay(APP_SETTINGS_DEBOUNCE_MS)
            store.save(_settings.value)
        }
    }
}

/**
 * Process-wide application settings repository shared by the settings screen
 * and every tool. Lazy so the platform store is only created when the
 * settings are actually used.
 */
internal object AppSettingsGraph {

    /** Shared application settings repository. */
    val repository: AppSettingsRepository by lazy {
        AppSettingsRepository(store = createAppSettingsStore())
    }

    /**
     * Returns a flow of the live A4 reference pitch that first ensures the
     * shared repository has started its initial load and then emits every
     * change immediately, without waiting for the debounced store write.
     */
    fun observeA4Reference(): Flow<Float> = flow {
        repository.load()
        emitAll(
            repository.settings
                .map { it.a4Reference }
                .distinctUntilChanged(),
        )
    }
}

/**
 * Trailing debounce of the application settings writes: rapid repeated
 * changes are coalesced into a single store save. An abrupt process
 * termination inside the window can lose the last edit; the regular
 * ViewModel clear path calls [AppSettingsRepository.flush] to cover normal
 * exits.
 */
internal const val APP_SETTINGS_DEBOUNCE_MS = 300L
