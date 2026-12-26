package org.lisdev.tunekit.features.settings

/**
 * Addressable sections of the global settings screen.
 *
 * Every tool whose rare settings live in the global settings screen gets an
 * entry here, so the navigation can scroll the screen to the anchor of the
 * tool the user just came from. [General] is the general settings section
 * below the tool sections (language, note names, A4, per-tool capture
 * settings, reset and about).
 *
 * @property id Stable identifier of the section.
 */
enum class SettingsSection(val id: String) {
    /** General settings: language, note names, A4, capture settings, reset and about. */
    General("general"),

    /** Rarely changed settings of the tuner. */
    Tuner("tuner"),

    /** Rarely changed settings of the spectrum analyzer. */
    Spectrum("spectrum"),

    /** Rarely changed settings of the sound level meter (calibration). */
    Noise("noise"),
}
