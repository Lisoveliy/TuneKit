package org.lisdev.tunekit.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

/** Color scheme of the app: pure black surfaces with light accents. */
private val TuneKitColorScheme = darkColorScheme(
    primary = White,
    onPrimary = Black,
    secondary = Gray,
    onSecondary = Black,
    tertiary = AccentGreen,
    onTertiary = Black,
    background = Black,
    onBackground = White,
    surface = Black,
    onSurface = White,
    surfaceVariant = DarkGray,
    onSurfaceVariant = Gray,
    outline = DarkGray,
)

/**
 * Root theme of TuneKit. Applies the black color scheme and Fira Code
 * typography to all descendants.
 *
 * @param content Screen content to be themed.
 */
@Composable
fun TuneKitTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = TuneKitColorScheme,
        typography = rememberTuneKitTypography(),
        content = content,
    )
}
