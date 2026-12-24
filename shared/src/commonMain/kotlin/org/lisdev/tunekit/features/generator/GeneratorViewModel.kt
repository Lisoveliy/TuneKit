package org.lisdev.tunekit.features.generator

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.lisdev.tunekit.core.app.ScreenActivationAware
import org.lisdev.tunekit.core.audio.AppAudioSession
import org.lisdev.tunekit.core.audio.AudioFormatSpec
import org.lisdev.tunekit.core.audio.AudioOutput
import org.lisdev.tunekit.core.audio.appAudioSession
import org.lisdev.tunekit.core.audio.createAudioOutput
import org.lisdev.tunekit.core.dsp.SignalGenerator
import org.lisdev.tunekit.core.dsp.Waveform
import org.lisdev.tunekit.core.music.Note
import org.lisdev.tunekit.core.music.noteFrequency
import org.lisdev.tunekit.core.settings.GeneratorSettings
import org.lisdev.tunekit.core.settings.TunerSettings
import org.lisdev.tunekit.core.telemetry.DebugTelemetry
import org.lisdev.tunekit.features.tuner.TunerSettingsGraph
import kotlin.concurrent.Volatile

/**
 * ViewModel of the frequency generator screen.
 *
 * Owns the streaming [AudioOutput], the [SignalGenerator] rendered into it
 * and the playback lifecycle: playback only starts on an explicit user
 * action, stops with a short fade-out and release when the screen is left or
 * the application goes to the background, and is never resumed
 * automatically. The persistent settings (frequency, waveform, step) come
 * from the shared [GeneratorSettingsGraph] repository and are applied to the
 * synthesizer live, so frequency and waveform changes are seamless with a
 * continuous phase. The A4 reference pitch observed from the shared tuner
 * repository drives the nearest note label and the synthesizer keyboard
 * frequencies.
 *
 * @param repository Shared generator settings repository.
 * @param output Streaming audio output owned by this ViewModel; reused after
 * stops.
 * @param a4Source Live stream of the tuner A4 reference pitch.
 * @param audioSession Shared audio session with the foreground state.
 * @param externalScope Scope for background work; tests inject a test scope
 * so the ViewModel never touches `Dispatchers.Main`.
 * @param sampleRate Output sample rate in hertz.
 */
