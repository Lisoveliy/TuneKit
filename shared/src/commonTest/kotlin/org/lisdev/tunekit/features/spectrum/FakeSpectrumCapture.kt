package org.lisdev.tunekit.features.spectrum

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Deterministic [SpectrumCapture] fake driven by the test: chunks are pushed
 * through [send], [recycled] records every returned buffer and [stopped]
 * reports whether the capture was stopped.
 */
internal class FakeSpectrumCapture : SpectrumCapture {

    private val channel = Channel<FloatArray>(Channel.UNLIMITED)

    /** Buffers returned through [recycle] in arrival order. */
    val recycled = mutableListOf<FloatArray>()

    /** Whether the returned flow has started collecting. */
    var started = false
        private set

    /** Whether [stop] has been called. */
    var stopped = false
        private set

    override fun start(): Flow<FloatArray> = flow {
        started = true
        try {
            for (chunk in channel) {
                emit(chunk)
            }
        } finally {
            channel.cancel()
        }
    }

    override fun recycle(chunk: FloatArray) {
        recycled += chunk
    }

    override fun stop() {
        stopped = true
        channel.close()
    }

    /**
     * Pushes one PCM chunk into the capture stream.
     *
     * @param chunk Samples to emit.
     */
    fun send(chunk: FloatArray) {
        check(channel.trySend(chunk).isSuccess) { "The capture is already closed" }
    }
}
