package org.lisdev.tunekit.core.audio

/**
 * Platform sound output for short tuner notifications.
 *
 * On Android the implementation is backed by `AudioTrack` playing a short
 * static PCM buffer.
 */
expect class AudioSignal() {

    /**
     * Plays a short (~80 ms) `~1 kHz` confirmation beep with a soft fade in
     * and out to avoid clicks. The playback is asynchronous and does not
     * block the caller; overlapping invocations are ignored while a beep is
     * still playing, and failures (e.g. no audio hardware) are silent.
     */
    fun playHitBeep()
}