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
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import org.lisdev.tunekit.core.audio.MicrophonePermissionBridge
import org.lisdev.tunekit.core.audio.MicrophonePermissionStatus
import org.lisdev.tunekit.features.tuner.TunerViewModel

/**
 * Single-activity host of the application. Owns the microphone permission
 * contract: every request result and every return to the foreground are
 * reported to the shared [TunerViewModel], so the capture pipeline starts
 * as soon as the permission is granted — even minutes after the app launch.
 */
class MainActivity : ComponentActivity() {

    private val tunerViewModel: TunerViewModel by viewModels()

    /** Whether a microphone permission request has finished at least once. */
    private var permissionRequestCompleted = false

    private val requestMicrophonePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            permissionRequestCompleted = true
            tunerViewModel.setMicrophonePermission(classifyMicrophonePermission(granted))
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AppContextHolder.initialize(applicationContext)
        MicrophonePermissionBridge.onRequestPermission = {
            requestMicrophonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
        MicrophonePermissionBridge.onOpenAppSettings = { openAppSettings() }
        requestMicrophonePermissionIfNeeded()
        setContent {
            App()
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
            tunerViewModel.setMicrophonePermission(MicrophonePermissionStatus.Granted)
        } else if (permissionRequestCompleted) {
            tunerViewModel.setMicrophonePermission(classifyMicrophonePermission(granted = false))
        }
    }

    /**
     * Asks the user for the microphone permission used by the tuner
     * AudioRecord capture; skips the dialog when the permission is already
     * granted.
     */
    private fun requestMicrophonePermissionIfNeeded() {
        if (!isMicrophonePermissionGranted()) {
            requestMicrophonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    /** Whether the runtime `RECORD_AUDIO` permission is granted. */
    private fun isMicrophonePermissionGranted(): Boolean =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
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

@Preview
@Composable
fun AppAndroidPreview() {
    App()
}
