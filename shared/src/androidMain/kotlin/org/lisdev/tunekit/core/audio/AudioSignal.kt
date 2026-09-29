package org.lisdev.tunekit.core.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.jvm.Volatile
import kotlin.math.PI
import kotlin.math.sin

/**
 * Android implementation of [AudioSignal] backed by [AudioTrack] playing a
 * static PCM buffer with a short fade in and out.
 *
 * The synthesized PCM of the beep is built once and cached across the
 * beeps; each beep writes it into a fresh static [AudioTrack] and releases
 * the track once the playback head reports that the whole buffer was
 * presented (bounded by [RELEASE_TIMEOUT_MS]) instead of guessing the end
 * by a wall-clock delay. The playback jobs run in a dedicated [scope]
 * cancelled by [cancel].
 */
actual class AudioSignal {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Whether a beep is currently being played; rejects the overlapping ones. */
    private val playing = AtomicBoolean(false)

    /** Beep PCM synthesized on the first use, shared by all the beeps. */
    @Volatile
    private var cachedBeep: ShortArray? = null

    actual fun playHitBeep() {
        // compareAndSet instead of a check-then-act on a Job slot: two
        // concurrent invocations cannot both pass the guard.
        if (!playing.compareAndSet(false, true)) return
        scope.launch {
            try {
                playBeep()
            } catch (e: CancellationException) {
                // Never swallow the cancellation of the scope: it must
                // propagate to the caller of cancel() so the coroutine
                // finishes in the cancelled state.
                throw e
            } catch (_: Exception) {
                // Playback failures (e.g. no audio hardware) are silent per
                // the specification of playHitBeep.
            } finally {
                playing.set(false)
            }
        }
    }

    actual fun cancel() {
        scope.cancel()
    }

    /** Writes the beep buffer to a static track, plays it and releases it. */
    private suspend fun playBeep() {
        val samples = beepSamples()
        val track = createTrack(samples.size) ?: return
        try {
            if (track.write(samples, 0, samples.size) != samples.size) return
            track.play()
            awaitPlaybackEnd(track, samples.size)
        } finally {
            releaseTrack(track)
        }
    }

    /**
     * Returns the synthesized beep PCM, computed once on the first call
     * and cached for all the subsequent beeps.
     */
    private fun beepSamples(): ShortArray {
        cachedBeep?.let { return it }
        synchronized(this) {
            cachedBeep?.let { return it }
            val frames = (SAMPLE_RATE * BEEP_DURATION_MS / 1000L).toInt()
            val pcm = beepPcm(
                frames = frames,
                frequencyHz = BEEP_FREQUENCY_HZ,
                sampleRate = SAMPLE_RATE,
                fadeFrames = FADE_FRAMES,
                amplitude = AMPLITUDE,
            )
            cachedBeep = pcm
            return pcm
        }
    }

    /**
     * Suspends until the static buffer has been fully presented or the
     * track leaves the playing state, bounded by [RELEASE_TIMEOUT_MS]: the
     * release is driven by the actual playback head instead of a wall-clock
     * estimate, so fast devices release promptly and slow ones get the
     * bounded timeout instead of a naively wrong delay. The marker
     * guarantees periodic head updates while the buffer plays.
     */
    private suspend fun awaitPlaybackEnd(track: AudioTrack, totalFrames: Int) {
        runCatching { track.setNotificationMarkerPosition((totalFrames - 1).coerceAtLeast(0)) }
        var waitedMs = 0L
        while (waitedMs < RELEASE_TIMEOUT_MS) {
            if (track.playbackHeadPosition >= totalFrames ||
                track.playState != AudioTrack.PLAYSTATE_PLAYING
            ) {
                return
            }
            delay(HEAD_POLL_MS)
            waitedMs += HEAD_POLL_MS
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

        /**
         * Bound of the playback-head wait: covers the beep duration with a
         * generous margin for slow devices; a head that never reports the
         * end still releases the track after this timeout.
         */
        const val RELEASE_TIMEOUT_MS = 500L

        /** Interval of the playback-head polling while the beep plays. */
        const val HEAD_POLL_MS = 10L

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