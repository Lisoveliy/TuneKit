package org.lisdev.tunekit.core.telemetry

/**
 * Debug-only telemetry entry point shared across the application.
 *
 * Events are written to the platform debug log only when the running build
 * is debuggable; release builds only pay for a cheap enabled check and emit
 * nothing. Every line is prefixed with the `[category]` of the event and
 * carries a key=value payload, so a logcat capture can be parsed and
 * replayed offline.
 */
object DebugTelemetry {

    /** Log tag used by every telemetry line. */
    const val TAG = "TuneKitTelemetry"

    /** Whether telemetry is active in the running build. */
    val isEnabled: Boolean
        get() = isDebugTelemetryEnabled()

    /**
     * Logs a telemetry event.
     *
     * @param category Short event category, e.g. `audio`, `engine` or `vm`.
     * @param message Lazily built key=value payload; not evaluated when
     * telemetry is disabled.
     */
    fun log(category: String, message: () -> String) {
        if (!isDebugTelemetryEnabled()) return
        platformDebugLog(TAG, "[$category] ${message()}")
    }
}

/** Whether the current build enables debug telemetry. */
internal expect fun isDebugTelemetryEnabled(): Boolean

/**
 * Writes one line to the platform debug log.
 *
 * @param tag Log tag.
 * @param message Text of the line.
 */
internal expect fun platformDebugLog(tag: String, message: String)
