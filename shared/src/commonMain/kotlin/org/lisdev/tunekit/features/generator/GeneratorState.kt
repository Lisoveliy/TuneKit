package org.lisdev.tunekit.features.generator

import androidx.compose.runtime.Immutable
import org.lisdev.tunekit.core.music.Note
import org.lisdev.tunekit.core.settings.A4Reference

/**
 * Operating mode of the frequency generator screen.
 */
enum class GeneratorMode {
    /** Oscillator mode: continuous Play/Stop output and the settings panel. */
    Oscillator,

    /** Synth mode: on-screen note keyboard instead of Play/Stop and settings. */
    Synth,
}

/**
 * Slowly changing UI state of the frequency generator screen.
 *
 * The persistent settings (frequency, waveform, step) are exposed separately
 * through [GeneratorViewModel.settings], so edits to them never recreate this
 * state holder.
 *
 * @property mode Selected operating mode; not persisted by specification.
 * @property isPlaying Whether the generator is currently producing sound.
 * @property a4ReferenceHz A4 reference pitch from the shared application
 * settings, used for the nearest note label and the synthesizer keyboard
 * frequencies.
 * @property keyboardOctave Scientific octave of the first key of the
 * synthesizer keyboard, clamped to [MIN_KEYBOARD_OCTAVE]..[MAX_KEYBOARD_OCTAVE].
 * @property pressedNote Note currently held on the synthesizer keyboard, or
 * `null` when no key is pressed.
 */
@Immutable
data class GeneratorUiState(
    val mode: GeneratorMode = GeneratorMode.Oscillator,
    val isPlaying: Boolean = false,
    val a4ReferenceHz: Float = A4Reference.DEFAULT_HZ,
    val keyboardOctave: Int = DEFAULT_KEYBOARD_OCTAVE,
    val pressedNote: Note? = null,
)

/** Default scientific octave of the first synthesizer key. */
internal const val DEFAULT_KEYBOARD_OCTAVE = 4

/** Lowest scientific octave of the first synthesizer key (`C1` ≈ 32.7 Hz). */
internal const val MIN_KEYBOARD_OCTAVE = 1

/** Highest scientific octave of the first synthesizer key in one-octave mode (`C9` ≈ 8.4 kHz). */
internal const val MAX_KEYBOARD_OCTAVE = 9

/**
 * Highest scientific octave of the first synthesizer key in two-octave mode:
 * `C8` with two octaves ends at `B9` (≈ 15.8 kHz), staying below 20 kHz.
 */
internal const val MAX_KEYBOARD_OCTAVE_TWO_OCTAVES = 8
