package org.lisdev.tunekit.core.audio

import kotlinx.coroutines.flow.Flow

/**
 * Platform microphone capture used by the tuner.
 *
 * A single instance owns at most one capture stream at a time. [start]
 * returns a cold flow of mono chunks; the underlying device is opened and
 * read on a dedicated background thread once the flow is collected, and it
 * is released when the collection ends or [stop] is invoked. On Android the
 * implementation is backed by `AudioRecord` capturing mono 44.1 kHz 16-bit
 * PCM converted to `Float` samples normalized to `-1f..1f`.
 */
expect class AudioCapture() {

    /**
     * Starts the capture and returns the stream of audio chunks.
     *
     * Collecting the flow blocks the caller while the device produces
     * chunks, so it must be collected off the main thread. When the capture
     * cannot be started (missing permission, no microphone, unsupported
     * format), the flow fails with an exception that the caller can catch
     * to fall back to alternative measurements.
     *
     * @return Cold flow of mono PCM chunks normalized to `-1f..1f`.
     */
    fun start(): Flow<FloatArray>

    /**
     * Stops the capture, interrupting the blocking read and releasing the
     * device resources. Safe to call multiple times and from any thread.
     */
    fun stop()
}