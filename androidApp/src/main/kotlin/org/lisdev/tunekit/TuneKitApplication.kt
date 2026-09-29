package org.lisdev.tunekit

import android.app.Application

/**
 * Process-level entry point of the application.
 *
 * Initializes [AppContextHolder] before any activity, service or
 * shared-code call can run, so the DataStores and the audio
 * implementations always read an initialized context on any thread,
 * regardless of which entry point started the process first.
 */
class TuneKitApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        AppContextHolder.initialize(this)
    }
}
