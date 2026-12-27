package org.lisdev.tunekit.ui.navigation

import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.ic_noise
import tunekit.shared.generated.resources.ic_settings_gear
import tunekit.shared.generated.resources.ic_spectrum
import tunekit.shared.generated.resources.ic_tuning_fork
import tunekit.shared.generated.resources.ic_wave_sine
import tunekit.shared.generated.resources.nav_generator
import tunekit.shared.generated.resources.nav_noise
import tunekit.shared.generated.resources.nav_spectrum
import tunekit.shared.generated.resources.nav_tuner
import tunekit.shared.generated.resources.settings

/**
 * A top-level destination of the application shown in the bottom navigation bar.
 *
 * @property id Stable identifier used for state restoration.
 * @property label Localized label displayed in the navigation bar.
 * @property icon Vector icon displayed above the label in the navigation bar.
 */
sealed class Destination(val id: String, val label: StringResource, val icon: DrawableResource) {
    /** Pitch tuner tool. */
    data object Tuner : Destination("tuner", Res.string.nav_tuner, Res.drawable.ic_tuning_fork)

    /** Spectrum analyzer tool. */
    data object Spectrum : Destination("spectrum", Res.string.nav_spectrum, Res.drawable.ic_spectrum)

    /** Frequency generator tool. */
    data object Generator : Destination("generator", Res.string.nav_generator, Res.drawable.ic_wave_sine)

    /** Sound level meter tool. */
    data object Noise : Destination("noise", Res.string.nav_noise, Res.drawable.ic_noise)

    /** Application-level settings: language and reset to defaults. */
    data object Settings : Destination("settings", Res.string.settings, Res.drawable.ic_settings_gear)

    companion object {
        /**
         * All destinations in the order they appear in the navigation bar.
         *
         * Deliberately a computed getter instead of a stored property: a
         * `val all = listOf(Tuner)` evaluated from the companion's static
         * initializer can observe [Tuner] in the middle of its own JVM class
         * initialization (the outer class initializer runs first and creates
         * the companion) and permanently capture a `null` element.
         */
        val all: List<Destination>
            get() = listOf(Tuner, Spectrum, Generator, Noise, Settings)

        /** Resolves a destination back from its stable [id]. */
        fun fromId(id: String): Destination = all.firstOrNull { it.id == id } ?: Tuner
    }
}
