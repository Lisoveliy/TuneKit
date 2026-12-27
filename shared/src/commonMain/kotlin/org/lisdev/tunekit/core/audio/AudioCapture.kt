package org.lisdev.tunekit.core.audio

import kotlinx.coroutines.flow.Flow

/**
 * Platform microphone capture used by the tuner.
 *
 * A single instance owns at most one capture stream at a time. [start]
 * returns a cold flow of mono chunks; the underlying device is opened and
 * read on a dedicated background thread once the flow is collected, and it
 * is released when the collection ends or [stop] is invoked.
 *
 * Chunks are handed over through a small bounded channel that drops the
 * oldest pending chunk when the consumer falls behind, so the analysis
 * always receives the freshest audio. Each packed chunk buffer is reused
 * by the capture implementation: the consumer must copy the data it needs
 * before the chunk is recycled with [recycle].
 *
 * On Android the implementation is backed by `AudioRecord` capturing mono
 * 44.1 kHz 16-bit PCM converted to `Float` samples normalized to `-1f..1f`.
 * With [AudioChannelPreference.Sum], [AudioChannelPreference.Left] or
 * [AudioChannelPreference.Right] the capture first tries a stereo stream (the
 * preferred source first, then the automatic fallback order) and emits one
 * mono stream: `Sum` mixes both channels (`(L + R) / 2`), `Left`/`Right` takes
 * that channel; when no stereo source initializes it falls back to the mono
 * capture. [AudioChannelPreference.Mono] keeps the original mono capture
 * directly.
 *
 * @param preferredSource Source selection preference; [AudioSourcePreference.Auto]
 * uses the automatic fallback order (mono `UNPROCESSED` → `VOICE_RECOGNITION`
 * → `MIC`, stereo `UNPROCESSED` → `MIC` → `VOICE_RECOGNITION`).
 * @param channel Channel selection of the emitted mono stream.
 */
expect class AudioCapture(
    preferredSource: AudioSourcePreference = AudioSourcePreference.Auto,
    channel: AudioChannelPreference = AudioChannelPreference.Mono,
) {

    /**
     * Starts the capture and returns the stream of audio chunks.
     *
     * Collecting the flow blocks the caller while the device produces
     * chunks, so it must be collected off the main thread. Only one
     * collection of the returned flow may be active at a time; a second
     * concurrent collection fails.
     *
     * When the capture cannot be started, the flow fails with an exception
     * that the caller can catch to fall back to alternative measurements:
     *
     * - [MicrophonePermissionDeniedException] — the runtime microphone
     *   permission is not granted;
     * - [IllegalStateException] — a device-level failure (no microphone,
     *   unsupported format) or a usage violation ([stop] was called before
     *   the collection, a concurrent collection).
     *
     * @return Cold flow of mono PCM chunks normalized to `-1f..1f`.
     */
    fun start(): Flow<FloatArray>

    /**
     * Returns a previously received chunk buffer to the capture for reuse.
     * The chunk must no longer be accessed afterwards. Arrives after the
     * data was copied out by the consumer, keeping the pooled buffers
     * cycling instead of allocating per chunk.
     *
     * @param chunk Chunk received from [start]; foreign arrays are ignored.
     */
    fun recycle(chunk: FloatArray)

    /**
     * Stops the capture, interrupting the blocking read and releasing the
     * device resources. Safe to call multiple times and from any thread.
     * After [stop] the instance refuses to start: the next collection of
     * [start] fails with [IllegalStateException].
     */
    fun stop()
}

/**
 * Thrown by [AudioCapture.start] when the capture cannot be started because
 * the runtime microphone permission is not granted. Lets the caller tell
 * the permission problem apart from a missing or busy microphone, which
 * fails with a plain [IllegalStateException] instead.
 */
class MicrophonePermissionDeniedException(message: String = "The microphone permission is not granted") :
    IllegalStateException(message)
