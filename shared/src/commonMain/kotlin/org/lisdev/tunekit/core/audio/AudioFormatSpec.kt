package org.lisdev.tunekit.core.audio

/**
 * Audio format shared by microphone capture, measurement and playback.
 *
 * Keeping the format in one place prevents the capture, the pitch estimator
 * and the beep synthesizer from silently drifting to different sample rates,
 * which would make the pitch measurement wrong without an obvious failure.
 * The values describe the mono 16-bit PCM stream used by the tuner.
 */
object AudioFormatSpec {

    /** Sample rate of the tuner audio stream in hertz. */
    const val SAMPLE_RATE = 44_100

    /** Number of channels in the mono stream. */
    const val CHANNEL_COUNT = 1

    /** Bits per PCM sample. */
    const val BITS_PER_SAMPLE = 16

    /** Bytes per PCM sample. */
    const val BYTES_PER_SAMPLE = BITS_PER_SAMPLE / 8

    /** Bytes of one PCM frame (all channels). */
    const val BYTES_PER_FRAME = CHANNEL_COUNT * BYTES_PER_SAMPLE
}
