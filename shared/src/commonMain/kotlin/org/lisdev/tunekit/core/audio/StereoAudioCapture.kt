package org.lisdev.tunekit.core.audio

import kotlinx.coroutines.flow.Flow

/**
 * One captured block of PCM frames with one or two channels.
 *
 * Buffers are owned by the capture pool and are reused after [StereoAudioCapture.recycle];
 * the consumer must copy any data it needs before recycling the chunk.
 *
 * @property left Samples of the left (or only mono) channel normalized to
 * `-1f..1f`.
 * @property right Samples of the right channel normalized to `-1f..1f`, or
 * `null` when the capture fell back to mono.
 * @property frameCount Number of valid frames in the chunk.
 * @property processedSource Whether the chunk came from the generic `MIC`
 * audio source whose AGC or noise suppression may affect the measured level;
 * `UNPROCESSED` and `VOICE_RECOGNITION` are reported as clean sources.
 */
class StereoAudioChunk(
    val left: FloatArray,
    val right: FloatArray?,
    val frameCount: Int,
    val processedSource: Boolean = false,
) {
    /** Whether the chunk carries two independent channels. */
    val isStereo: Boolean
        get() = right != null
}

/**
 * Platform microphone capture that prefers a stereo stream and falls back
 * to mono when the device or audio source cannot provide two channels.
 *
 * Like [AudioCapture], a single instance owns at most one capture stream at
 * a time: [start] returns a cold flow of 512-frame chunks, the microphone is
 * opened when the flow is collected and released when the collection ends or
 * [stop] is called. Chunks use a small bounded channel that drops the oldest
 * pending chunk when the consumer falls behind. On Android the stream is
 * 44.1 kHz 16-bit PCM converted to floating-point samples; stereo capture
 * tries `CHANNEL_IN_STEREO` across the same source fallback order
 * (`UNPROCESSED` → `VOICE_RECOGNITION` → `MIC`) and falls back to
 * `CHANNEL_IN_MONO` if no stereo source initializes.
 */
expect class StereoAudioCapture() {

    /**
     * Starts the capture and returns the stream of audio chunks.
     *
     * Collecting the flow blocks the caller while the device produces
     * chunks, so it must be collected off the main thread. Only one
     * collection may be active at a time. The flow fails with
     * [MicrophonePermissionDeniedException] when the runtime permission is
     * not granted and with [IllegalStateException] for device-level
     * failures or usage violations.
     *
     * @return Cold flow of captured chunks; [StereoAudioChunk.isStereo]
     * tells whether the active stream has two channels.
     */
    fun start(): Flow<StereoAudioChunk>

    /**
     * Returns a consumed chunk to the capture pool for reuse.
     *
     * @param chunk Chunk received from [start]; foreign chunks are ignored.
     */
    fun recycle(chunk: StereoAudioChunk)

    /**
     * Stops the capture, interrupting the blocking read and releasing the
     * device resources. Safe to call multiple times and from any thread.
     * After [stop] the instance refuses to start again.
     */
    fun stop()
}
