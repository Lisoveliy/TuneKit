package org.lisdev.tunekit.ui.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.stringResource
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.mic_permission_message
import tunekit.shared.generated.resources.mic_permission_open_settings
import tunekit.shared.generated.resources.mic_permission_request
import tunekit.shared.generated.resources.mic_permission_title
import tunekit.shared.generated.resources.tuner_cancel

/**
 * Shared pop-up informing the user that an audio tool needs the microphone
 * permission. The confirm action launches the system permission dialog
 * unless the permission was denied permanently, in which case it opens the
 * application system settings instead.
 *
 * Tools show this dialog from their permission status and own the dismissal
 * state; the same component serves the tuner, the spectrum analyzer and any
 * future microphone tool.
 *
 * @param permanentlyDenied Whether the permission can only be changed in
 * system settings.
 * @param onRequest Invoked when the user asks to grant the permission.
 * @param onOpenSettings Invoked when the user opens the app system settings.
 * @param onDismiss Invoked when the pop-up is dismissed.
 */
@Composable
fun MicrophonePermissionDialog(
    permanentlyDenied: Boolean,
    onRequest: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val title = stringResource(Res.string.mic_permission_title)
    val message = stringResource(Res.string.mic_permission_message)
    val requestLabel = stringResource(Res.string.mic_permission_request)
    val settingsLabel = stringResource(Res.string.mic_permission_open_settings)
    val cancelLabel = stringResource(Res.string.tuner_cancel)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = if (permanentlyDenied) onOpenSettings else onRequest) {
                Text(if (permanentlyDenied) settingsLabel else requestLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(cancelLabel)
            }
        },
    )
}
