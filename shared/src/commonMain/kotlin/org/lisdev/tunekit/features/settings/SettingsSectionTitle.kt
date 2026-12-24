package org.lisdev.tunekit.features.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.lisdev.tunekit.ui.theme.White

/**
 * Enlarged title shared by the tool settings sections of the global
 * settings screen.
 *
 * @param text Localized title of the section.
 * @param modifier Modifier for the title text.
 */
@Composable
internal fun SettingsSectionTitle(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        color = White,
        style = MaterialTheme.typography.headlineSmall,
        modifier = modifier,
    )
}
