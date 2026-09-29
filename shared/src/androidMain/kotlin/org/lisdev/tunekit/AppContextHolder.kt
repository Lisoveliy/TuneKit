package org.lisdev.tunekit

import android.content.Context
import java.util.concurrent.atomic.AtomicReference

/**
 * Holds the application context for shared-code implementations that need
 * it without Compose-injected dependencies (currently the tuner and the
 * application-settings DataStores).
 *
 * Initialized once from [TuneKitApplication] before any activity, service
 * or shared-code entry point can run, so any code - including the DataStore
 * reads from I/O threads - always observes the context without an
 * init-order race; reading [context] before the initialization throws to
 * fail fast instead of corrupting the persisted data. The reference is
 * atomic, giving the reader threads the happens-before ordering of the
 * initialization from [TuneKitApplication.onCreate].
 */
object AppContextHolder {

    private val applicationContext = AtomicReference<Context>()

    /**
     * Stores the application context; later calls keep the first value.
     *
     * @param context Any context whose application context is retained.
     */
    fun initialize(context: Context) {
        applicationContext.compareAndSet(null, context.applicationContext)
    }

    /**
     * Application context stored by [initialize].
     */
    val context: Context
        get() = applicationContext.get()
            ?: throw IllegalStateException(
                "AppContextHolder is not initialized; call initialize() first",
            )

    /**
     * Drops the stored context so a unit test can install a fresh mock
     * context or verify the fail-fast path. Must not be called in the
     * production code paths.
     */
    internal fun resetForTests() {
        applicationContext.set(null)
    }
}
