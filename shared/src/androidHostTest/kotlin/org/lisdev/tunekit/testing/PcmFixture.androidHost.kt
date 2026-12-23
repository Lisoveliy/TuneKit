package org.lisdev.tunekit.testing

import java.io.File

/**
 * Host-test implementation of [loadPcmFixture]: reads the fixture from the
 * test classpath when the build packages it as a resource, and otherwise
 * falls back to the checked-in source resource directory.
 */
internal actual fun loadPcmFixture(name: String): ByteArray {
    val resource = "pcm/$name"
    val stream = PcmFixtureAnchor::class.java.classLoader?.getResourceAsStream(resource)
    if (stream != null) {
        return stream.use { it.readBytes() }
    }
    val candidates = listOf(
        File("src/commonTest/resources/$resource"),
        File("shared/src/commonTest/resources/$resource"),
        File("src/androidHostTest/resources/$resource"),
        File("shared/src/androidHostTest/resources/$resource"),
    )
    val file = candidates.firstOrNull { it.isFile }
        ?: error("Missing PCM fixture: $resource")
    return file.readBytes()
}

/** Anchor object used to resolve the test class loader. */
private object PcmFixtureAnchor
