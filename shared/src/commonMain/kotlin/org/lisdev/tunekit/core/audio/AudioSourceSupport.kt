package org.lisdev.tunekit.core.audio

/**
 * Whether the device advertises the raw `UNPROCESSED` audio source
 * (`AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED`). When `false`
 * the source is not offered in the settings and [AudioSourcePreference.Unprocessed]
 * falls back to the automatic source order.
 */
expect fun isUnprocessedSourceSupported(): Boolean
