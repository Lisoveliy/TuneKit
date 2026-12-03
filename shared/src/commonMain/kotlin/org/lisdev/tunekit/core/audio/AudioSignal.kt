package org.lisdev.tunekit.core.audio

/**
 * Sound feedback of the tuner.
 *
 * The interface keeps the tuner logic independent of the platform player,
 * so tests and previews can substitute a silent implementation.
 */
interface HitSignal {

    /**
     * Plays a short confirmation beep. The playback is asynchronous and
     * does not block the caller; overlapping invocations are ignored while
     * a beep is still playing, and failures are silent.
     */
    fun playHitBeep()

    /**
     * Cancels the pending beep playback and releases the platform output
     * resources. Must be called when the owning scope is cleared; safe to
     * call multiple times and from any thread.
     */
    fun cancel()
}

/**
 * Platform sound output for short tuner notifications.
 *
 * On Android the implementation is backed by `AudioTrack` playing a short
 * static PCM buffer.
 */
expect class AudioSignal() : HitSignal {

    /**
     * Plays a short (~80 ms) `~1 kHz` confirmation beep with a soft fade in
     * and out to avoid clicks. The beep is routed to the media stream so it
     * follows the tool's media volume and is not affected by muted
     * notification channels. The playback is asynchronous and does not
     * block the caller; overlapping invocations are ignored while a beep is
     * still playing, and failures (e.g. no audio hardware) are silent.
     */
    override fun playHitBeep()

    /**
     * Cancels the pending beep playback and releases the platform output
     * resources. Must be called when the owning scope is cleared; safe to
     * call multiple times and from any thread.
     */
    override fun cancel()
}