class GeneratorViewModel internal constructor(
    private val repository: GeneratorSettingsRepository,
    private val output: AudioOutput,
    private val a4Source: Flow<Float> = flowOf(TunerSettings.DEFAULT_A4),
    private val audioSession: AppAudioSession = AppAudioSession(initialForeground = true),
    private val externalScope: CoroutineScope? = null,
    sampleRate: Int = AudioFormatSpec.SAMPLE_RATE,
) : ViewModel(), ScreenActivationAware {

    /**
     * Public no-argument constructor used by the platform ViewModel factory;
     * tests inject deterministic collaborators through the internal
     * constructor instead.
     */
    constructor() : this(
        repository = GeneratorSettingsGraph.repository,
        output = createAudioOutput(),
        a4Source = TunerSettingsGraph.observeA4Reference(),
        audioSession = appAudioSession,
    )

    /** Scope of the background work. */
    private val scope: CoroutineScope by lazy { externalScope ?: viewModelScope }

    /** Shared persistent generator settings. */
    val settings: StateFlow<GeneratorSettings> = repository.settings

    private val synth = SignalGenerator(
        sampleRate = sampleRate,
        initialFrequencyHz = GeneratorSettings.DEFAULT_FREQUENCY_HZ.toDouble(),
        initialWaveform = Waveform.Sine,
    )

    private val _uiState = MutableStateFlow(GeneratorUiState())

    /** Slowly changing UI state: mode, playing flag, A4, keyboard octave. */
    val uiState: StateFlow<GeneratorUiState> = _uiState.asStateFlow()

    /** Whether the output stream is currently open (including the fade-out window). */
    @Volatile
    private var outputActive: Boolean = false

    /** Whether the generator screen is currently displayed. */
    @Volatile
    private var screenActive: Boolean = false

    /** Latest foreground state reported by the shared audio session. */
    @Volatile
    private var foreground: Boolean = audioSession.foreground.value

    /** Pending release of the output after the stop fade-out has played out. */
    private var releaseJob: Job? = null

    init {
        scope.launch { repository.load() }
        scope.launch {
            try {
                a4Source.collect { reference ->
                    if (reference.isFinite() && reference > 0f) {
                        _uiState.update { it.copy(a4ReferenceHz = reference) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep the last valid A4 reference if the source fails.
            }
        }
        scope.launch {
            audioSession.foreground.collect { active ->
                foreground = active
                if (!active) {
                    stopPlayback()
                } else {
                    updateWarmStream()
                }
            }
        }
        scope.launch {
            repository.settings.collect { settings -> applySettings(settings) }
        }
    }

    /**
     * Reports whether the generator screen is displayed. Leaving the screen
     * stops playback immediately (with the usual short fade-out) and
     * returning does not resume it automatically; in [GeneratorMode.Synth]
     * the silent output stream is reopened on return so the first key press
     * stays responsive.
     *
     * @param active Whether the generator screen is displayed.
     */
    override fun setScreenActive(active: Boolean) {
        screenActive = active
        if (active) {
            updateWarmStream()
        } else {
            stopPlayback()
        }
    }

    /**
     * Starts or stops the oscillator mode playback. Ignored in
     * [GeneratorMode.Synth], where sound is produced only while a keyboard
     * key is held.
     */
    fun togglePlayback() {
        if (_uiState.value.mode != GeneratorMode.Oscillator) return
        if (_uiState.value.isPlaying) {
            stopPlayback()
        } else {
            startPlayback()
        }
    }

    /**
     * Stops any active playback with a short fade-out and releases the output
     * device only after the fade-out samples have played out of the output
     * buffer (plus [RELEASE_MARGIN_MS]), so stopping never cuts the tone
     * abruptly. Idempotent and safe to call from lifecycle callbacks.
     */
    fun stopPlayback() {
        stopTone()
        scheduleReleaseIfOutputActive()
    }

    /**
     * Selects the operating mode. The mode is not persisted. Switching from
     * the oscillator to the synthesizer fades any tone out and keeps the
     * output stream open as a warm silent stream for low-latency key
     * presses; switching back to the oscillator stops and releases the
     * stream after the fade-out.
     *
     * @param mode New operating mode.
     */
    fun setMode(mode: GeneratorMode) {
        if (_uiState.value.mode == mode) return
        if (mode == GeneratorMode.Synth) {
            stopTone()
            _uiState.update { it.copy(mode = mode, pressedNote = null) }
            updateWarmStream()
        } else {
            _uiState.update { it.copy(mode = mode, pressedNote = null) }
            stopPlayback()
        }
    }

    /**
     * Sets the frequency from the logarithmic scale or from the keyboard
     * input dialog, clamped to the supported range and rounded to 0.1 Hz.
     *
     * @param frequencyHz Requested frequency in hertz.
     */
    fun setFrequencyFromScale(frequencyHz: Float) {
        applyFrequency(frequencyHz, roundToTenth = true)
    }

    /**
     * Sets the frequency from the keyboard input dialog, clamped to the
     * supported range and rounded to 0.1 Hz.
     *
     * @param frequencyHz Parsed frequency in hertz.
     */
    fun setFrequencyInput(frequencyHz: Float) {
        applyFrequency(frequencyHz, roundToTenth = true)
    }

    /** Increases the frequency by the selected step, clamped to 20 kHz. */
    fun increaseFrequency() {
        stepFrequency(direction = 1)
    }

    /** Decreases the frequency by the selected step, clamped to 20 Hz. */
    fun decreaseFrequency() {
        stepFrequency(direction = -1)
    }

    /**
     * Selects the waveform and applies it to the synthesizer with a
     * crossfade when playing.
     *
     * @param waveform New waveform.
     */
    fun setWaveform(waveform: Waveform) {
        if (repository.settings.value.waveform == waveform) return
        repository.update { it.copy(waveform = waveform) }
        synth.setWaveform(waveform)
    }

    /**
     * Selects the step of the minus/plus frequency buttons. Values outside
     * [GeneratorSettings.STEP_OPTIONS] are ignored.
     *
     * @param stepHz Step in hertz.
     */
    fun setStepHz(stepHz: Float) {
        if (stepHz !in GeneratorSettings.STEP_OPTIONS) return
        if (repository.settings.value.stepHz == stepHz) return
        repository.update { it.copy(stepHz = stepHz) }
    }

    /**
     * Presses a key of the synthesizer keyboard: sets the frequency to the
     * note frequency tuned by the current A4 reference (without rounding, so
     * the pitch stays exact) and starts or continues playback. Calling it
     * again with another note while a key is held glides the monophonic
     * synthesizer to the new pitch without restarting the stream. Ignored
     * outside [GeneratorMode.Synth].
     *
     * @param note Note to play.
     */
    fun pressNote(note: Note) {
        if (_uiState.value.mode != GeneratorMode.Synth) return
        val frequencyHz = noteFrequency(note, _uiState.value.a4ReferenceHz)
        applyFrequency(frequencyHz, roundToTenth = false)
        _uiState.update { it.copy(pressedNote = note) }
        if (!_uiState.value.isPlaying) {
            startPlayback()
        }
    }

    /**
     * Releases the held synthesizer key: clears the pressed key and fades the
     * tone out over [SignalGenerator.FADE_DURATION_MS]. The output stream
     * stays open as a warm silent stream while the synthesizer mode is
     * active, so the next key press starts without recreating the platform
     * output. Ignored outside [GeneratorMode.Synth].
     */
    fun releaseNote() {
        if (_uiState.value.mode != GeneratorMode.Synth) return
        if (_uiState.value.isPlaying) {
            stopTone()
        } else if (_uiState.value.pressedNote != null) {
            _uiState.update { it.copy(pressedNote = null) }
        }
    }

    /** Raises the synthesizer keyboard by one octave, up to `C8`. */
    fun increaseKeyboardOctave() {
        setKeyboardOctave(_uiState.value.keyboardOctave + 1)
    }

    /** Lowers the synthesizer keyboard by one octave, down to `C1`. */
    fun decreaseKeyboardOctave() {
        setKeyboardOctave(_uiState.value.keyboardOctave - 1)
    }

    /**
     * Sets the scientific octave of the first synthesizer key, clamped to
     * [MIN_KEYBOARD_OCTAVE]..[MAX_KEYBOARD_OCTAVE].
     *
     * @param octave Requested octave.
     */
    fun setKeyboardOctave(octave: Int) {
        val clamped = octave.coerceIn(MIN_KEYBOARD_OCTAVE, MAX_KEYBOARD_OCTAVE)
        _uiState.update { it.copy(keyboardOctave = clamped) }
    }

    override fun onCleared() {
        releaseJob?.cancel()
        releaseJob = null
        synth.setPlaying(false)
        if (outputActive) {
            outputActive = false
            output.stop()
        }
        repository.flush()
        super.onCleared()
    }

    /** Applies the shared persistent settings to the live synthesizer. */
    private fun applySettings(settings: GeneratorSettings) {
        synth.setFrequencyHz(settings.frequencyHz.toDouble())
        synth.setWaveform(settings.waveform)
    }

    /**
     * Applies [direction] steps of the selected step size to the frequency.
     *
     * @param direction `+1` to increase, `-1` to decrease.
     */
    private fun stepFrequency(direction: Int) {
        val current = repository.settings.value
        val target = current.frequencyHz + direction * current.stepHz
        applyFrequency(target, roundToTenth = true)
    }

    /**
     * Updates the shared frequency and the live synthesizer immediately.
     *
     * @param value Requested frequency in hertz.
     * @param roundToTenth Whether to round to 0.1 Hz.
     */
    private fun applyFrequency(value: Float, roundToTenth: Boolean) {
        val normalized = normalizeGeneratorFrequency(value, roundToTenth = roundToTenth)
        synth.setFrequencyHz(normalized.toDouble())
        if (repository.settings.value.frequencyHz == normalized) return
        repository.update { it.copy(frequencyHz = normalized) }
    }

    /** Fades the tone out (if any) without releasing the output stream. */
    private fun stopTone() {
        val wasPlaying = _uiState.value.isPlaying
        if (wasPlaying) {
            _uiState.update { it.copy(isPlaying = false, pressedNote = null) }
        } else if (_uiState.value.pressedNote != null) {
            _uiState.update { it.copy(pressedNote = null) }
        }
        synth.setPlaying(false)
        if (wasPlaying) {
            val current = repository.settings.value
            DebugTelemetry.log("generator") {
                "stop freq=${current.frequencyHz} waveform=${current.waveform} step=${current.stepHz}"
            }
        }
    }

    /**
     * Schedules the release of the open output stream after the fade-out has
     * been rendered and has played out of the platform buffer.
     */
    private fun scheduleReleaseIfOutputActive() {
        if (!outputActive) {
            synth.setPlaying(false)
            return
        }
        if (releaseJob?.isActive == true) return
        releaseJob = scope.launch {
            delay(releaseDelayMs())
            releaseOutput()
        }
    }

    /**
     * Opens a silent warm stream while the synthesizer screen is active and
     * foregrounded, cancelling a pending release if the stream is still open.
     */
    private fun updateWarmStream() {
        if (_uiState.value.mode != GeneratorMode.Synth) return
        if (!screenActive || !foreground) return
        releaseJob?.cancel()
        releaseJob = null
        if (!outputActive) {
            startOutput()
        }
    }

    /** Delay before releasing the output: buffer drain + fade-out + margin. */
    private fun releaseDelayMs(): Long =
        output.bufferDurationMs.coerceAtLeast(0L) +
            SignalGenerator.FADE_DURATION_MS +
            RELEASE_MARGIN_MS

    /** Starts the stream if needed and ramps the tone in. */
    private fun startPlayback() {
        val wasOutputActive = outputActive
        releaseJob?.cancel()
        releaseJob = null
        if (!wasOutputActive) {
            if (!startOutput()) return
        }
        synth.setPlaying(true)
        _uiState.update { it.copy(isPlaying = true) }
        val current = repository.settings.value
        DebugTelemetry.log("generator") {
            "start freq=${current.frequencyHz} waveform=${current.waveform} step=${current.stepHz} " +
                "mode=${_uiState.value.mode} warm=$wasOutputActive"
        }
    }

    /** Opens the platform output and starts rendering the synthesizer into it. */
    private fun startOutput(): Boolean {
        synth.reset()
        return try {
            output.start { buffer -> synth.render(buffer) }
            outputActive = true
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            outputActive = false
            DebugTelemetry.log("generator") { "start_error message=${e.message}" }
            false
        }
    }

    /** Releases the output device after the fade-out delay elapsed. */
    private fun releaseOutput() {
        releaseJob = null
        if (!outputActive) return
        outputActive = false
        output.stop()
    }
}

/**
 * Extra margin on top of the output buffer duration and the fade-out
 * duration before releasing the output device: covers the chunk being
 * rendered and coroutine scheduling jitter so the fade-out always finishes
 * before the platform stream is torn down.
 */
internal const val RELEASE_MARGIN_MS = 40L
