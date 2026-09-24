package org.lisdev.tunekit.core.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin
import kotlin.time.Duration.Companion.milliseconds

/**
 * Android implementation of [AudioSignal] backed by [AudioTrack] playing a
 * static PCM buffer with a short fade in and out.
 */
actual class AudioSignal {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var playback: Job? = null

    actual fun playHitBeep() {
        if (playback?.isActive == true) return
        playback = scope.launch {
            runCatching { playBeep() }
        }
    }

    /** Writes the beep buffer to a static track, plays it and releases it. */
    private suspend fun playBeep() {
        val frames = (SAMPLE_RATE * BEEP_DURATION_MS / 1000L).toInt()
        val samples = beepPcm(
            frames = frames,
            frequencyHz = BEEP_FREQUENCY_HZ,
            sampleRate = SAMPLE_RATE,
            fadeFrames = FADE_FRAMES,
            amplitude = AMPLITUDE,
        )
        val track = createTrack(frames) ?: return
        try {
            if (track.write(samples, 0, samples.size) != samples.size) return
            track.play()
            delay((BEEP_DURATION_MS + RELEASE_MARGIN_MS).milliseconds)
        } finally {
            releaseTrack(track)
        }
    }

    /**
     * Builds a static mono [AudioTrack]; `null` on failure.
     *
     * A track created in [AudioTrack.MODE_STATIC] starts in
     * [AudioTrack.STATE_NO_STATIC_DATA] (not [AudioTrack.STATE_INITIALIZED])
     * and only becomes initialized after the first successful `write()`, so
     * both of those states are accepted here and `STATE_UNINITIALIZED` is
     * treated as a failure.
     */
    private fun createTrack(frames: Int): AudioTrack? {
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val format = AudioFormat.Builder()
            .setSampleRate(SAMPLE_RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(format)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(frames * BYTES_PER_FRAME)
                .build()
        }.getOrNull()
        if (track == null || track.state == AudioTrack.STATE_UNINITIALIZED) {
            track?.let { runCatching { it.release() } }
            return null
        }
        return track
    }

    /** Stops and releases the track; never throws. */
    private fun releaseTrack(track: AudioTrack) {
        runCatching { track.stop() }
        runCatching { track.release() }
    }

    private companion object {
        /** Playback sample rate in hertz. */
        const val SAMPLE_RATE = 44_100

        /** Beep frequency of the specification in hertz. */
        const val BEEP_FREQUENCY_HZ = 1000f

        /** Beep duration of the specification in milliseconds. */
        const val BEEP_DURATION_MS = 80L

        /** Extra time given to the playback before the release. */
        const val RELEASE_MARGIN_MS = 40L

        /** Fade duration in frames: about 5 ms per side. */
        const val FADE_FRAMES = 220

        /** Peak amplitude of the beep; below clipping even with the fades. */
        const val AMPLITUDE = 0.8f

        /** Bytes per 16-bit PCM frame. */
        const val BYTES_PER_FRAME = 2
    }
}

/**
 * Synthesizes the beep PCM: a sine of the given frequency and duration with
 * a linear fade in and out to avoid clicks.
 *
 * @param frames Total beep length in frames.
 * @param frequencyHz Sine frequency in hertz.
 * @param sampleRate Sample rate in hertz.
 * @param fadeFrames Fade length in frames on each side.
 * @param amplitude Peak amplitude of the sine; `0f..1f`.
 * @return 16-bit PCM samples scaled by `Short.MAX_VALUE`.
 */
private fun beepPcm(
    frames: Int,
    frequencyHz: Float,
    sampleRate: Int,
    fadeFrames: Int,
    amplitude: Float,
): ShortArray {
    val samples = ShortArray(frames)
    for (index in 0 until frames) {
        val fade = when {
            index < fadeFrames -> index.toFloat() / fadeFrames
            index >= frames - fadeFrames -> (frames - index).toFloat() / fadeFrames
            else -> 1f
        }
        val value = amplitude * fade * sin(2.0 * PI * frequencyHz * index / sampleRate)
        samples[index] = (value * Short.MAX_VALUE).toInt().toShort()
    }
    return samples
}
