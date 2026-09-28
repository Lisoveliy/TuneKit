package org.lisdev.tunekit.core.app

/**
 * Static application metadata shown in the About section of the settings
 * screen. The values are provided by the platform build, so the displayed
 * information never diverges from the installed package.
 */
expect object AppInfo {

    /**
     * Version name of the installed application as declared by the platform
     * build (the `versionName` of the application module), or an empty
     * string when the platform does not report it.
     */
    val versionName: String
}
