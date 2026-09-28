package org.lisdev.tunekit

import android.content.Context

/**
 * Holds the application context for shared-code implementations that need
 * it without Compose-injected dependencies (currently the tuner and the
 * application-settings DataStores).
 *
 * Initialized once from [org.lisdev.tunekit.MainActivity] before the first
 * composable is shown; reading [context] before the initialization throws
 * to fail fast instead of corrupting the persisted data.
 */
object AppContextHolder {

    private var applicationContext: Context? = null

    /**
     * Stores the application context; later calls keep the first value.
     *
     * @param context Any context whose application context is retained.
     */
    fun initialize(context: Context) {
        if (applicationContext == null) {
            applicationContext = context.applicationContext
        }
    }

    /**
     * Application context stored by [initialize].
     */
    val context: Context
        get() = checkNotNull(applicationContext) {
            "AppContextHolder is not initialized; call initialize() first"
        }
}