package org.lisdev.tunekit.features.settings

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.lisdev.tunekit.core.audio.AudioChannelPreference
import org.lisdev.tunekit.core.audio.AudioSourcePreference
import org.lisdev.tunekit.core.dsp.FrequencyWeighting
import org.lisdev.tunekit.core.music.NoteNaming
import org.lisdev.tunekit.core.settings.A4Reference
import org.lisdev.tunekit.core.settings.APP_SETTINGS_DEBOUNCE_MS
import org.lisdev.tunekit.core.settings.AppLanguage
import org.lisdev.tunekit.core.settings.AppSettings
import org.lisdev.tunekit.core.settings.AppSettingsLoadResult
import org.lisdev.tunekit.core.settings.AppSettingsRepository
import org.lisdev.tunekit.core.settings.FakeAppSettingsStore
import org.lisdev.tunekit.core.settings.NoiseMeterLoadResult
import org.lisdev.tunekit.core.settings.NoiseMeterSettings
import org.lisdev.tunekit.features.generator.FakeGeneratorStore
import org.lisdev.tunekit.features.generator.GeneratorSettingsRepository
import org.lisdev.tunekit.features.noisemeter.FakeNoiseMeterStore
import org.lisdev.tunekit.features.noisemeter.NoiseMeterSettingsRepository
import org.lisdev.tunekit.features.spectrum.FakeSpectrumStore
import org.lisdev.tunekit.features.spectrum.SpectrumSettingsRepository
import org.lisdev.tunekit.features.tuner.FakeTunerStore
import org.lisdev.tunekit.features.tuner.TuningRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tests for [SettingsViewModel]: shared application settings loading,
 * language and note naming selection, A4 calibration and the A4 reset.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    /** ViewModel under test together with the stores behind it. */
    private class Fixture(
        val viewModel: SettingsViewModel,
        val appStore: FakeAppSettingsStore,
        val noiseStore: FakeNoiseMeterStore = FakeNoiseMeterStore(),
    )

    private fun TestScope.createViewModel(
        appStore: FakeAppSettingsStore = FakeAppSettingsStore(),
        noiseStore: FakeNoiseMeterStore = FakeNoiseMeterStore(),
    ): Fixture {
        val viewModel = SettingsViewModel(
            appSettings = AppSettingsRepository(appStore, persistScope = backgroundScope),
            spectrumRepository = SpectrumSettingsRepository(FakeSpectrumStore(), persistScope = backgroundScope),
            tunerRepository = TuningRepository(FakeTunerStore(), persistScope = backgroundScope),
            generatorRepository = GeneratorSettingsRepository(FakeGeneratorStore(), persistScope = backgroundScope),
            noiseMeterRepository = NoiseMeterSettingsRepository(noiseStore, persistScope = backgroundScope),
            externalScope = backgroundScope,
        )
        return Fixture(viewModel, appStore, noiseStore)
    }

    @Test
    fun loadsSharedSettingsOnStart() = runTest {
        val fixture = createViewModel(
            FakeAppSettingsStore().apply {
                loadResult = AppSettingsLoadResult.Loaded(
                    AppSettings(
                        language = AppLanguage.Russian,
                        noteNaming = NoteNaming.Solfeggio,
                        a4Reference = 432f,
                    ),
                )
            },
        )
        runCurrent()

        val state = fixture.viewModel.uiState.value
        assertTrue(state.loaded)
        assertEquals(AppLanguage.Russian, state.language)
        assertEquals(NoteNaming.Solfeggio, state.noteNaming)
        assertEquals(432f, state.a4Reference)
    }

    @Test
    fun a4StepperUpdatesStateAndPersistsAfterDebounce() = runTest {
        val fixture = createViewModel()
        runCurrent()

        fixture.viewModel.increaseA4()
        assertEquals(441f, fixture.viewModel.uiState.value.a4Reference)
        advanceTimeBy(APP_SETTINGS_DEBOUNCE_MS)
        runCurrent()

        assertEquals(441f, fixture.appStore.saves.single().a4Reference)

        fixture.viewModel.decreaseA4()
        fixture.viewModel.decreaseA4()
        assertEquals(439f, fixture.viewModel.uiState.value.a4Reference)
    }

    @Test
    fun a4StepperIsClamped() = runTest {
        val fixture = createViewModel()
        runCurrent()

        repeat(30) { fixture.viewModel.increaseA4() }
        assertEquals(A4Reference.MAX_HZ, fixture.viewModel.uiState.value.a4Reference)

        repeat(100) { fixture.viewModel.decreaseA4() }
        assertEquals(A4Reference.MIN_HZ, fixture.viewModel.uiState.value.a4Reference)
    }

    @Test
    fun resetA4KeepsLanguageAndNoteNaming() = runTest {
        val fixture = createViewModel(
            FakeAppSettingsStore().apply {
                loadResult = AppSettingsLoadResult.Loaded(
                    AppSettings(
                        language = AppLanguage.English,
                        noteNaming = NoteNaming.Solfeggio,
                        a4Reference = 432f,
                    ),
                )
            },
        )
        runCurrent()

        fixture.viewModel.resetA4ToDefault()
        runCurrent()

        val state = fixture.viewModel.uiState.value
        assertEquals(A4Reference.DEFAULT_HZ, state.a4Reference)
        assertEquals(AppLanguage.English, state.language)
        assertEquals(NoteNaming.Solfeggio, state.noteNaming)

        advanceTimeBy(APP_SETTINGS_DEBOUNCE_MS)
        runCurrent()

        val saved = fixture.appStore.saves.last()
        assertEquals(A4Reference.DEFAULT_HZ, saved.a4Reference)
        assertEquals(AppLanguage.English, saved.language)
        assertEquals(NoteNaming.Solfeggio, saved.noteNaming)
    }

    @Test
    fun tunerAudioSourceAndChannelArePersisted() = runTest {
        val fixture = createViewModel()
        runCurrent()

        fixture.viewModel.updateTunerAudioSource(AudioSourcePreference.Mic)
        fixture.viewModel.updateTunerAudioChannel(AudioChannelPreference.Right)
        advanceTimeBy(APP_SETTINGS_DEBOUNCE_MS)
        runCurrent()

        val saved = fixture.viewModel.tunerSettings.value
        assertEquals(AudioSourcePreference.Mic, saved.audioSource)
        assertEquals(AudioChannelPreference.Right, saved.audioChannel)
    }

    @Test
    fun languageAndNoteNamingArePersisted() = runTest {
        val fixture = createViewModel()
        runCurrent()

        fixture.viewModel.setLanguage(AppLanguage.Russian)
        fixture.viewModel.setNoteNaming(NoteNaming.Solfeggio)
        advanceTimeBy(APP_SETTINGS_DEBOUNCE_MS)
        runCurrent()

        val saved = fixture.appStore.saves.single()
        assertEquals(AppLanguage.Russian, saved.language)
        assertEquals(NoteNaming.Solfeggio, saved.noteNaming)
    }

    @Test
    fun noiseMeterSettingsAreLoadedAndExposed() = runTest {
        val stored = NoiseMeterSettings(
            weighting = FrequencyWeighting.C,
            calibrationOffsetDb = 124f,
            calibrated = true,
        )
        val fixture = createViewModel(
            noiseStore = FakeNoiseMeterStore(NoiseMeterLoadResult.Loaded(stored)),
        )
        runCurrent()

        assertEquals(stored, fixture.viewModel.noiseMeterSettings.value)
    }

    @Test
    fun noiseMeterCalibrationResetAndDefaults() = runTest {
        val stored = NoiseMeterSettings(
            weighting = FrequencyWeighting.C,
            calibrationOffsetDb = 124f,
            calibrated = true,
            lastCalibrationReferenceDb = 114f,
        )
        val fixture = createViewModel(
            noiseStore = FakeNoiseMeterStore(NoiseMeterLoadResult.Loaded(stored)),
        )
        runCurrent()

        fixture.viewModel.resetNoiseMeterCalibration()
        assertEquals(120f, fixture.viewModel.noiseMeterSettings.value.calibrationOffsetDb)
        assertEquals(false, fixture.viewModel.noiseMeterSettings.value.calibrated)
        assertEquals(114f, fixture.viewModel.noiseMeterSettings.value.lastCalibrationReferenceDb)

        fixture.viewModel.updateNoiseMeterSettings {
            it.copy(audioSource = AudioSourcePreference.VoiceRecognition)
        }
        assertEquals(
            AudioSourcePreference.VoiceRecognition,
            fixture.viewModel.noiseMeterSettings.value.audioSource,
        )

        fixture.viewModel.resetNoiseMeterToDefaults()
        assertEquals(NoiseMeterSettings(), fixture.viewModel.noiseMeterSettings.value)
    }
}
