package org.lisdev.tunekit.core.app

/**
 * Platform bindings for the legacy storage permission request used by
 * recordings on Android API 24–28.
 *
 * The Android entry point assigns [onRequestPermission] to launch the system
 * dialog for `WRITE_EXTERNAL_STORAGE`; the recording backend checks the
 * permission when publishing files and falls back to the app-specific
 * directory when it was denied. Unassigned callbacks (e.g. in tests or
 * previews) are no-ops.
 */
object LegacyStoragePermissionBridge {

    /** Requests the legacy storage permission through the system dialog. */
    var onRequestPermission: (() -> Unit)? = null
}
