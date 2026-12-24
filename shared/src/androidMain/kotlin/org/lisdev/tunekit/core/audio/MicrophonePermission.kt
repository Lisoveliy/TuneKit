package org.lisdev.tunekit.core.audio

import android.Manifest
import android.content.pm.PackageManager
import org.lisdev.tunekit.AppContextHolder

/**
 * Android implementation of [isMicrophonePermissionGranted]: queries the
 * runtime `RECORD_AUDIO` permission from the application context.
 */
actual fun isMicrophonePermissionGranted(): Boolean =
    AppContextHolder.context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
