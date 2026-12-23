package org.lisdev.tunekit.core.telemetry

import android.content.pm.ApplicationInfo
import android.util.Log
import org.lisdev.tunekit.AppContextHolder

/**
 * Android implementation of [isDebugTelemetryEnabled]: telemetry is active
 * only when the installed application has the `debuggable` flag. Before the
 * context is initialized (e.g. previews) telemetry stays off instead of
 * throwing.
 */
internal actual fun isDebugTelemetryEnabled(): Boolean = runCatching {
    val context = AppContextHolder.context
    (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
}.getOrDefault(false)

/**
 * Android implementation of [platformDebugLog] writing to logcat under the
 * given tag.
 */
internal actual fun platformDebugLog(tag: String, message: String) {
    if (!isDebugTelemetryEnabled()) return
    Log.d(tag, message)
}
