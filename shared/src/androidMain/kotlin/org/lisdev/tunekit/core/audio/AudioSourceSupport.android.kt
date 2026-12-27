package org.lisdev.tunekit.core.audio

import android.content.Context
import android.media.AudioManager
import org.lisdev.tunekit.AppContextHolder

/**
 * Android implementation of [isUnprocessedSourceSupported]: queries the
 * `AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED` property, which
 * the vendor audio policy advertises when the `UNPROCESSED` source is
 * available. Any lookup failure is treated as unsupported.
 */
actual fun isUnprocessedSourceSupported(): Boolean = runCatching {
    val audioManager = AppContextHolder.context
        .getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    audioManager?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
}.getOrDefault(false)
