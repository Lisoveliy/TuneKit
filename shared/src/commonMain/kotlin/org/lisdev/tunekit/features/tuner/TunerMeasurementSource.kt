package org.lisdev.tunekit.features.tuner

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.lisdev.tunekit.core.audio.AudioCapture
import org.lisdev.tunekit.core.dsp.PitchAlgorithm
import org.lisdev.tunekit.core.dsp.createPitchDetector

/**
 * Source of pitch frames for the tuner measurement loop.
 *
 * A source is created for every capture attempt; [frames] returns a cold
 * flow that starts the underlying input when it is collected, and [stop]
 * releases that input even while the flow is being collected. The
 * abstraction lets the ViewModel run against the microphone in production
 * and against a deterministic source in tests.
 */
internal interface TunerMeasurementSource {

    /**
     * Returns the cold stream of pitch frames. Each collection starts a new
     * measurement session; the flow ends when the input ends, fails or
     * [stop] is called.
     */
    fun frames(): Flow<PitchFrame>

    /**
     * Stops the running measurement session and releases its input. Safe to
     * call multiple times and from any thread.
     */
    fun stop()
}

/**
 * Microphone-backed [TunerMeasurementSource].
 *
 * Collects the platform [AudioCapture], feeds every PCM chunk into the
 * streaming [TunerMeasurementEngine], recycles the chunk as soon as its
 * frames are consumed and emits the produced pitch frames. The engine and
 * the capture are created for every attempt, so a failed capture never
 * leaves smoothing state from the previous stream behind.
 *
 * @param capture Capture instance of this attempt.
 * @param algorithm Pitch detection backend of this attempt.
 */
internal class AudioTunerMeasurementSource(
    private val capture: AudioCapture = AudioCapture(),
    algorithm: PitchAlgorithm = PitchAlgorithm.Yin,
) : TunerMeasurementSource {

    /** Streaming measurement pipeline of this attempt. */
    private val engine = TunerMeasurementEngine(detector = createPitchDetector(algorithm))

    override fun frames(): Flow<PitchFrame> = flow {
        capture.start().collect { chunk ->
            val frames = try {
                engine.process(chunk)
            } finally {
                capture.recycle(chunk)
            }
            for (frame in frames) {
                emit(frame)
            }
        }
    }

    override fun stop() {
        capture.stop()
    }
}
