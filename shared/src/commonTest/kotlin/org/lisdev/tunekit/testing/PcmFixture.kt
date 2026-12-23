package org.lisdev.tunekit.testing

/**
 * Loads a raw little-endian 16-bit mono PCM fixture bundled with the test
 * resources.
 *
 * @param name File name relative to the `pcm` fixture directory.
 * @return Raw little-endian PCM bytes.
 */
internal expect fun loadPcmFixture(name: String): ByteArray
