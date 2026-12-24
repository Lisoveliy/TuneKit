package org.lisdev.tunekit

import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.tooling.preview.Preview
import org.lisdev.tunekit.features.settings.SettingsScreen
import org.lisdev.tunekit.features.settings.SettingsSection
import org.lisdev.tunekit.features.settings.rememberSettingsUiState
import org.lisdev.tunekit.features.spectrum.SpectrumScreen
import org.lisdev.tunekit.features.tuner.TunerScreen
import org.lisdev.tunekit.ui.locale.AppEnvironment
import org.lisdev.tunekit.ui.navigation.Destination
import org.lisdev.tunekit.ui.navigation.TuneKitBottomBar
import org.lisdev.tunekit.ui.theme.TuneKitTheme

/**
 * Root composable of the application: the application language, theming,
 * bottom navigation and the currently selected destination screen.
 *
 * The settings state is read here (not on the settings screen) so that the
 * stored language is applied to the very first localized frame: until the
 * store read finishes, no content is drawn at all, which keeps the black
 * background as the only visible surface instead of flashing a wrong
 * language.
 */
@Composable
@Preview
fun App() {
    val settingsState = rememberSettingsUiState()

    // Kept outside the language restart below, so switching the language
    // never loses the tab the user is on.
    var currentDestinationId by rememberSaveable { mutableStateOf(Destination.Tuner.id) }
    var lastToolDestinationId by rememberSaveable { mutableStateOf(Destination.Tuner.id) }

    AppEnvironment(languageTag = settingsState.language.tag) {
        TuneKitTheme {
            if (settingsState.loaded) {
                AppContent(
                    currentDestinationId = currentDestinationId,
                    settingsInitialSection = settingsSectionFor(Destination.fromId(lastToolDestinationId)),
                    onDestinationSelected = { id ->
                        currentDestinationId = id
                        if (id != Destination.Settings.id) {
                            lastToolDestinationId = id
                        }
                    },
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                )
            }
        }
    }
}

/**
 * Maps the tool the user is currently on to the anchor of the global
 * settings screen, so opening the settings from a tool scrolls to that
 * tool's section. A future generator destination will map to its own
 * section (currently the general anchor, like the tuner).
 *
 * @param destination Currently selected non-settings destination.
 * @return Section the settings screen should scroll to.
 */
private fun settingsSectionFor(destination: Destination): SettingsSection = when (destination) {
    Destination.Tuner -> SettingsSection.General
    Destination.Spectrum -> SettingsSection.Spectrum
    Destination.Settings -> SettingsSection.General
}

/**
 * Scaffold of the application: the bottom navigation bar and the screen of
 * the selected destination.
 *
 * @param currentDestinationId Stable id of the selected destination.
 * @param settingsInitialSection Section the settings screen scrolls to.
 * @param onDestinationSelected Callback invoked when a tab is tapped.
 */
@Composable
private fun AppContent(
    currentDestinationId: String,
    settingsInitialSection: SettingsSection,
    onDestinationSelected: (String) -> Unit,
) {
    val currentDestination = Destination.fromId(currentDestinationId)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            TuneKitBottomBar(
                currentDestination = currentDestination,
                onDestinationSelected = { onDestinationSelected(it.id) },
                modifier = Modifier.graphicsLayer(),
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
                Destination.Spectrum -> SpectrumScreen()
                Destination.Settings -> SettingsScreen(initialSection = settingsInitialSection)
            }
        }
    }
}
