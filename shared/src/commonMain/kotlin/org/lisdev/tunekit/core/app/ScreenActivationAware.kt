package org.lisdev.tunekit.core.app

/**
 * Implemented by tool ViewModels whose work (microphone capture, tone
 * playback) must run only while their screen is actually displayed.
 *
 * Activity-scoped ViewModels outlive tab switches, so the screen reports
 * its composition lifecycle through this contract: the ViewModel sets the
 * flag to `true` while its screen is composed and to `false` when the user
 * leaves the tab. The ViewModel combines it with [org.lisdev.tunekit.core.audio.AppAudioSession.foreground]
 * (app background) and the permission status.
 */
interface ScreenActivationAware {

    /**
     * Reports whether the owning screen is currently displayed.
     *
     * @param active `true` when the screen entered the composition, `false`
     * when it left it.
     */
    fun setScreenActive(active: Boolean)
}
