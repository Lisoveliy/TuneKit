package org.lisdev.tunekit

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import org.lisdev.tunekit.core.app.LegacyStoragePermissionBridge
import org.lisdev.tunekit.core.audio.MicrophonePermissionBridge
import org.lisdev.tunekit.core.audio.MicrophonePermissionStatus
import org.lisdev.tunekit.core.audio.appAudioSession

/**
 * Single-activity host of the application. Owns the microphone permission
 * contract and reports every request result and every return to the
 * foreground to the shared [appAudioSession], so every microphone tool
 * starts capturing as soon as the permission is granted — even minutes
 * after the app launch.
 *
 * The activity also reports the lifecycle visibility of the app to the
 * shared session (see [observeForegroundLifecycle]), so all capture and
 * playback pipelines pause in the background and resume in the foreground.
 */
class MainActivity : ComponentActivity() {

    /** Whether a microphone permission request has finished at least once. */
    private var permissionRequestCompleted = false

    private val requestMicrophonePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            permissionRequestCompleted = true
            appAudioSession.updatePermission(classifyMicrophonePermission(granted))
        }

    /**
     * Legacy storage permission request used by recordings on API 24–28.
     * The result is not cached: the recording backend checks the real grant
     * state when publishing and falls back to the app-specific directory on
     * denial.
     */
    private val requestLegacyStoragePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        MicrophonePermissionBridge.onRequestPermission = {
            requestMicrophonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
        MicrophonePermissionBridge.onOpenAppSettings = { openAppSettings() }
        LegacyStoragePermissionBridge.onRequestPermission = {
            requestLegacyStoragePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        requestMicrophonePermissionIfNeeded()
        observeForegroundLifecycle()
        setContent {
            App()
        }
    }

    /**
     * Keeps the audio pipelines alive only while the app is visible: the
     * block launched by `repeatOnLifecycle(STARTED)` runs when the activity
     * reaches the `STARTED` state and is cancelled the moment it drops back
     * (e.g. the app goes to the background), reporting `false` in the
     * `finally` so every tool releases the microphone/output instead of
     * letting the `AudioRecord` spin on silenced input while hidden.
     *
     * A configuration change (e.g. rotation) recreates the activity: the
     * replacement activity reaches `STARTED` and reports `true` before the
     * old one is destroyed and reports `false` from its cancelled block.
     * The `isChangingConfigurations` guard drops that stale `false`, which
     * would otherwise leave the capture paused while the app is in the
     * foreground.
     */
    private fun observeForegroundLifecycle() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                appAudioSession.setForeground(true)
                try {
                    awaitCancellation()
                } finally {
                    if (!isChangingConfigurations) {
                        appAudioSession.setForeground(false)
                    }
                }
            }
        }
    }

    /**
     * Re-evaluates the microphone permission on every return to the
     * foreground, so a permission granted in the system settings screen
     * brings the tuner back to life immediately. A denial re-ranks the
     * status after the very first finished request only.
     */
    override fun onResume() {
        super.onResume()
        if (isMicrophonePermissionGranted()) {
            appAudioSession.updatePermission(MicrophonePermissionStatus.Granted)
        } else if (permissionRequestCompleted) {
            appAudioSession.updatePermission(classifyMicrophonePermission(granted = false))
        }
    }

    /**
     * Asks the user for the microphone permission used by microphone tools;
     * skips the dialog when the permission is already granted.
     */
    private fun requestMicrophonePermissionIfNeeded() {
        if (!isMicrophonePermissionGranted()) {
            requestMicrophonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    /** Whether the runtime `RECORD_AUDIO` permission is granted. */
    private fun isMicrophonePermissionGranted(): Boolean = checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED

    /**
     * Ranks a permission decision into the user-facing status: a plain
     * denial that can be re-asked stays [MicrophonePermissionStatus.Denied],
     * a permanent one (the "don't ask again" case) becomes
     * [MicrophonePermissionStatus.PermanentlyDenied], which can only be
     * fixed from the system settings.
     */
    private fun classifyMicrophonePermission(granted: Boolean): MicrophonePermissionStatus = when {
        granted -> MicrophonePermissionStatus.Granted

        shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) ->
            MicrophonePermissionStatus.Denied

        else -> MicrophonePermissionStatus.PermanentlyDenied
    }

    /** Opens the system settings screen of the application. */
    private fun openAppSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null),
        )
        runCatching { startActivity(intent) }
    }
}

/**
 * Compose preview of the whole application rendered by the Android Studio
 * preview tooling.
 */
@Preview
@Composable
fun AppAndroidPreview() {
    App()
}
