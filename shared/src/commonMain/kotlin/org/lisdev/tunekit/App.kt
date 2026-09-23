package org.lisdev.tunekit

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import org.lisdev.tunekit.features.tuner.TunerScreen
import org.lisdev.tunekit.ui.navigation.Destination
import org.lisdev.tunekit.ui.navigation.TuneKitBottomBar
import org.lisdev.tunekit.ui.theme.TuneKitTheme

/**
 * Root composable of the application: theming, bottom navigation and the
 * currently selected destination screen.
 */
@Composable
@Preview
fun App() {
    TuneKitTheme {
        var currentDestinationId by rememberSaveable { mutableStateOf(Destination.Tuner.id) }
        val currentDestination = Destination.fromId(currentDestinationId)

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                TuneKitBottomBar(
                    currentDestination = currentDestination,
                    onDestinationSelected = { currentDestinationId = it.id },
                )
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                when (currentDestination) {
                    Destination.Tuner -> TunerScreen()
                }
            }
        }
    }
}
