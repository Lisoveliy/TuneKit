package org.lisdev.tunekit.core.audio

/**
 * User-facing state of the microphone (`RECORD_AUDIO`) permission. The
 * status is reported by the platform entry point after every permission
 * request result and whenever the host activity returns to the foreground;
 * it drives the permission pop-up of the tuner and gates the capture
 * pipeline.
 */
enum class MicrophonePermissionStatus {

    /** No decision has been made yet; the system dialog has not returned. */
    NotRequested,

    /** The permission is granted; the tuner can capture real audio. */
    Granted,

    /** The permission was denied, but the system can still ask again. */
    Denied,

    /**
     * The permission was denied permanently; it can only be changed in the
     * system settings of the application.
     */
    PermanentlyDenied,
}

/**
 * Whether the microphone permission is currently granted on the platform.
 * Used by the capture pipeline to decide whether a real capture attempt may
 * be started.
 */
expect fun isMicrophonePermissionGranted(): Boolean

/**
 * Platform bindings for UI-triggered microphone permission actions. The
 * bindings are assigned by the platform entry point (on Android the
 * activity hosts the permission request contract and can launch system
 * intents); UI code simply invokes the callbacks. Unassigned callbacks
 * (e.g. inside Compose previews) are no-ops.
 */
object MicrophonePermissionBridge {

    /** Requests the microphone permission through the system dialog. */
    var onRequestPermission: (() -> Unit)? = null

    /** Opens the system settings screen of the application. */
    var onOpenAppSettings: (() -> Unit)? = null
}
