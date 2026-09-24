package org.lisdev.tunekit

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview

class MainActivity : ComponentActivity() {

    private val requestAudioPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AppContextHolder.initialize(applicationContext)
        requestMicrophonePermissionIfNeeded()
        setContent {
            App()
        }
    }

    /**
     * Asks the user for the microphone permission used by the tuner AudioRecord
     * capture; skips the dialog when the permission is already granted.
     */
    private fun requestMicrophonePermissionIfNeeded() {
        val granted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            requestAudioPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}

@Preview
@Composable
fun AppAndroidPreview() {
    App()
}
