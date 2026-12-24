package org.lisdev.tunekit.core.settings

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.lisdev.tunekit.core.music.NoteNaming
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Tests for [AppSettingsRepository]: initial load, edits made while the load
 * is in flight, the failed-load write gate, debounced saves, the A4 reset and
 * idempotent shared loading.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AppSettingsRepositoryTest {

    @Test
    fun loadRestoresSettings() = runTest {
        val stored = AppSettings(
            language = AppLanguage.English,
            noteNaming = NoteNaming.Solfeggio,
            a4Reference = 432f,
        )
        val store = FakeAppSettingsStore().apply { loadResult = AppSettingsLoadResult.Loaded(stored) }
        val repository = AppSettingsRepository(store, persistScope = backgroundScope)

        repository.load()

        assertEquals(stored, repository.settings.value)
        assertTrue(store.saves.isEmpty())
    }

    @Test
    fun editsBeforeLoadAreReplayedOverTheLoadedSnapshot() = runTest {
        val store = FakeAppSettingsStore().apply {
            loadResult = AppSettingsLoadResult.Loaded(AppSettings(a4Reference = 432f))
        }
        val repository = AppSettingsRepository(store, persistScope = backgroundScope)

        repository.update { it.increaseA4() }
        assertEquals(A4Reference.DEFAULT_HZ, repository.settings.value.a4Reference)

        repository.load()
        advanceTimeBy(APP_SETTINGS_DEBOUNCE_MS)
        runCurrent()

        assertEquals(433f, repository.settings.value.a4Reference)
        assertEquals(1, store.saves.size)
        assertEquals(433f, store.saves.single().a4Reference)
    }

    @Test
    fun failedLoadNeverWritesOverTheStoredDocument() = runTest {
        val store = FakeAppSettingsStore().apply { loadResult = AppSettingsLoadResult.Error }
        val repository = AppSettingsRepository(store, persistScope = backgroundScope)

        repository.load()
        repository.update { it.copy(a4Reference = 441f) }
        runCurrent()

        assertEquals(441f, repository.settings.value.a4Reference)
        assertTrue(store.saves.isEmpty())

        repository.flush()
        runCurrent()
        assertTrue(store.saves.isEmpty())
        assertEquals(1, store.loadCalls)
    }

    @Test
    fun flushWritesTheLatestSnapshot() = runTest {
        val store = FakeAppSettingsStore()
        val repository = AppSettingsRepository(store, persistScope = backgroundScope)

        repository.load()
        repository.update { it.copy(a4Reference = 441f) }
        runCurrent()
        repository.update { it.copy(a4Reference = 442f) }
        repository.flush()
        runCurrent()

        assertEquals(442f, store.saves.last().a4Reference)
    }

    @Test
    fun rapidEditsAreCoalescedIntoOneDebouncedSave() = runTest {
        val store = FakeAppSettingsStore()
        val repository = AppSettingsRepository(store, persistScope = backgroundScope)
        repository.load()

        repository.update { it.copy(a4Reference = 441f) }
        advanceTimeBy(APP_SETTINGS_DEBOUNCE_MS - 1)
        repository.update { it.copy(a4Reference = 442f) }
        advanceTimeBy(APP_SETTINGS_DEBOUNCE_MS - 1)
        runCurrent()

        assertTrue(store.saves.isEmpty())

        advanceTimeBy(1)
        runCurrent()

        assertEquals(1, store.saves.size)
        assertEquals(442f, store.saves.single().a4Reference)
    }

    @Test
    fun resetA4ToDefaultKeepsLanguageAndNoteNaming() = runTest {
        val stored = AppSettings(
            language = AppLanguage.Russian,
            noteNaming = NoteNaming.Solfeggio,
            a4Reference = 432f,
        )
        val store = FakeAppSettingsStore().apply { loadResult = AppSettingsLoadResult.Loaded(stored) }
        val repository = AppSettingsRepository(store, persistScope = backgroundScope)
        repository.load()

        repository.resetA4ToDefault()
        advanceTimeBy(APP_SETTINGS_DEBOUNCE_MS)
        runCurrent()

        val expected = stored.copy(a4Reference = A4Reference.DEFAULT_HZ)
        assertEquals(expected, repository.settings.value)
        assertEquals(expected, store.saves.single())
    }

    @Test
    fun secondLoadIsIgnoredForTheSharedRepository() = runTest {
        val store = FakeAppSettingsStore()
        val repository = AppSettingsRepository(store, persistScope = backgroundScope)

        repository.load()
        repository.load()

        assertEquals(1, store.loadCalls)
    }

    @Test
    fun concurrentLoadWaitsForTheInFlightLoad() = runTest {
        val gate = CompletableDeferred<Unit>()
        var loadCalls = 0
        val store = object : AppSettingsStore {
            override suspend fun load(): AppSettingsLoadResult {
                loadCalls += 1
                gate.await()
                return AppSettingsLoadResult.Loaded(AppSettings(a4Reference = 432f))
            }

            override suspend fun save(settings: AppSettings) = Unit
        }
        val repository = AppSettingsRepository(store, persistScope = backgroundScope)

        val first = launch { repository.load() }
        runCurrent()
        var secondFinished = false
        val second = launch {
            repository.load()
            secondFinished = true
        }
        runCurrent()
        assertFalse(secondFinished, "The second caller must wait for the in-flight load")

        gate.complete(Unit)
        first.join()
        second.join()

        assertEquals(1, loadCalls)
        assertTrue(secondFinished)
        assertEquals(432f, repository.settings.value.a4Reference)
    }

    @Test
    fun cancelledLoadCanBeRetriedAndReplaysBufferedEdits() = runTest {
        val stored = AppSettings(language = AppLanguage.English, a4Reference = 432f)
        var attempts = 0
        val saves = mutableListOf<AppSettings>()
        val store = object : AppSettingsStore {
            override suspend fun load(): AppSettingsLoadResult {
                attempts += 1
                if (attempts == 1) awaitCancellation()
                return AppSettingsLoadResult.Loaded(stored)
            }

            override suspend fun save(settings: AppSettings) {
                saves += settings
            }
        }
        val repository = AppSettingsRepository(store, persistScope = backgroundScope)

        val firstLoad = launch { repository.load() }
        runCurrent()
        assertEquals(1, attempts)
        firstLoad.cancelAndJoin()

        repository.update { it.increaseA4() }
        val retryLoad = launch { repository.load() }
        runCurrent()
        retryLoad.join()

        assertEquals(2, attempts)
        assertEquals(AppLanguage.English, repository.settings.value.language)
        assertEquals(433f, repository.settings.value.a4Reference)

        advanceTimeBy(APP_SETTINGS_DEBOUNCE_MS)
        runCurrent()

        assertEquals(1, saves.size)
        assertEquals(433f, saves.single().a4Reference)
    }
}
