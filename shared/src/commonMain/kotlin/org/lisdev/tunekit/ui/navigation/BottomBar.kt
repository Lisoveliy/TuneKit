package org.lisdev.tunekit.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.lisdev.tunekit.ui.theme.Gray
import org.lisdev.tunekit.ui.theme.White

/**
 * Custom bottom navigation bar: a full-width row of text-only tabs on a black
 * background. The active tab is highlighted with a white underline indicator.
 *
 * @param currentDestination Destination that is currently selected.
 * @param onDestinationSelected Callback invoked when the user taps a tab.
 * @param modifier Modifier for the root element.
 */
@Composable
fun TuneKitBottomBar(
    currentDestination: Destination,
    onDestinationSelected: (Destination) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .navigationBarsPadding()
            .height(56.dp),
    ) {
        Destination.all.forEach { destination ->
            NavigationTab(
                destination = destination,
                selected = destination == currentDestination,
                onClick = { onDestinationSelected(destination) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * A single text-only tab of the bottom navigation bar.
 *
 * @param destination Destination represented by this tab.
 * @param selected Whether the tab is the currently active one.
 * @param onClick Callback invoked on tap.
 * @param modifier Modifier for the tab root.
 */
@Composable
private fun NavigationTab(
    destination: Destination,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxHeight()
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Bottom,
    ) {
        Spacer(Modifier.height(18.dp))
        Text(
            text = stringResource(destination.label),
            color = if (selected) White else Gray,
            style = MaterialTheme.typography.titleSmall,
        )
        Spacer(Modifier.weight(1f))
        Box(
            modifier = Modifier
                .width(36.dp)
                .height(2.dp)
                .background(if (selected) White else Color.Transparent),
        )
        Spacer(Modifier.height(8.dp))
    }
}
