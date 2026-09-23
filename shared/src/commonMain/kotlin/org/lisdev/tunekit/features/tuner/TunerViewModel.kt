package org.lisdev.tunekit.features.tuner

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.time.Duration.Companion.milliseconds

/** Measurement status of the tuner matching the states from the specification. */
enum class TunerStatus {
    /** No signal or the signal is below the level. */
    Silence,

    /** Signal is being measured; the marker follows the current pitch. */
    Tracking,

    /** The measured pitch is inside the hit threshold. */
    InTune,
}

/**
 * Immutable UI state of the tuner screen exposed by [TunerViewModel].
 *
 * @property centsOffset Current deviation from the target note in cents.
 * @property currentFrequency Currently measured frequency in hertz.
 * @property targetNote Display name of the target note, e.g. `A4`.
 * @property targetFrequency Reference frequency of the target note in hertz.
 * @property status Current measurement status.
 * @property thresholdCents Hit threshold in cents used to derive [TunerStatus.InTune].
 */
data class TunerUiState(
    val centsOffset: Float = 0f,
    val currentFrequency: Float = 440f,
    val targetNote: String = "A4",
    val targetFrequency: Float = 440f,
    val status: TunerStatus = TunerStatus.Silence,
    val thresholdCents: Float = DEFAULT_THRESHOLD_CENTS,
) {
    companion object {
        /** Default hit threshold in cents (±5 cents). */
        const val DEFAULT_THRESHOLD_CENTS = 5f
    }
}

/** Reference note used by the mock data generator. */
private data class MockTarget(val note: String, val frequency: Float)

/**
 * ViewModel of the tuner screen. Provides [TunerUiState] through a [StateFlow]
 * and currently drives it with an animated mock measurement loop: a smooth
 * sweep across the scale, a hold inside the hit threshold and periodic
 * silence, while the target note rotates every cycle.
 *
 * The mock loop will be replaced by the real audio pipeline (AudioRecord + YIN)
 * in a later roadmap step.
 */
class TunerViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(TunerUiState())
    val uiState: StateFlow<TunerUiState> = _uiState.asStateFlow()

    init {
        startMockMeasurement()
    }

    /**
     * Runs an endless mock measurement loop. Every [FRAME_DELAY_MS] the state
     * is recomputed: cents sweep sinusoidally for [SWEEP_SECONDS], then hold
     * inside the threshold for [IN_TUNE_HOLD_SECONDS], then go silent for
     * [SILENCE_SECONDS]. The target note advances once per full cycle.
     */
    private fun startMockMeasurement() {
        viewModelScope.launch {
            var elapsed = 0.0
            var cycleIndex = 0
            var lastCents = 0f
            while (true) {
                delay(FRAME_DELAY_MS.milliseconds)
                elapsed += FRAME_DELAY_MS / 1000.0

                val cycleLength = SWEEP_SECONDS + IN_TUNE_HOLD_SECONDS + SILENCE_SECONDS
                val currentCycle = (elapsed / cycleLength).toInt()
                if (currentCycle > cycleIndex) {
                    cycleIndex = currentCycle
                }
                val target = MOCK_TARGETS[cycleIndex % MOCK_TARGETS.size]
                val phase = elapsed % cycleLength

                val isSilent = phase >= SWEEP_SECONDS + IN_TUNE_HOLD_SECONDS
                val cents = when {
                    phase < SWEEP_SECONDS -> {
                        (MAX_SWEEP_CENTS * sin(2.0 * PI * phase / SWEEP_SECONDS)).toFloat()
                    }

                    isSilent -> lastCents

                    else -> {
                        (IN_TUNE_SWING_CENTS * sin(phase * IN_TUNE_SWING_SPEED)).toFloat()
                    }
                }
                if (!isSilent) {
                    lastCents = cents
                }

                val status = when {
                    isSilent -> TunerStatus.Silence
                    abs(cents) <= TunerUiState.DEFAULT_THRESHOLD_CENTS -> TunerStatus.InTune
                    else -> TunerStatus.Tracking
                }
                val frequency =
                    target.frequency * 2.0.pow(cents / 1200.0).toFloat()

                _uiState.value = TunerUiState(
                    centsOffset = cents,
                    currentFrequency = frequency,
                    targetNote = target.note,
                    targetFrequency = target.frequency,
                    status = status,
                )
            }
        }
    }

    private companion object {
        /** Delay between mock state updates, ~30 FPS. */
        const val FRAME_DELAY_MS = 33L

        /** Duration of the sinusoidal sweep across the scale, seconds. */
        const val SWEEP_SECONDS = 9.0

        /** Duration of the hold inside the hit threshold, seconds. */
        const val IN_TUNE_HOLD_SECONDS = 3.0

        /** Duration of the silence phase, seconds. */
        const val SILENCE_SECONDS = 2.0

        /** Amplitude of the sweep in cents (±45 c of the ±50 c scale). */
        const val MAX_SWEEP_CENTS = 45.0

        /** Small oscillation applied while holding inside the threshold. */
        const val IN_TUNE_SWING_CENTS = 2.5

        /** Angular speed of the in-tune oscillation. */
        const val IN_TUNE_SWING_SPEED = 8.0

        /** Rotating mock targets: note and reference frequency in hertz. */
        val MOCK_TARGETS = listOf(
            MockTarget("A4", 440.00f),
            MockTarget("E5", 659.26f),
            MockTarget("G3", 196.00f),
            MockTarget("D4", 293.66f),
            MockTarget("B3", 246.94f),
            MockTarget("E2", 82.41f),
        )
    }
}
