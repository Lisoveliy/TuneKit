package org.lisdev.tunekit.core.audio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Application-wide audio session state shared by every tool that captures
 * audio from the microphone.
 *
 * The platform entry point reports the runtime microphone permission and
 * the activity foreground state here, so tool ViewModels no longer need to
 * be wired through the Activity individually. A tool combines [foreground]
 * with its own screen-active flag and [permission] to decide whether its
 * capture pipeline may run.
 *
 * The class is injectable for tests: production uses the process-wide
 * [appAudioSession], while a unit test constructs its own instance with the
 * desired initial state.
 *
 * @param initialPermission Permission status before the platform reports
 * anything; [MicrophonePermissionStatus.NotRequested] in production.
 * @param initialForeground Whether the app is foregrounded before the
 * lifecycle reports the first event; `false` in production.
 */
class AppAudioSession(
    initialPermission: MicrophonePermissionStatus = MicrophonePermissionStatus.NotRequested,
    initialForeground: Boolean = false,
) {

    private val _permission = MutableStateFlow(initialPermission)

    /** Current microphone permission status reported by the platform. */
    val permission: StateFlow<MicrophonePermissionStatus> = _permission.asStateFlow()

    private val _foreground = MutableStateFlow(initialForeground)

    /** Whether the application is visible in the foreground. */
    val foreground: StateFlow<Boolean> = _foreground.asStateFlow()

    /**
     * Publishes the latest microphone permission status reported by the
     * platform entry point (permission request result or `onResume` check).
     *
     * @param status New permission status.
     */
    fun updatePermission(status: MicrophonePermissionStatus) {
        _permission.value = status
    }

    /**
     * Publishes the foreground visibility of the application.
     *
     * @param active `true` when the activity reached `STARTED`, `false` when
     * it dropped below it.
     */
    fun setForeground(active: Boolean) {
        _foreground.value = active
    }
}

/**
 * Process-wide audio session wired by the platform entry point and observed
 * by the tool ViewModels. Kept outside the Composition so a configuration
 * change or a tab switch cannot reset the permission/foreground state.
 */
val appAudioSession: AppAudioSession = AppAudioSession()
