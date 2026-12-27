package org.lisdev.tunekit.features.noisemeter

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.lisdev.tunekit.core.dsp.FrequencyWeighting
import org.lisdev.tunekit.core.dsp.TimeWeighting
import org.lisdev.tunekit.core.settings.NoiseMeterLoadResult
import org.lisdev.tunekit.core.settings.NoiseMeterSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Tests for [NoiseMeterSettingsRepository]: initial load, edits while loading,
 * failed-load write gate, debounced saves, reset and flushing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NoiseMeterSettingsRepositoryTest {

    private fun TestScope.newRepository(store: FakeNoiseMeterStore): NoiseMeterSettingsRepository =
        NoiseMeterSettingsRepository(store, persistScope = backgroundScope)

    @Test
    fun loadRestoresSettings() = runTest {
        val stored = NoiseMeterSettings(
            weighting = FrequencyWeighting.Z,
            timeWeighting = TimeWeighting.Slow,
            graphWindowSeconds = 120,
            calibrationOffsetDb = 124f,
            calibrated = true,
            lastCalibrationReferenceDb = 114f,
        )
        val store = FakeNoiseMeterStore(NoiseMeterLoadResult.Loaded(stored))
        val repository = newRepository(store)

        repository.load()

        assertEquals(stored, repository.settings.value)
        assertTrue(store.saves.isEmpty())
    }

    @Test
    fun editsBeforeLoadAreReplayedOverLoadedSnapshot() = runTest {
        val store = FakeNoiseMeterStore(
            NoiseMeterLoadResult.Loaded(NoiseMeterSettings(timeWeighting = TimeWeighting.Slow)),
        )
        val repository = newRepository(store)

        repository.update { it.copy(weighting = FrequencyWeighting.C) }
        assertEquals(FrequencyWeighting.A, repository.settings.value.weighting)

        repository.load()
        advanceTimeBy(NOISE_PERSIST_DEBOUNCE_MS)
        runCurrent()

        assertEquals(FrequencyWeighting.C, repository.settings.value.weighting)
        assertEquals(TimeWeighting.Slow, repository.settings.value.timeWeighting)
        assertEquals(1, store.saves.size)
    }

    @Test
    fun failedLoadNeverWritesOverStoredDocument() = runTest {
        val store = FakeNoiseMeterStore(NoiseMeterLoadResult.Error)
        val repository = newRepository(store)

        repository.load()
        repository.update { it.copy(calibrationOffsetDb = 130f) }
        repository.flush()
        runCurrent()

        assertTrue(store.saves.isEmpty())
        assertEquals(130f, repository.settings.value.calibrationOffsetDb)
    }

    @Test
    fun rapidEditsAreCoalescedIntoOneDebouncedSave() = runTest {
        val store = FakeNoiseMeterStore()
        val repository = newRepository(store)
        repository.load()

        repository.update { it.copy(graphWindowSeconds = 30) }
        advanceTimeBy(NOISE_PERSIST_DEBOUNCE_MS - 1)
        repository.update { it.copy(graphWindowSeconds = 120) }
        advanceTimeBy(NOISE_PERSIST_DEBOUNCE_MS - 1)
        runCurrent()

        assertTrue(store.saves.isEmpty())

        advanceTimeBy(1)
        runCurrent()

        assertEquals(120, store.saves.single().graphWindowSeconds)
    }

    @Test
    fun flushWritesLatestSnapshotImmediately() = runTest {
        val store = FakeNoiseMeterStore()
        val repository = newRepository(store)
        repository.load()

        repository.update {
            it.withCalibrationOffsetDb(125f)
                .withLastCalibrationReferenceDb(114f)
                .copy(calibrated = true)
        }
        repository.flush()
        runCurrent()

        assertEquals(1, store.saves.size)
        assertTrue(store.saves.single().calibrated)
        assertEquals(125f, store.saves.single().calibrationOffsetDb)
        assertEquals(114f, store.saves.single().lastCalibrationReferenceDb)
    }

    @Test
    fun resetToDefaultsRestoresAndPersistsFactoryState() = runTest {
        val store = FakeNoiseMeterStore(
            NoiseMeterLoadResult.Loaded(
                NoiseMeterSettings(
                    weighting = FrequencyWeighting.C,
                    timeWeighting = TimeWeighting.Impulse,
                    graphWindowSeconds = 120,
                    calibrationOffsetDb = 128f,
                    calibrated = true,
                ),
            ),
        )
        val repository = newRepository(store)
        repository.load()

        repository.resetToDefaults()
        advanceTimeBy(NOISE_PERSIST_DEBOUNCE_MS)
        runCurrent()

        assertEquals(NoiseMeterSettings(), repository.settings.value)
        assertFalse(store.saves.single().calibrated)
        assertEquals(NoiseMeterSettings(), store.saves.single())
    }
}
