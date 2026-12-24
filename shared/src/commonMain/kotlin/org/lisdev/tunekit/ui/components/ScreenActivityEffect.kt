package org.lisdev.tunekit.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import org.lisdev.tunekit.core.app.ScreenActivationAware

/**
 * Reports the composition lifecycle of a tool screen to its ViewModel:
 * marks the screen active while it is composed and inactive when the user
 * switches to another tab or the screen leaves the hierarchy. Passing
 * `null` (for example inside a Compose preview) is a no-op.
 *
 * @param target ViewModel that owns the tool's capture or playback.
 */
@Composable
fun ScreenActivityEffect(target: ScreenActivationAware?) {
    DisposableEffect(target) {
        target?.setScreenActive(true)
        onDispose { target?.setScreenActive(false) }
    }
}
