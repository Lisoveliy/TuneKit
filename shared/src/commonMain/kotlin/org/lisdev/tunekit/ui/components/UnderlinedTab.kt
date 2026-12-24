package org.lisdev.tunekit.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.lisdev.tunekit.ui.theme.Gray
import org.lisdev.tunekit.ui.theme.White

/** Width of the white underline indicator of [UnderlinedTab]. */
internal val UnderlinedTabIndicatorWidth = 36.dp

/**
 * Text-only tab with a white underline indicator under the active label.
 *
 * The tab is selectable for accessibility: TalkBack announces it with the
 * [Role.Tab] role and its selected state. Callers control the outer layout,
 * the spacing around the content and the vertical distribution through the
 * parameters. An optional [icon] is drawn to the right of the label, or above
 * it when [iconAboveLabel] is set, and follows the active/inactive color of
 * the label.
 *
 * @param label Localized label of the tab.
 * @param selected Whether the tab is currently active.
 * @param onClick Callback invoked when the tab is tapped.
 * @param modifier Modifier for the tab root.
 * @param contentPadding Padding applied inside the selectable area.
 * @param verticalArrangement Arrangement of the label and the underline;
 * [Arrangement.SpaceBetween] pins the underline to the bottom when the tab
 * stretches over a fixed height.
 * @param labelStyle Text style of the label.
 * @param icon Optional vector icon shown next to or above the label.
 * @param iconSize Size of the optional icon.
 * @param iconAboveLabel Whether the optional icon is placed above the label
 * instead of to its right.
 */
@Composable
internal fun UnderlinedTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(vertical = 8.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    labelStyle: TextStyle = MaterialTheme.typography.titleSmall,
    icon: ImageVector? = null,
    iconSize: Dp = 16.dp,
    iconAboveLabel: Boolean = false,
) {
    val contentColor = if (selected) White else Gray
    Column(
        modifier = modifier
            .selectable(
                selected = selected,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(contentPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = verticalArrangement,
    ) {
        if (icon != null && iconAboveLabel) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(iconSize),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                color = contentColor,
                style = labelStyle,
            )
            if (icon != null && !iconAboveLabel) {
                Spacer(Modifier.width(1.dp))
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(iconSize),
                )
            }
        }
        Box(
            Modifier
                .padding(top = 4.dp)
                .width(UnderlinedTabIndicatorWidth)
                .height(2.dp)
                .background(if (selected) White else Color.Transparent),
        )
    }
}
