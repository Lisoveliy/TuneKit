package org.lisdev.tunekit.features.generator

import org.lisdev.tunekit.core.audio.AudioOutput

/**
 * In-memory [AudioOutput] for host tests: records starts and stops and lets
 * tests pull rendered buffers through [render].
 */
internal class FakeAudioOutput : AudioOutput {

    /** Render callback of the active stream, `null` when stopped. */
    var fill: ((FloatArray) -> Unit)? = null

    /** Whether a stream is currently active. */
    var active: Boolean = false

    /** Number of [start] calls, including failed ones. */
    var startCalls: Int = 0

    /** Number of [stop] calls on an active stream. */
    var stopCalls: Int = 0

    /** When `true`, the next [start] calls fail like a missing audio device. */
    var failOnStart: Boolean = false

    /** Simulated duration of audio queued inside the platform output buffer. */
    override var bufferDurationMs: Long = 0L

    override fun start(fill: (FloatArray) -> Unit) {
        startCalls += 1
        if (active) throw IllegalStateException("AudioOutput is already running")
        if (failOnStart) throw IllegalStateException("AudioTrack initialization failed")
        active = true
        this.fill = fill
    }

    override fun stop() {
        if (active) stopCalls += 1
        active = false
        fill = null
    }

    /**
     * Pulls one rendered buffer from the active stream; returns zeros when
     * no stream is active.
     *
     * @param buffer Buffer to fill; defaults to a fresh 512-sample chunk.
     */
    fun render(buffer: FloatArray = FloatArray(512)): FloatArray {
        fill?.invoke(buffer)
        return buffer
    }
}
