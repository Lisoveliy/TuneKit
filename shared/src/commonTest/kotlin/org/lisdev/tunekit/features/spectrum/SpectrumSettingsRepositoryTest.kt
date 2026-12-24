package org.lisdev.tunekit.features.spectrum

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.lisdev.tunekit.core.settings.SpectrumFftSize
import org.lisdev.tunekit.core.settings.SpectrumLoadResult
import org.lisdev.tunekit.core.settings.SpectrumSettings
import org.lisdev.tunekit.core.settings.SpectrumStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tests for [SpectrumSettingsRepository]: initial load, edits made while the
 * load is in flight, the failed-load write gate, debounced saves, reset and
 * idempotent shared loading.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SpectrumSettingsRepositoryTest {

    @Test
    fun loadRestoresSettings() = runTest {
        val stored = SpectrumSettings(fftSize = SpectrumFftSize.Fft8192, floorDb = -80f)
        val store = FakeSpectrumStore(loadResult = SpectrumLoadResult.Loaded(stored))
        val repository = SpectrumSettingsRepository(store, persistScope = backgroundScope)

        repository.load()

        assertEquals(stored, repository.settings.value)
        assertTrue(store.saves.isEmpty())
    }

    @Test
    fun editsBeforeLoadAreReplayedOverTheLoadedSnapshot() = runTest {
        val store = FakeSpectrumStore(
            loadResult = SpectrumLoadResult.Loaded(
                SpectrumSettings(fftSize = SpectrumFftSize.Fft2048, floorDb = -90f),
            ),
        )
        val repository = SpectrumSettingsRepository(store, persistScope = backgroundScope)

        repository.update { it.copy(fftSize = SpectrumFftSize.Fft1024) }
        assertEquals(SpectrumFftSize.Fft4096, repository.settings.value.fftSize)

        repository.load()
        advanceTimeBy(PERSIST_DEBOUNCE_MS)
        runCurrent()

        assertEquals(SpectrumFftSize.Fft1024, repository.settings.value.fftSize)
        assertEquals(-90f, repository.settings.value.floorDb)
        assertEquals(1, store.saves.size)
        assertEquals(SpectrumFftSize.Fft1024, store.saves.single().fftSize)
    }

    @Test
    fun failedLoadNeverWritesOverTheStoredDocument() = runTest {
        val store = FakeSpectrumStore(loadResult = SpectrumLoadResult.Error)
        val repository = SpectrumSettingsRepository(store, persistScope = backgroundScope)

        repository.load()
        repository.update { it.copy(floorDb = -80f) }
        runCurrent()

        assertEquals(-80f, repository.settings.value.floorDb)
        assertTrue(store.saves.isEmpty())

        repository.flush()
        runCurrent()
        assertTrue(store.saves.isEmpty())
    }

    @Test
    fun flushWritesTheLatestSnapshot() = runTest {
        val store = FakeSpectrumStore()
        val repository = SpectrumSettingsRepository(store, persistScope = backgroundScope)

        repository.load()
        repository.update { it.copy(floorDb = -90f) }
        runCurrent()
        repository.update { it.copy(floorDb = -80f) }
        repository.flush()
        runCurrent()

        assertEquals(-80f, store.saves.last().floorDb)
    }

    @Test
    fun rapidEditsAreCoalescedIntoOneDebouncedSave() = runTest {
        val store = FakeSpectrumStore()
        val repository = SpectrumSettingsRepository(store, persistScope = backgroundScope)
        repository.load()

        repository.update { it.copy(floorDb = -90f) }
        advanceTimeBy(PERSIST_DEBOUNCE_MS - 1)
        repository.update { it.copy(floorDb = -80f) }
        advanceTimeBy(PERSIST_DEBOUNCE_MS - 1)
        runCurrent()

        assertTrue(store.saves.isEmpty())

        advanceTimeBy(1)
        runCurrent()

        assertEquals(1, store.saves.size)
        assertEquals(-80f, store.saves.single().floorDb)
    }

    @Test
    fun resetToDefaultsRestoresAndPersistsFactoryState() = runTest {
        val store = FakeSpectrumStore(
            loadResult = SpectrumLoadResult.Loaded(
                SpectrumSettings(
                    fftSize = SpectrumFftSize.Fft8192,
                    recordFormat = org.lisdev.tunekit.core.settings.SpectrumRecordFormat.Png,
                ),
            ),
        )
        val repository = SpectrumSettingsRepository(store, persistScope = backgroundScope)
        repository.load()

        repository.resetToDefaults()
        advanceTimeBy(PERSIST_DEBOUNCE_MS)
        runCurrent()

        assertEquals(SpectrumSettings(), repository.settings.value)
        assertEquals(SpectrumSettings(), store.saves.last())
    }

    @Test
    fun secondLoadIsIgnoredForTheSharedRepository() = runTest {
        val store = FakeSpectrumStore()
        val repository = SpectrumSettingsRepository(store, persistScope = backgroundScope)

        repository.load()
        repository.load()

        assertEquals(1, store.loadCalls)
    }

    @Test
    fun cancelledLoadCanBeRetriedAndReplaysBufferedEdits() = runTest {
        val stored = SpectrumSettings(fftSize = SpectrumFftSize.Fft8192)
        var attempts = 0
        val saves = mutableListOf<SpectrumSettings>()
        val store = object : SpectrumStore {
            override suspend fun load(): SpectrumLoadResult {
                attempts += 1
                if (attempts == 1) awaitCancellation()
                return SpectrumLoadResult.Loaded(stored)
            }

            override suspend fun save(settings: SpectrumSettings) {
                saves += settings
            }
        }
        val repository = SpectrumSettingsRepository(store, persistScope = backgroundScope)

        val firstLoad = launch { repository.load() }
        runCurrent()
        assertEquals(1, attempts)
        firstLoad.cancelAndJoin()

        repository.update { it.copy(floorDb = -90f) }
        val retryLoad = launch { repository.load() }
        runCurrent()
        retryLoad.join()

        assertEquals(2, attempts)
        assertEquals(SpectrumFftSize.Fft8192, repository.settings.value.fftSize)
        assertEquals(-90f, repository.settings.value.floorDb)

        advanceTimeBy(PERSIST_DEBOUNCE_MS)
        runCurrent()

        assertEquals(1, saves.size)
        assertEquals(-90f, saves.single().floorDb)
    }
}
