package org.lisdev.tunekit.features.tuner

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.yield
import kotlin.concurrent.Volatile

/**
 * Deterministic cold [TunerMeasurementSource] for host tests.
 *
 * Every collection replays the configured frames from the beginning, so a
 * test can drive the measurement loop without a microphone or Android
 * runtime. The source is test-only: the app never wires it into the UI.
 *
 * @param frames Pitch frames emitted by every collection.
 */
internal class MockTunerSource(
    private val frames: List<PitchFrame>,
) : TunerMeasurementSource {

    /** Set by [stop]; makes the running collection end at the next frame. */
    @Volatile
    private var stopped = false

    override fun frames(): Flow<PitchFrame> = flow {
        for (frame in frames) {
            if (stopped) break
            emit(frame)
            yield()
        }
    }

    override fun stop() {
        stopped = true
    }
}
