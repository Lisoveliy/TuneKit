package org.lisdev.tunekit.features.noisemeter

import kotlinx.coroutines.flow.Flow
import org.lisdev.tunekit.core.audio.AudioSourcePreference
import org.lisdev.tunekit.core.audio.StereoAudioCapture
import org.lisdev.tunekit.core.audio.StereoAudioChunk

/**
 * Microphone capture abstraction of the sound level meter.
 *
 * One instance represents one capture attempt; the production
 * implementation wraps the platform [StereoAudioCapture], while tests
 * substitute a deterministic fake. A stopped instance is not restarted —
 * the ViewModel creates a fresh instance per attempt through its factory.
 */
internal interface NoiseCapture {

    /**
     * Starts capture and returns the cold stream of mono or stereo chunks.
     * Collecting the flow opens the microphone; ending the collection or
     * calling [stop] releases it.
     */
    fun start(): Flow<StereoAudioChunk>

    /**
     * Returns a consumed chunk to the capture for reuse.
     *
     * @param chunk Chunk received from [start].
     */
    fun recycle(chunk: StereoAudioChunk)

    /**
     * Stops the capture session and releases the microphone. Safe to call
     * from any thread and multiple times.
     */
    fun stop()
}

/**
 * [NoiseCapture] backed by the shared platform [StereoAudioCapture].
 *
 * @param preferredSource Source selection preference passed to the platform
 * capture; [AudioSourcePreference.Auto] uses the automatic fallback order.
 * @param capture Platform capture instance of this attempt.
 */
internal class AudioNoiseCapture(
    preferredSource: AudioSourcePreference = AudioSourcePreference.Auto,
    private val capture: StereoAudioCapture = StereoAudioCapture(preferredSource),
) : NoiseCapture {

    override fun start(): Flow<StereoAudioChunk> = capture.start()

    override fun recycle(chunk: StereoAudioChunk) = capture.recycle(chunk)

    override fun stop() = capture.stop()
}
