package org.lisdev.tunekit.features.noisemeter

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.lisdev.tunekit.core.audio.StereoAudioChunk

/**
 * Deterministic [NoiseCapture] fake driven by the test: chunks are pushed
 * through [send], [recycled] records every returned chunk and [stopped]
 * reports whether the capture was stopped.
 */
internal class FakeNoiseCapture : NoiseCapture {

    private val channel = Channel<StereoAudioChunk>(Channel.UNLIMITED)

    /** Chunks returned through [recycle] in arrival order. */
    val recycled = mutableListOf<StereoAudioChunk>()

    /** Whether the returned flow has started collecting. */
    var started = false
        private set

    /** Whether [stop] has been called. */
    var stopped = false
        private set

    override fun start(): Flow<StereoAudioChunk> = flow {
        started = true
        try {
            for (chunk in channel) {
                emit(chunk)
            }
        } finally {
            channel.cancel()
        }
    }

    override fun recycle(chunk: StereoAudioChunk) {
        recycled += chunk
    }

    override fun stop() {
        stopped = true
        channel.close()
    }

    /**
     * Pushes one captured chunk into the stream.
     *
     * @param chunk Chunk to emit.
     */
    fun send(chunk: StereoAudioChunk) {
        check(channel.trySend(chunk).isSuccess) { "The capture is already closed" }
    }
}
