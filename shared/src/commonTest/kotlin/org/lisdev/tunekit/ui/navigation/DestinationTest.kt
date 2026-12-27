package org.lisdev.tunekit.ui.navigation

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Tests for [Destination] registry resolution.
 */
class DestinationTest {

    /**
     * Replays the initialization order used by `App`: the [Destination.Tuner]
     * object is touched first, then the companion registry is read. This
     * guards against the JVM class-initialization cycle in which a stored
     * `listOf(Tuner)` could capture a null element while [Destination.Tuner]
     * was still initializing, which later crashed `fromId` with an NPE.
     */
    @Test
    fun destinationsAreInitializedInAppOrder() {
        assertEquals("tuner", Destination.Tuner.id)
        assertEquals("spectrum", Destination.Spectrum.id)
        assertEquals("generator", Destination.Generator.id)
        assertEquals("noise", Destination.Noise.id)
        assertEquals("settings", Destination.Settings.id)
        assertEquals(
            listOf(
                Destination.Tuner,
                Destination.Spectrum,
                Destination.Generator,
                Destination.Noise,
                Destination.Settings,
            ),
            Destination.all,
        )
        assertEquals(Destination.Tuner, Destination.fromId("tuner"))
        assertEquals(Destination.Spectrum, Destination.fromId("spectrum"))
        assertEquals(Destination.Generator, Destination.fromId("generator"))
        assertEquals(Destination.Noise, Destination.fromId("noise"))
        assertEquals(Destination.Settings, Destination.fromId("settings"))
        assertEquals(Destination.Tuner, Destination.fromId("unknown"))
    }
}
