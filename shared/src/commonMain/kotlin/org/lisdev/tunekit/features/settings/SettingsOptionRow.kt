package org.lisdev.tunekit.features.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.lisdev.tunekit.ui.components.UnderlinedTab
import org.lisdev.tunekit.ui.theme.Gray
import org.lisdev.tunekit.ui.theme.White

/**
 * A labeled row of mutually exclusive text options with an underline under
 * the selected value, matching the language selector and bottom navigation
 * style. An optional small gray description is shown under the options.
 *
 * @param label Title of the setting.
 * @param options Available options as `(value, localized label)` pairs.
 * @param selected Currently selected value.
 * @param onSelect Callback invoked with the tapped value.
 * @param description Optional small gray description shown below the row.
 * @param optionsPerRow How many options fit in one row; longer option sets
 * wrap onto additional rows (all options in a row share the width equally).
 */
@Composable
internal fun <T> SettingsOptionRow(
    label: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    description: String? = null,
    optionsPerRow: Int = options.size.coerceAtLeast(1),
) {
    val columns = optionsPerRow.coerceAtLeast(1)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp),
    ) {
        Text(
            text = label,
            color = White,
            style = MaterialTheme.typography.titleSmall,
        )
        Spacer(Modifier.height(4.dp))
        Column(modifier = Modifier.fillMaxWidth()) {
            for (row in options.chunked(columns)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                ) {
                    for ((value, optionLabel) in row) {
                        UnderlinedTab(
                            label = optionLabel,
                            selected = value == selected,
                            onClick = { onSelect(value) },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(vertical = 6.dp),
                        )
                    }
                }
            }
        }
        if (!description.isNullOrEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = description,
                color = Gray,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
