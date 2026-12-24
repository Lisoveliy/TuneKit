package org.lisdev.tunekit.features.generator

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.lisdev.tunekit.core.audio.AppAudioSession
import org.lisdev.tunekit.core.dsp.SignalGenerator
import org.lisdev.tunekit.core.dsp.Waveform
import org.lisdev.tunekit.core.music.Note
import org.lisdev.tunekit.core.music.NoteName
import org.lisdev.tunekit.core.music.noteFrequency
import org.lisdev.tunekit.core.settings.GeneratorLoadResult
import org.lisdev.tunekit.core.settings.GeneratorSettings
import org.lisdev.tunekit.core.settings.TunerSettings
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests for [GeneratorViewModel]: autoplay absence, oscillator playback and
 * fade-out release, lifecycle stops without auto-resume, live parameter
 * updates, frequency stepping/input, synth keyboard mode, A4 updates and
 * output start failures.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GeneratorViewModelTest {

    private fun TestScope.newViewModel(
        repository: GeneratorSettingsRepository = GeneratorSettingsRepository(
            FakeGeneratorStore(),
            persistScope = backgroundScope,
        ),
        output: FakeAudioOutput = FakeAudioOutput(),
        audioSession: AppAudioSession = AppAudioSession(initialForeground = true),
        a4Source: Flow<Float> = flowOf(TunerSettings.DEFAULT_A4),
        externalScope: CoroutineScope = backgroundScope,
    ): GeneratorViewModel = GeneratorViewModel(
        repository = repository,
        output = output,
        a4Source = a4Source,
        audioSession = audioSession,
        externalScope = externalScope,
        sampleRate = 44_100,
    )

    private fun peak(absValues: FloatArray): Float = absValues.maxOf { abs(it) }

    private fun releaseDelayMs(output: FakeAudioOutput): Long =
        output.bufferDurationMs + SignalGenerator.FADE_DURATION_MS + RELEASE_MARGIN_MS

    @Test
    fun defaultsToIdleOscillatorWithoutAutoplay() = runTest {
        val output = FakeAudioOutput()
        val viewModel = newViewModel(output = output)
        runCurrent()

        assertEquals(GeneratorSettings(), viewModel.settings.value)
        assertEquals(GeneratorMode.Oscillator, viewModel.uiState.value.mode)
        assertFalse(viewModel.uiState.value.isPlaying)
        assertEquals(TunerSettings.DEFAULT_A4, viewModel.uiState.value.a4ReferenceHz)
        assertEquals(DEFAULT_KEYBOARD_OCTAVE, viewModel.uiState.value.keyboardOctave)
        assertNull(viewModel.uiState.value.pressedNote)
        assertEquals(0, output.startCalls)
        assertFalse(output.active)
    }

    @Test
    fun playStartsOutputAndStopFadesThenReleasesAfterBufferDrains() = runTest {
        val output = FakeAudioOutput().apply { bufferDurationMs = 80L }
        val viewModel = newViewModel(output = output)
        runCurrent()

        viewModel.togglePlayback()
        runCurrent()

        assertTrue(viewModel.uiState.value.isPlaying)
        assertEquals(1, output.startCalls)
        assertTrue(output.active)
        var peak = 0f
        repeat(3) { peak = maxOf(peak, peak(output.render())) }
        assertTrue(peak > 0.1f, "The playing stream must render a tone, peak=$peak")
        assertTrue(peak <= 0.5f + 1e-6f, "The output amplitude must not exceed -6 dBFS")

        viewModel.togglePlayback()
        assertFalse(viewModel.uiState.value.isPlaying)
        assertTrue(output.active, "The stream stays open during the fade-out window")

        // The rendered tail after the stop request must fade to exact silence
        // while the stream is still running; the release waits for the output
        // buffer duration on top of the fade so the fade actually plays out.
        var lastChunk = FloatArray(0)
        repeat(5) { lastChunk = output.render() }
        assertTrue(lastChunk.all { it == 0f }, "The fade-out tail must end in silence")

        val releaseDelay = releaseDelayMs(output)
        assertEquals(140L, releaseDelay)
        advanceTimeBy(releaseDelay - 1)
        runCurrent()
        assertTrue(output.active)
        advanceTimeBy(1)
        runCurrent()
        assertFalse(output.active)
        assertEquals(1, output.stopCalls)
    }

    @Test
    fun playDuringReleaseWindowResumesTheSameStream() = runTest {
        val output = FakeAudioOutput()
        val viewModel = newViewModel(output = output)
        runCurrent()
        val releaseDelay = releaseDelayMs(output)

        viewModel.togglePlayback()
        runCurrent()
        output.render()
        viewModel.togglePlayback()
        advanceTimeBy(10)
        runCurrent()
        assertTrue(output.active)

        viewModel.togglePlayback()
        runCurrent()
        assertTrue(viewModel.uiState.value.isPlaying)
        assertEquals(1, output.startCalls)
        advanceTimeBy(releaseDelay * 2)
        runCurrent()
        assertTrue(output.active)
        assertEquals(0, output.stopCalls)

        viewModel.togglePlayback()
        advanceTimeBy(releaseDelay)
        runCurrent()
        assertFalse(output.active)
        assertEquals(1, output.stopCalls)
    }

    @Test
    fun leavingScreenStopsPlaybackWithoutAutoResume() = runTest {
        val output = FakeAudioOutput()
        val viewModel = newViewModel(output = output)
        runCurrent()
        viewModel.setScreenActive(true)
        runCurrent()

        viewModel.togglePlayback()
        runCurrent()
        assertTrue(viewModel.uiState.value.isPlaying)

        viewModel.setScreenActive(false)
        assertFalse(viewModel.uiState.value.isPlaying)
        advanceTimeBy(releaseDelayMs(output))
        runCurrent()
        assertFalse(output.active)
        assertEquals(1, output.stopCalls)

        viewModel.setScreenActive(true)
        runCurrent()
        assertFalse(viewModel.uiState.value.isPlaying)
        assertFalse(output.active)
        assertEquals(1, output.startCalls, "Returning to the screen must not auto-resume")

        viewModel.togglePlayback()
        runCurrent()
        assertTrue(viewModel.uiState.value.isPlaying)
        assertEquals(2, output.startCalls)
        assertTrue(output.active)
    }

    @Test
    fun backgroundingStopsPlaybackWithoutAutoResume() = runTest {
        val session = AppAudioSession(initialForeground = true)
        val output = FakeAudioOutput()
        val viewModel = newViewModel(output = output, audioSession = session)
        runCurrent()
        viewModel.setScreenActive(true)
        runCurrent()

        viewModel.togglePlayback()
        runCurrent()
        assertTrue(viewModel.uiState.value.isPlaying)

        session.setForeground(false)
        runCurrent()
        assertFalse(viewModel.uiState.value.isPlaying)
        advanceTimeBy(releaseDelayMs(output))
        runCurrent()
        assertFalse(output.active)
        assertEquals(1, output.stopCalls)

        session.setForeground(true)
        runCurrent()
        assertFalse(viewModel.uiState.value.isPlaying)
        assertFalse(output.active)
        assertEquals(1, output.startCalls, "Returning to the foreground must not auto-resume")
    }

    @Test
    fun frequencyStepsClampRoundAndPersist() = runTest {
        val repository = GeneratorSettingsRepository(FakeGeneratorStore(), persistScope = backgroundScope)
        val viewModel = newViewModel(repository = repository)
        runCurrent()

        viewModel.setStepHz(10f)
        runCurrent()
        assertEquals(10f, repository.settings.value.stepHz)

        viewModel.increaseFrequency()
        runCurrent()
        assertEquals(450f, repository.settings.value.frequencyHz)

        viewModel.decreaseFrequency()
        viewModel.decreaseFrequency()
        runCurrent()
        assertEquals(430f, repository.settings.value.frequencyHz)

        viewModel.setFrequencyInput(19.94f)
        runCurrent()
        assertEquals(20f, repository.settings.value.frequencyHz)
        viewModel.decreaseFrequency()
        runCurrent()
        assertEquals(20f, repository.settings.value.frequencyHz)

        viewModel.setFrequencyInput(19_999.96f)
        runCurrent()
        assertEquals(20_000f, repository.settings.value.frequencyHz)
        viewModel.increaseFrequency()
        runCurrent()
        assertEquals(20_000f, repository.settings.value.frequencyHz)

        viewModel.setStepHz(1_000f)
        viewModel.decreaseFrequency()
        runCurrent()
        assertEquals(19_000f, repository.settings.value.frequencyHz)

        viewModel.setFrequencyFromScale(440.06f)
        runCurrent()
        assertEquals(440.1f, repository.settings.value.frequencyHz)

        viewModel.setStepHz(5f)
        runCurrent()
        assertEquals(1_000f, repository.settings.value.stepHz, "Unsupported steps are ignored")
    }

    @Test
    fun tenthHertzStepChangesFrequencyByPointOne() = runTest {
        val repository = GeneratorSettingsRepository(FakeGeneratorStore(), persistScope = backgroundScope)
        val viewModel = newViewModel(repository = repository)
        runCurrent()

        viewModel.setStepHz(0.1f)
        runCurrent()
        assertEquals(0.1f, repository.settings.value.stepHz)

        viewModel.increaseFrequency()
        runCurrent()
        assertEquals(440.1f, repository.settings.value.frequencyHz)

        viewModel.decreaseFrequency()
        viewModel.decreaseFrequency()
        runCurrent()
        assertEquals(439.9f, repository.settings.value.frequencyHz)

        viewModel.setFrequencyInput(20f)
        viewModel.decreaseFrequency()
        runCurrent()
        assertEquals(20f, repository.settings.value.frequencyHz)

        viewModel.increaseFrequency()
        runCurrent()
        assertEquals(20.1f, repository.settings.value.frequencyHz)

        viewModel.setFrequencyInput(20_000f)
        viewModel.increaseFrequency()
        runCurrent()
        assertEquals(20_000f, repository.settings.value.frequencyHz)
    }

    @Test
    fun waveformAndFrequencyChangesApplyWithoutRestartingTheStream() = runTest {
        val repository = GeneratorSettingsRepository(FakeGeneratorStore(), persistScope = backgroundScope)
        val output = FakeAudioOutput()
        val viewModel = newViewModel(repository = repository, output = output)
        runCurrent()
        viewModel.togglePlayback()
        runCurrent()
        assertEquals(1, output.startCalls)

        viewModel.setWaveform(Waveform.Square)
        runCurrent()
        assertEquals(Waveform.Square, repository.settings.value.waveform)

        viewModel.setFrequencyFromScale(1_000f)
        runCurrent()
        assertEquals(1_000f, repository.settings.value.frequencyHz)

        viewModel.setStepHz(100f)
        runCurrent()
        assertEquals(100f, repository.settings.value.stepHz)

        assertEquals(1, output.startCalls, "Live changes must not restart the output stream")
        assertTrue(output.active)
        val buffer = output.render()
        assertTrue(buffer.all { it.isFinite() })
        assertTrue(peak(buffer) > 0.05f)

        // Shared repository updates, e.g. a reset from the settings screen,
        // are applied to the synthesizer while playing.
        repository.resetToDefaults()
        runCurrent()
        assertEquals(440f, repository.settings.value.frequencyHz)
        assertEquals(Waveform.Sine, repository.settings.value.waveform)
        assertEquals(1, output.startCalls)
        assertTrue(output.render().all { it.isFinite() })
    }

    @Test
    fun loadingStoredSettingsRestoresFrequencyWaveformAndStep() = runTest {
        val stored = GeneratorSettings(frequencyHz = 880f, waveform = Waveform.Triangle, stepHz = 100f)
        val repository = GeneratorSettingsRepository(
            FakeGeneratorStore(loadResult = GeneratorLoadResult.Loaded(stored)),
            persistScope = backgroundScope,
        )
        val viewModel = newViewModel(repository = repository)
        runCurrent()

        assertEquals(stored, viewModel.settings.value)
        assertEquals(stored, repository.settings.value)
        assertFalse(viewModel.uiState.value.isPlaying)
        assertEquals(GeneratorMode.Oscillator, viewModel.uiState.value.mode)
    }

    @Test
    fun synthModePlaysOnKeyPressGlidesAndKeepsWarmStream() = runTest {
        val repository = GeneratorSettingsRepository(FakeGeneratorStore(), persistScope = backgroundScope)
        val output = FakeAudioOutput()
        val viewModel = newViewModel(repository = repository, output = output)
        runCurrent()

        viewModel.setScreenActive(true)
        runCurrent()
        viewModel.setMode(GeneratorMode.Synth)
        runCurrent()
        assertEquals(GeneratorMode.Synth, viewModel.uiState.value.mode)
        // The synthesizer opens a warm silent stream as soon as it becomes
        // active, so the first key press does not pay for AudioTrack startup.
        assertTrue(output.active)
        assertEquals(1, output.startCalls)
        assertTrue(output.render().all { it == 0f }, "The warm stream must be silent")

        viewModel.togglePlayback()
        runCurrent()
        assertFalse(viewModel.uiState.value.isPlaying, "Synth mode has no continuous Play button")
        assertEquals(1, output.startCalls)

        val a4 = Note(NoteName.A, 4)
        viewModel.pressNote(a4)
        runCurrent()
        assertTrue(viewModel.uiState.value.isPlaying)
        assertEquals(440f, repository.settings.value.frequencyHz, 0.001f)
        assertEquals(1, output.startCalls, "Key press reuses the warm stream")
        assertEquals(a4, viewModel.uiState.value.pressedNote)
        var level = 0f
        repeat(4) { level = maxOf(level, peak(output.render())) }
        assertTrue(level > 0.05f, "Holding a key must render a tone, peak=$level")

        val c5 = Note(NoteName.C, 5)
        viewModel.pressNote(c5)
        runCurrent()
        assertTrue(viewModel.uiState.value.isPlaying)
        assertEquals(noteFrequency(c5, 440f), repository.settings.value.frequencyHz, 0.001f)
        assertEquals(1, output.startCalls, "Gliding to another note keeps the same stream")
        assertEquals(c5, viewModel.uiState.value.pressedNote)
        assertTrue(output.render().all { it.isFinite() })

        viewModel.releaseNote()
        assertFalse(viewModel.uiState.value.isPlaying)
        assertNull(viewModel.uiState.value.pressedNote)
        assertTrue(output.active, "Key release keeps the stream warm")
        assertEquals(0, output.stopCalls)
        var lastChunk = FloatArray(0)
        repeat(5) { lastChunk = output.render() }
        assertTrue(lastChunk.all { it == 0f }, "The synth fade-out must end in silence")

        advanceTimeBy(releaseDelayMs(output) * 2)
        runCurrent()
        assertTrue(output.active)
        assertEquals(0, output.stopCalls)

        viewModel.setScreenActive(false)
        advanceTimeBy(releaseDelayMs(output))
        runCurrent()
        assertFalse(output.active)
        assertEquals(1, output.stopCalls)
    }

    @Test
    fun synthKeepsWarmStreamAcrossKeyReleasesAndReleasesOnModeSwitch() = runTest {
        val repository = GeneratorSettingsRepository(FakeGeneratorStore(), persistScope = backgroundScope)
        val output = FakeAudioOutput()
        val viewModel = newViewModel(repository = repository, output = output)
        runCurrent()
        viewModel.setScreenActive(true)
        viewModel.setMode(GeneratorMode.Synth)
        runCurrent()
        assertEquals(1, output.startCalls)

        viewModel.pressNote(Note(NoteName.A, 4))
        runCurrent()
        viewModel.releaseNote()
        advanceTimeBy(releaseDelayMs(output) * 2)
        runCurrent()
        assertTrue(output.active)
        assertEquals(0, output.stopCalls)

        viewModel.pressNote(Note(NoteName.C, 4))
        runCurrent()
        assertTrue(viewModel.uiState.value.isPlaying)
        assertEquals(1, output.startCalls, "The next key press reuses the warm stream")
        assertEquals(0, output.stopCalls)

        viewModel.setMode(GeneratorMode.Oscillator)
        assertFalse(viewModel.uiState.value.isPlaying)
        advanceTimeBy(releaseDelayMs(output))
        runCurrent()
        assertFalse(output.active)
        assertEquals(1, output.stopCalls)
    }

    @Test
    fun synthColdPressStartsStreamAndKeepsItWarm() = runTest {
        val repository = GeneratorSettingsRepository(FakeGeneratorStore(), persistScope = backgroundScope)
        val output = FakeAudioOutput()
        val viewModel = newViewModel(repository = repository, output = output)
        runCurrent()

        viewModel.setMode(GeneratorMode.Synth)
        runCurrent()
        assertFalse(output.active, "Without an active screen no warm stream is opened")
        assertEquals(0, output.startCalls)

        viewModel.pressNote(Note(NoteName.A, 4))
        runCurrent()
        assertTrue(viewModel.uiState.value.isPlaying)
        assertTrue(output.active)
        assertEquals(1, output.startCalls)

        viewModel.releaseNote()
        advanceTimeBy(releaseDelayMs(output) * 2)
        runCurrent()
        assertTrue(output.active, "The stream stays warm after key release")
        assertEquals(0, output.stopCalls)

        viewModel.setMode(GeneratorMode.Oscillator)
        advanceTimeBy(releaseDelayMs(output))
        runCurrent()
        assertFalse(output.active)
        assertEquals(1, output.stopCalls)
    }

    @Test
    fun switchingModeStopsToneAndManagesWarmStream() = runTest {
        val repository = GeneratorSettingsRepository(FakeGeneratorStore(), persistScope = backgroundScope)
        val output = FakeAudioOutput()
        val viewModel = newViewModel(repository = repository, output = output)
        runCurrent()

        viewModel.togglePlayback()
        runCurrent()
        assertTrue(viewModel.uiState.value.isPlaying)

        viewModel.setMode(GeneratorMode.Synth)
        assertFalse(viewModel.uiState.value.isPlaying)
        assertTrue(output.active, "The oscillator stream becomes the warm synth stream")
        advanceTimeBy(releaseDelayMs(output))
        runCurrent()
        assertTrue(output.active)
        assertEquals(0, output.stopCalls)

        viewModel.setMode(GeneratorMode.Oscillator)
        runCurrent()
        viewModel.pressNote(Note(NoteName.A, 4))
        runCurrent()
        assertFalse(viewModel.uiState.value.isPlaying)
        assertEquals(440f, repository.settings.value.frequencyHz)
        viewModel.releaseNote()
        assertEquals(GeneratorMode.Oscillator, viewModel.uiState.value.mode)
        assertFalse(viewModel.uiState.value.isPlaying)
        advanceTimeBy(releaseDelayMs(output))
        runCurrent()
        assertFalse(output.active)
        assertEquals(1, output.stopCalls)
    }

    @Test
    fun a4SourceUpdatesReferenceAndSynthNoteFrequencies() = runTest {
        val a4 = MutableStateFlow(440f)
        val repository = GeneratorSettingsRepository(FakeGeneratorStore(), persistScope = backgroundScope)
        val output = FakeAudioOutput()
        val viewModel = newViewModel(repository = repository, output = output, a4Source = a4)
        runCurrent()
        viewModel.setMode(GeneratorMode.Synth)
        runCurrent()

        viewModel.pressNote(Note(NoteName.A, 4))
        runCurrent()
        assertEquals(440f, repository.settings.value.frequencyHz, 0.001f)
        viewModel.releaseNote()
        advanceTimeBy(releaseDelayMs(output) * 2)
        runCurrent()

        a4.value = 442f
        runCurrent()
        assertEquals(442f, viewModel.uiState.value.a4ReferenceHz)

        viewModel.pressNote(Note(NoteName.A, 4))
        runCurrent()
        assertEquals(442f, repository.settings.value.frequencyHz, 0.001f)
    }

    @Test
    fun keyboardOctaveClampsToSupportedRange() = runTest {
        val viewModel = newViewModel()
        runCurrent()

        val default = viewModel.uiState.value.keyboardOctave
        viewModel.increaseKeyboardOctave()
        assertEquals(default + 1, viewModel.uiState.value.keyboardOctave)
        repeat(10) { viewModel.increaseKeyboardOctave() }
        assertEquals(MAX_KEYBOARD_OCTAVE, viewModel.uiState.value.keyboardOctave)
        repeat(20) { viewModel.decreaseKeyboardOctave() }
        assertEquals(MIN_KEYBOARD_OCTAVE, viewModel.uiState.value.keyboardOctave)
        viewModel.setKeyboardOctave(5)
        assertEquals(5, viewModel.uiState.value.keyboardOctave)
        viewModel.setKeyboardOctave(-3)
        assertEquals(MIN_KEYBOARD_OCTAVE, viewModel.uiState.value.keyboardOctave)
    }

    @Test
    fun outputStartFailureKeepsIdleAndAllowsRetry() = runTest {
        val output = FakeAudioOutput().apply { failOnStart = true }
        val viewModel = newViewModel(output = output)
        runCurrent()

        viewModel.togglePlayback()
        runCurrent()
        assertFalse(viewModel.uiState.value.isPlaying)
        assertFalse(output.active)
        assertEquals(1, output.startCalls)

        output.failOnStart = false
        viewModel.togglePlayback()
        runCurrent()
        assertTrue(viewModel.uiState.value.isPlaying)
        assertTrue(output.active)
        assertEquals(2, output.startCalls)
    }

    @Test
    fun synthPressFailureLeavesPressedNoteClearableOnRelease() = runTest {
        val output = FakeAudioOutput().apply { failOnStart = true }
        val viewModel = newViewModel(output = output)
        runCurrent()
        viewModel.setMode(GeneratorMode.Synth)
        runCurrent()

        viewModel.pressNote(Note(NoteName.A, 4))
        runCurrent()
        assertFalse(viewModel.uiState.value.isPlaying)
        assertEquals(Note(NoteName.A, 4), viewModel.uiState.value.pressedNote)

        viewModel.releaseNote()
        assertNull(viewModel.uiState.value.pressedNote)
        assertFalse(viewModel.uiState.value.isPlaying)
    }
}
