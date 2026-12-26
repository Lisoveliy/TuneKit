package org.lisdev.tunekit.features.spectrum

import kotlinx.coroutines.flow.Flow
import org.lisdev.tunekit.core.audio.AudioCapture
import org.lisdev.tunekit.core.audio.AudioChannelPreference
import org.lisdev.tunekit.core.audio.AudioSourcePreference

/**
 * Microphone capture abstraction of the spectrum analyzer.
 *
 * One instance represents one capture attempt; the production
 * implementation wraps the platform [AudioCapture], while tests substitute a
 * deterministic fake. A stopped instance is not restarted — the ViewModel
 * creates a fresh instance per attempt through its factory.
 */
internal interface SpectrumCapture {

    /**
     * Starts capture and returns the cold stream of mono PCM chunks.
     * Collecting the flow opens the microphone; ending the collection or
     * calling [stop] releases it.
     */
    fun start(): Flow<FloatArray>

    /**
     * Returns a consumed chunk buffer to the capture for reuse.
     *
     * @param chunk Chunk received from [start].
     */
    fun recycle(chunk: FloatArray)

    /**
     * Stops the capture session and releases the microphone. Safe to call
     * from any thread and multiple times.
     */
    fun stop()
}

/**
 * [SpectrumCapture] backed by the shared platform [AudioCapture].
 *
 * @param preferredSource Source selection preference passed to the platform
 * capture; [AudioSourcePreference.Auto] uses the automatic fallback order.
 * @param channel Channel selection of the mono input stream: `Sum` mixes the
 * stereo channels, `Left`/`Right` take one channel, falling back to the mono
 * stream when stereo is unavailable.
 * @param capture Platform capture instance of this attempt.
 */
internal class AudioSpectrumCapture(
    preferredSource: AudioSourcePreference = AudioSourcePreference.Auto,
    channel: AudioChannelPreference = AudioChannelPreference.Sum,
    private val capture: AudioCapture = AudioCapture(
        preferredSource = preferredSource,
        channel = channel,
    ),
) : SpectrumCapture {

    override fun start(): Flow<FloatArray> = capture.start()

    override fun recycle(chunk: FloatArray) = capture.recycle(chunk)

    override fun stop() = capture.stop()
}
