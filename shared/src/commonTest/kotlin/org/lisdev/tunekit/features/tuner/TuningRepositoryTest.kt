package org.lisdev.tunekit.features.tuner

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.lisdev.tunekit.core.music.Note
import org.lisdev.tunekit.core.music.NoteName
import org.lisdev.tunekit.core.music.Tuning
import org.lisdev.tunekit.core.music.TuningNote
import org.lisdev.tunekit.core.music.TuningPreset
import org.lisdev.tunekit.core.settings.PersistedTunerState
import org.lisdev.tunekit.core.settings.TunerLoadResult
import org.lisdev.tunekit.core.settings.TunerSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Tests for [TuningRepository]: initial load, buffering of edits made
 * while the load is in flight, the failed-load write gate and the final
 * flush.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TuningRepositoryTest {

    private val customTuning = Tuning(
        id = "custom-1",
        customName = "Custom",
        notes = listOf(TuningNote.ByNote(Note(NoteName.D, 2))),
    )

    @Test
    fun loadRestoresSettingsAndCustomTunings() = runTest {
        val store = FakeTunerStore(
            loadResult = TunerLoadResult.Loaded(
                PersistedTunerState(
                    settings = TunerSettings(a4Reference = 442f),
                    customTunings = listOf(customTuning),
                ),
            ),
        )
        val repository = TuningRepository(store, persistScope = backgroundScope)

        repository.load()

        assertEquals(442f, repository.state.value.settings.a4Reference)
        assertEquals(Tuning.presets() + customTuning, repository.state.value.tunings)
        assertTrue(store.saves.isEmpty())
    }

    @Test
    fun repeatedLoadDoesNotOverwriteEditsMadeAfterFirstLoad() = runTest {
        val store = FakeTunerStore(
            loadResult = TunerLoadResult.Loaded(
                PersistedTunerState(
                    settings = TunerSettings(a4Reference = 442f),
                    customTunings = emptyList(),
                ),
            ),
        )
        val repository = TuningRepository(store, persistScope = backgroundScope)
        repository.load()
        repository.updateSettings { it.copy(a4Reference = 430f) }

        repository.load()
        runCurrent()

        assertEquals(430f, repository.state.value.settings.a4Reference)
    }

    @Test
    fun editsBeforeLoadAreReplayedOverTheLoadedSnapshot() = runTest {
        val store = FakeTunerStore(
            loadResult = TunerLoadResult.Loaded(
                PersistedTunerState(
                    settings = TunerSettings(a4Reference = 442f),
                    customTunings = emptyList(),
                ),
            ),
        )
        val repository = TuningRepository(store, persistScope = backgroundScope)

        repository.updateSettings { it.copy(a4Reference = 441f) }
        assertEquals(TunerSettings.DEFAULT_A4, repository.state.value.settings.a4Reference)

        repository.load()
        advanceTimeBy(PERSIST_DEBOUNCE_MS)
        runCurrent()

        assertEquals(441f, repository.state.value.settings.a4Reference)
        assertEquals(1, store.saves.size)
        assertEquals(441f, store.saves.single().settings.a4Reference)
    }

    @Test
    fun failedLoadNeverWritesOverTheStoredDocument() = runTest {
        val store = FakeTunerStore(loadResult = TunerLoadResult.Error)
        val repository = TuningRepository(store, persistScope = backgroundScope)

        repository.load()
        repository.updateSettings { it.copy(a4Reference = 441f) }
        runCurrent()

        assertEquals(441f, repository.state.value.settings.a4Reference)
        assertTrue(store.saves.isEmpty())

        repository.flush()
        runCurrent()
        assertTrue(store.saves.isEmpty())
    }

    @Test
    fun flushWritesTheLatestSnapshot() = runTest {
        val store = FakeTunerStore()
        val repository = TuningRepository(store, persistScope = backgroundScope)

        repository.load()
        repository.updateSettings { it.copy(a4Reference = 441f) }
        runCurrent()
        repository.updateSettings { it.copy(a4Reference = 442f) }
        repository.flush()
        runCurrent()

        assertEquals(442f, store.saves.last().settings.a4Reference)
    }

    @Test
    fun rapidEditsAreCoalescedIntoOneDebouncedSave() = runTest {
        val store = FakeTunerStore()
        val repository = TuningRepository(store, persistScope = backgroundScope)
        repository.load()

        repository.updateSettings { it.copy(a4Reference = 441f) }
        advanceTimeBy(PERSIST_DEBOUNCE_MS - 1)
        repository.updateSettings { it.copy(a4Reference = 442f) }
        advanceTimeBy(PERSIST_DEBOUNCE_MS - 1)
        runCurrent()

        assertTrue(store.saves.isEmpty())

        advanceTimeBy(1)
        runCurrent()

        assertEquals(1, store.saves.size)
        assertEquals(442f, store.saves.single().settings.a4Reference)
    }

    @Test
    fun savingTheEditorPersistsOnlyCustomTunings() = runTest {
        val store = FakeTunerStore()
        val repository = TuningRepository(store, persistScope = backgroundScope)
        repository.load()

        repository.startNewTuning()
        repository.updateEditorName("  Custom  ")
        repository.addTuningNote(TuningNote.ByNote(Note(NoteName.D, 2)))
        repository.saveTuningEditor()
        advanceTimeBy(PERSIST_DEBOUNCE_MS)
        runCurrent()

        val save = store.saves.last()
        assertEquals(listOf("Custom"), save.customTunings.map { it.customName })
        assertEquals(customTuning.notes, save.customTunings.single().notes)
        assertEquals(save.customTunings.single().id, save.settings.selectedTuningId)
        assertTrue(save.customTunings.none { it.preset == TuningPreset.GUITAR_STANDARD })
    }

    @Test
    fun presetsCannotBeEditedOrDeleted() = runTest {
        val store = FakeTunerStore()
        val repository = TuningRepository(store, persistScope = backgroundScope)
        repository.load()

        repository.editTuning(TuningPreset.GUITAR_STANDARD.id)
        repository.deleteTuning(TuningPreset.GUITAR_STANDARD.id)
        advanceTimeBy(PERSIST_DEBOUNCE_MS)
        runCurrent()

        assertEquals(Tuning.presets(), repository.state.value.tunings)
        assertEquals(TuningPreset.GUITAR_STANDARD.id, repository.state.value.settings.selectedTuningId)
        assertFalse(repository.state.value.editor.visible)
        assertTrue(store.saves.isEmpty())
    }

    @Test
    fun savingANewTuningCannotOverwriteAPreset() = runTest {
        val store = FakeTunerStore()
        val repository = TuningRepository(
            store,
            persistScope = backgroundScope,
            newTuningId = { TuningPreset.GUITAR_STANDARD.id },
        )
        repository.load()

        repository.startNewTuning()
        repository.updateEditorName("Override")
        repository.addTuningNote(TuningNote.ByNote(Note(NoteName.D, 2)))
        repository.saveTuningEditor()
        advanceTimeBy(PERSIST_DEBOUNCE_MS)
        runCurrent()

        assertEquals(Tuning.presets(), repository.state.value.tunings)
        assertTrue(store.saves.isEmpty())
    }

    @Test
    fun customTuningCanStillBeEditedAndDeleted() = runTest {
        val store = FakeTunerStore(
            loadResult = TunerLoadResult.Loaded(
                PersistedTunerState(
                    settings = TunerSettings(selectedTuningId = customTuning.id),
                    customTunings = listOf(customTuning),
                ),
            ),
        )
        val repository = TuningRepository(store, persistScope = backgroundScope)
        repository.load()

        repository.editTuning(customTuning.id)
        runCurrent()
        assertTrue(repository.state.value.editor.visible)
        repository.updateEditorName("Renamed")
        repository.saveTuningEditor()
        advanceTimeBy(PERSIST_DEBOUNCE_MS)
        runCurrent()
        assertEquals("Renamed", store.saves.last().customTunings.single().customName)

        repository.deleteTuning(customTuning.id)
        advanceTimeBy(PERSIST_DEBOUNCE_MS)
        runCurrent()

        assertEquals(Tuning.presets(), repository.state.value.tunings)
        assertEquals(TuningPreset.GUITAR_STANDARD.id, repository.state.value.settings.selectedTuningId)
        assertTrue(store.saves.last().customTunings.isEmpty())
    }

    @Test
    fun restoredCustomTuningWithPresetIdentifierIsDropped() = runTest {
        val hijack = customTuning.copy(id = TuningPreset.GUITAR_STANDARD.id)
        val store = FakeTunerStore(
            loadResult = TunerLoadResult.Loaded(
                PersistedTunerState(settings = TunerSettings(), customTunings = listOf(hijack)),
            ),
        )
        val repository = TuningRepository(store, persistScope = backgroundScope)

        repository.load()

        assertEquals(Tuning.presets(), repository.state.value.tunings)
    }
}
