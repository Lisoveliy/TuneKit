package org.lisdev.tunekit

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import org.lisdev.tunekit.features.generator.GeneratorScreen
import org.lisdev.tunekit.features.noisemeter.NoiseMeterScreen
import org.lisdev.tunekit.features.settings.SettingsScreen
import org.lisdev.tunekit.features.settings.SettingsSection
import org.lisdev.tunekit.features.settings.rememberSettingsUiState
import org.lisdev.tunekit.features.spectrum.SpectrumScreen
import org.lisdev.tunekit.features.tuner.TunerScreen
import org.lisdev.tunekit.ui.locale.AppEnvironment
import org.lisdev.tunekit.ui.navigation.Destination
import org.lisdev.tunekit.ui.navigation.TuneKitBottomBar
import org.lisdev.tunekit.ui.notes.LocalNoteNaming
import org.lisdev.tunekit.ui.theme.DarkGray
import org.lisdev.tunekit.ui.theme.TuneKitTheme
import org.lisdev.tunekit.ui.theme.White
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.menu_hidden_hint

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
    // Not saveable on purpose: after an app restart the bottom bar returns.
    var menuHidden by remember { mutableStateOf(false) }
    var menuHintShown by remember { mutableStateOf(false) }
    var menuHintVisible by remember { mutableStateOf(false) }

    LaunchedEffect(menuHintVisible) {
        if (menuHintVisible) {
            delay(MENU_HINT_DURATION_MS)
            menuHintVisible = false
        }
    }

    AppEnvironment(languageTag = settingsState.language.tag) {
        CompositionLocalProvider(LocalNoteNaming provides settingsState.noteNaming) {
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
                        menuHidden = menuHidden,
                        menuHintVisible = menuHintVisible,
                        onMenuHide = {
                            if (!menuHidden) {
                                menuHidden = true
                                if (!menuHintShown) {
                                    menuHintShown = true
                                    menuHintVisible = true
                                }
                            }
                        },
                        onMenuShow = {
                            menuHidden = false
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
}

/**
 * Maps the tool the user is currently on to the anchor of the global
 * settings screen, so opening the settings from a tool scrolls to that
 * tool's section. The generator keeps all of its settings on its own screen,
 * so it maps to the general anchor.
 *
 * @param destination Currently selected non-settings destination.
 * @return Section the settings screen should scroll to.
 */
private fun settingsSectionFor(destination: Destination): SettingsSection = when (destination) {
    Destination.Tuner -> SettingsSection.Tuner
    Destination.Spectrum -> SettingsSection.Spectrum
    Destination.Generator -> SettingsSection.General
    Destination.Noise -> SettingsSection.Noise
    Destination.Settings -> SettingsSection.General
}

/** Duration of the first-hide hint toast in milliseconds. */
private const val MENU_HINT_DURATION_MS = 3500L

/** Duration of the bottom navigation bar hide/show animation in milliseconds. */
private const val MENU_ANIMATION_DURATION_MS = 260

/**
 * Scaffold of the application: the hideable bottom navigation bar, the
 * selected destination screen, the swipe-up restore zone while the bar is
 * hidden and the first-hide hint toast.
 *
 * @param currentDestinationId Stable id of the selected destination.
 * @param settingsInitialSection Section the settings screen scrolls to.
 * @param onDestinationSelected Callback invoked when a tab is tapped.
 * @param menuHidden Whether the bottom navigation bar is currently hidden.
 * @param menuHintVisible Whether the hint toast is visible.
 * @param onMenuHide Callback invoked on a downward swipe over the bar.
 * @param onMenuShow Callback invoked on an upward swipe while hidden.
 */
@Composable
private fun AppContent(
    currentDestinationId: String,
    settingsInitialSection: SettingsSection,
    onDestinationSelected: (String) -> Unit,
    menuHidden: Boolean,
    menuHintVisible: Boolean,
    onMenuHide: () -> Unit,
    onMenuShow: () -> Unit,
) {
    val currentDestination = Destination.fromId(currentDestinationId)

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                // The system navigation-bar inset stays outside the animated
                // bar so Scaffold's content padding never drops below it while
                // the bar is shrinking; otherwise the screen stretches behind
                // the Android navigation controls during the animation.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background)
                        .navigationBarsPadding(),
                ) {
                    AnimatedVisibility(
                        visible = !menuHidden,
                        enter = slideInVertically(
                            animationSpec = tween(MENU_ANIMATION_DURATION_MS),
                            initialOffsetY = { it },
                        ) + expandVertically(
                            animationSpec = tween(MENU_ANIMATION_DURATION_MS),
                            expandFrom = Alignment.Bottom,
                        ),
                        exit = slideOutVertically(
                            animationSpec = tween(MENU_ANIMATION_DURATION_MS),
                            targetOffsetY = { it },
                        ) + shrinkVertically(
                            animationSpec = tween(MENU_ANIMATION_DURATION_MS),
                            shrinkTowards = Alignment.Bottom,
                        ),
                    ) {
                        TuneKitBottomBar(
                            currentDestination = currentDestination,
                            onDestinationSelected = { onDestinationSelected(it.id) },
                            onSwipeDown = onMenuHide,
                        )
                    }
                }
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
                    Destination.Generator -> GeneratorScreen()
                    Destination.Noise -> NoiseMeterScreen()
                    Destination.Settings -> SettingsScreen(initialSection = settingsInitialSection)
                }
            }
        }

        if (menuHidden) {
            MenuShowSwipeOverlay(
                onSwipeUp = onMenuShow,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }

        if (menuHintVisible) {
            Text(
                text = stringResource(Res.string.menu_hidden_hint),
                color = White,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 40.dp, start = 24.dp, end = 24.dp)
                    .background(DarkGray, RoundedCornerShape(8.dp))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
    }
}

/**
 * Invisible bottom-edge swipe-up zone shown while the navigation bar is
 * hidden; an upward drag restores the bar.
 */
@Composable
private fun MenuShowSwipeOverlay(onSwipeUp: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(96.dp)
            .pointerInput(onSwipeUp) {
                val threshold = 24.dp.toPx()
                var draggedUp = 0f
                var triggered = false
                detectVerticalDragGestures(
                    onDragStart = {
                        draggedUp = 0f
                        triggered = false
                    },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        draggedUp -= dragAmount
                        if (!triggered && draggedUp > threshold) {
                            triggered = true
                            onSwipeUp()
                        }
                    },
                )
            },
    )
}
