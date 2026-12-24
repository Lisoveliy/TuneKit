package org.lisdev.tunekit.core.audio

/**
 * Streaming PCM output used by the frequency generator.
 *
 * The output plays mono samples in the format fixed by [AudioFormatSpec]
 * (44.1 kHz, 16-bit PCM). The caller supplies a render callback that fills
 * consecutive buffers with samples normalized to `-1f..1f`; the output
 * invokes it repeatedly from a dedicated background thread until [stop] is
 * called. This keeps the synthesis (phase accumulator, band-limited
 * waveforms, fades) in commonMain while the platform only moves PCM to the
 * audio device.
 *
 * One instance owns at most one active stream. Starting while a stream is
 * already active throws [IllegalStateException]; after [stop] the instance
 * may be started again. A device-level failure (no audio hardware, invalid
 * buffer size) also throws [IllegalStateException]. An exception thrown by
 * the [start] render callback ends the stream and releases the output.
 */
interface AudioOutput {

    /**
     * Estimated duration in milliseconds of audio queued inside the output
     * buffer. The generator uses it to keep the stream running until the
     * fade-out samples have actually been played before releasing the
     * output, so stopping never cuts a tone abruptly. Implementations without
     * an internal buffer may leave the default `0`.
     */
    val bufferDurationMs: Long
        get() = 0L

    /**
     * Opens the platform output and starts calling [fill] from a background
     * thread. Each call must fill the entire supplied buffer with mono PCM
     * samples normalized to `-1f..1f`; the buffer is reused between calls and
     * the implementation clamps out-of-range samples while converting to
     * 16-bit PCM.
     *
     * @param fill Render callback producing the next chunk of audio.
     * @throws IllegalStateException when a stream is already active or the
     * platform output cannot be initialized.
     */
    fun start(fill: (FloatArray) -> Unit)

    /**
     * Stops the stream, interrupts the output loop and releases the platform
     * resources. Safe to call multiple times and from any thread; after
     * returning the instance may be started again.
     */
    fun stop()
}

/**
 * Creates the platform streaming PCM output backing [AudioOutput].
 */
expect fun createAudioOutput(): AudioOutput
