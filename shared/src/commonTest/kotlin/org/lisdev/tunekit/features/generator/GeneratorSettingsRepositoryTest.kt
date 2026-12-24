package org.lisdev.tunekit.features.generator

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.lisdev.tunekit.core.dsp.Waveform
import org.lisdev.tunekit.core.settings.GeneratorLoadResult
import org.lisdev.tunekit.core.settings.GeneratorSettings
import org.lisdev.tunekit.core.settings.GeneratorStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tests for [GeneratorSettingsRepository]: initial load, edits made while the
 * load is in flight, the failed-load write gate, debounced saves, reset and
 * idempotent shared loading.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GeneratorSettingsRepositoryTest {

    @Test
    fun loadRestoresSettings() = runTest {
        val stored = GeneratorSettings(frequencyHz = 880f, waveform = Waveform.Square, stepHz = 10f)
        val store = FakeGeneratorStore(loadResult = GeneratorLoadResult.Loaded(stored))
        val repository = GeneratorSettingsRepository(store, persistScope = backgroundScope)

        repository.load()

        assertEquals(stored, repository.settings.value)
        assertTrue(store.saves.isEmpty())
    }

    @Test
    fun editsBeforeLoadAreReplayedOverTheLoadedSnapshot() = runTest {
        val store = FakeGeneratorStore(
            loadResult = GeneratorLoadResult.Loaded(
                GeneratorSettings(frequencyHz = 1000f, waveform = Waveform.Saw, stepHz = 100f),
            ),
        )
        val repository = GeneratorSettingsRepository(store, persistScope = backgroundScope)

        repository.update { it.copy(frequencyHz = 500f) }
        assertEquals(440f, repository.settings.value.frequencyHz)

        repository.load()
        advanceTimeBy(PERSIST_DEBOUNCE_MS)
        runCurrent()

        assertEquals(500f, repository.settings.value.frequencyHz)
        assertEquals(Waveform.Saw, repository.settings.value.waveform)
        assertEquals(100f, repository.settings.value.stepHz)
        assertEquals(1, store.saves.size)
        assertEquals(500f, store.saves.single().frequencyHz)
    }

    @Test
    fun failedLoadNeverWritesOverTheStoredDocument() = runTest {
        val store = FakeGeneratorStore(loadResult = GeneratorLoadResult.Error)
        val repository = GeneratorSettingsRepository(store, persistScope = backgroundScope)

        repository.load()
        repository.update { it.copy(frequencyHz = 880f) }
        runCurrent()

        assertEquals(880f, repository.settings.value.frequencyHz)
        assertTrue(store.saves.isEmpty())

        repository.flush()
        runCurrent()
        assertTrue(store.saves.isEmpty())
    }

    @Test
    fun flushWritesTheLatestSnapshot() = runTest {
        val store = FakeGeneratorStore()
        val repository = GeneratorSettingsRepository(store, persistScope = backgroundScope)

        repository.load()
        repository.update { it.copy(frequencyHz = 600f) }
        runCurrent()
        repository.update { it.copy(frequencyHz = 700f) }
        repository.flush()
        runCurrent()

        assertEquals(700f, store.saves.last().frequencyHz)
    }

    @Test
    fun rapidEditsAreCoalescedIntoOneDebouncedSave() = runTest {
        val store = FakeGeneratorStore()
        val repository = GeneratorSettingsRepository(store, persistScope = backgroundScope)
        repository.load()

        repository.update { it.copy(frequencyHz = 600f) }
        advanceTimeBy(PERSIST_DEBOUNCE_MS - 1)
        repository.update { it.copy(frequencyHz = 700f) }
        advanceTimeBy(PERSIST_DEBOUNCE_MS - 1)
        runCurrent()

        assertTrue(store.saves.isEmpty())

        advanceTimeBy(1)
        runCurrent()

        assertEquals(1, store.saves.size)
        assertEquals(700f, store.saves.single().frequencyHz)
    }

    @Test
    fun resetToDefaultsRestoresAndPersistsFactoryState() = runTest {
        val store = FakeGeneratorStore(
            loadResult = GeneratorLoadResult.Loaded(
                GeneratorSettings(frequencyHz = 2000f, waveform = Waveform.Triangle, stepHz = 1000f),
            ),
        )
        val repository = GeneratorSettingsRepository(store, persistScope = backgroundScope)
        repository.load()

        repository.resetToDefaults()
        advanceTimeBy(PERSIST_DEBOUNCE_MS)
        runCurrent()

        assertEquals(GeneratorSettings(), repository.settings.value)
        assertEquals(GeneratorSettings(), store.saves.last())
    }

    @Test
    fun secondLoadIsIgnoredForTheSharedRepository() = runTest {
        val store = FakeGeneratorStore()
        val repository = GeneratorSettingsRepository(store, persistScope = backgroundScope)

        repository.load()
        repository.load()

        assertEquals(1, store.loadCalls)
    }

    @Test
    fun cancelledLoadCanBeRetriedAndReplaysBufferedEdits() = runTest {
        val stored = GeneratorSettings(frequencyHz = 3000f)
        var attempts = 0
        val saves = mutableListOf<GeneratorSettings>()
        val store = object : GeneratorStore {
            override suspend fun load(): GeneratorLoadResult {
                attempts += 1
                if (attempts == 1) awaitCancellation()
                return GeneratorLoadResult.Loaded(stored)
            }

            override suspend fun save(settings: GeneratorSettings) {
                saves += settings
            }
        }
        val repository = GeneratorSettingsRepository(store, persistScope = backgroundScope)

        val firstLoad = launch { repository.load() }
        runCurrent()
        assertEquals(1, attempts)
        firstLoad.cancelAndJoin()

        repository.update { it.copy(frequencyHz = 500f) }
        val retryLoad = launch { repository.load() }
        runCurrent()
        retryLoad.join()

        assertEquals(2, attempts)
        assertEquals(500f, repository.settings.value.frequencyHz)

        advanceTimeBy(PERSIST_DEBOUNCE_MS)
        runCurrent()

        assertEquals(1, saves.size)
        assertEquals(500f, saves.single().frequencyHz)
    }
}
