package org.lisdev.tunekit.core.app

import android.content.pm.PackageManager
import android.os.Build.VERSION
import android.os.Build.VERSION_CODES
import org.lisdev.tunekit.AppContextHolder

/**
 * Android implementation of [AppInfo]: the version name is read from the
 * installed package, which the build fills in from `versionName` of the
 * application module, so the About section always matches the manifest.
 * Any failure resolves to an empty string, which simply hides the version
 * line instead of breaking the settings screen.
 */
actual object AppInfo {

    actual val versionName: String = readVersionName()

    /**
     * Reads the version name of the package held by [AppContextHolder].
     *
     * @return Version name of the installed package or an empty string
     * when the context is not ready or the package manager fails.
     */
    @Suppress("DEPRECATION")
    private fun readVersionName(): String = try {
        val packageManager = AppContextHolder.context.packageManager
        val packageInfo = if (VERSION.SDK_INT >= VERSION_CODES.TIRAMISU) {
            packageManager.getPackageInfo(
                AppContextHolder.context.packageName,
                PackageManager.PackageInfoFlags.of(0),
            )
        } else {
            packageManager.getPackageInfo(AppContextHolder.context.packageName, 0)
        }
        packageInfo.versionName.orEmpty()
    } catch (_: Exception) {
        ""
    }
}
