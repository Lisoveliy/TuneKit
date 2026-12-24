package org.lisdev.tunekit.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.lisdev.tunekit.ui.components.UnderlinedTab

/**
 * Custom bottom navigation bar: a full-width row of text-only tabs on a black
 * background. The active tab is highlighted with a white underline indicator.
 *
 * @param currentDestination Destination that is currently selected.
 * @param onDestinationSelected Callback invoked when the user taps a tab.
 * @param modifier Modifier for the root element.
 * @param onSwipeDown Callback invoked when the bar is swiped downwards.
 */
@Composable
fun TuneKitBottomBar(
    currentDestination: Destination,
    onDestinationSelected: (Destination) -> Unit,
    modifier: Modifier = Modifier,
    onSwipeDown: () -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .navigationBarsPadding()
            .height(56.dp)
            .pointerInput(onSwipeDown) {
                val threshold = 24.dp.toPx()
                var draggedDown = 0f
                var triggered = false
                detectVerticalDragGestures(
                    onDragStart = {
                        draggedDown = 0f
                        triggered = false
                    },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        draggedDown += dragAmount
                        if (!triggered && draggedDown > threshold) {
                            triggered = true
                            onSwipeDown()
                        }
                    },
                )
            }
            .selectableGroup(),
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
    UnderlinedTab(
        label = stringResource(destination.label),
        selected = selected,
        onClick = onClick,
        modifier = modifier.fillMaxHeight(),
        contentPadding = PaddingValues(start = 8.dp, top = 18.dp, end = 8.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    )
}
