package org.lisdev.tunekit.core.audio

import kotlinx.coroutines.flow.Flow

/**
 * Preferred microphone audio source of a capture attempt.
 */
enum class AudioSourcePreference {
    /** Automatic selection: unprocessed when supported, then the working source order. */
    Auto,

    /** Raw microphone signal without AGC or noise suppression, when supported. */
    Unprocessed,

    /** Speech recognition source: clean by Android CDD, may be mono-oriented on some devices. */
    VoiceRecognition,

    /** Generic microphone source: vendor processing is possible, usually working stereo. */
    Mic,
    ;

    companion object {
        /**
         * Resolves a persisted source name; unknown or missing names fall
         * back to [Auto].
         */
        fun fromName(name: String?): AudioSourcePreference = entries.firstOrNull { it.name == name } ?: Auto
    }
}

/**
 * Microphone channel selection of a capture attempt.
 */
enum class AudioChannelPreference {
    /** Single channel of a mono stream (the original mono capture path). */
    Mono,

    /** Both stereo channels summed into one mono stream, falling back to [Mono]. */
    Sum,

    /** Left channel of a stereo stream, falling back to [Mono]. */
    Left,

    /** Right channel of a stereo stream, falling back to [Mono]. */
    Right,
    ;

    companion object {
        /**
         * Resolves a persisted channel name; unknown or missing names fall
         * back to [default].
         */
        fun fromName(name: String?, default: AudioChannelPreference = Mono): AudioChannelPreference =
            entries.firstOrNull { it.name == name } ?: default
    }
}

/**
 * Returns the ordered list of audio sources to try for a capture attempt.
 *
 * [AudioSourcePreference.Auto] keeps the automatic fallback order: stereo
 * prefers the generic `MIC` before `VOICE_RECOGNITION` (on some devices
 * `VOICE_RECOGNITION` initializes a stereo stream without routing the
 * built-in microphones to its channels), mono prefers `VOICE_RECOGNITION`
 * before `MIC`; `UNPROCESSED` goes first when the device advertises it. An
 * explicit preference is tried first with the same fallback order after it,
 * so a source that fails to initialize or is unsupported never breaks the
 * capture. `UNPROCESSED` is omitted when [unprocessedSupported] is `false`.
 *
 * @param preferred Selected source preference.
 * @param unprocessedSupported Whether the device advertises `UNPROCESSED`.
 * @param stereo Whether stereo capture or the mono fallback is being opened.
 * @return Sources in the order they should be attempted.
 */
internal fun audioSourceCandidates(
    preferred: AudioSourcePreference,
    unprocessedSupported: Boolean,
    stereo: Boolean,
): List<AudioSourcePreference> {
    val automatic = if (stereo) {
        listOf(AudioSourcePreference.Mic, AudioSourcePreference.VoiceRecognition)
    } else {
        listOf(AudioSourcePreference.VoiceRecognition, AudioSourcePreference.Mic)
    }
    val automaticOrder = buildList {
        if (unprocessedSupported) add(AudioSourcePreference.Unprocessed)
        addAll(automatic)
    }
    val unprocessedUnavailable = preferred == AudioSourcePreference.Unprocessed && !unprocessedSupported
    if (preferred == AudioSourcePreference.Auto || unprocessedUnavailable) return automaticOrder
    return buildList {
        add(preferred)
        addAll(automaticOrder.filter { it != preferred })
    }
}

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
 * tries `CHANNEL_IN_STEREO` with the preferred source first and the automatic
 * fallback order after it (see [audioSourceCandidates]), and falls back to
 * `CHANNEL_IN_MONO` if no stereo source initializes.
 *
 * @param preferredSource Source selection preference; [AudioSourcePreference.Auto]
 * uses the automatic order (stereo `UNPROCESSED` → `MIC` → `VOICE_RECOGNITION`,
 * mono `UNPROCESSED` → `VOICE_RECOGNITION` → `MIC`).
 */
expect class StereoAudioCapture(preferredSource: AudioSourcePreference = AudioSourcePreference.Auto) {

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
