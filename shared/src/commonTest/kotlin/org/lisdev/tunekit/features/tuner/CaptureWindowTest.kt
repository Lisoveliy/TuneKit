package org.lisdev.tunekit.features.tuner

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Tests for [CaptureWindow]: the sliding sample window is driven with
 * synthetic chunks so every emitted window and its overlap is known.
 */
class CaptureWindowTest {

    @Test
    fun waitsForAFullWindow() {
        val window = CaptureWindow(windowSize = 4, hop = 2)
        val windows = mutableListOf<List<Float>>()

        window.appendChunk(floatArrayOf(1f, 2f, 3f)) { windows += it.toList() }
        assertTrue(windows.isEmpty())

        window.appendChunk(floatArrayOf(4f)) { windows += it.toList() }
        assertEquals(listOf(listOf(1f, 2f, 3f, 4f)), windows)
    }

    @Test
    fun slidesByHopKeepingOverlap() {
        val window = CaptureWindow(windowSize = 4, hop = 2)
        val windows = mutableListOf<List<Float>>()

        window.appendChunk(FloatArray(10) { it + 1f }) { windows += it.toList() }

        assertEquals(
            listOf(
                listOf(1f, 2f, 3f, 4f),
                listOf(3f, 4f, 5f, 6f),
                listOf(5f, 6f, 7f, 8f),
                listOf(7f, 8f, 9f, 10f),
            ),
            windows,
        )
    }

    @Test
    fun oversizedChunkProducesEveryWindow() {
        val window = CaptureWindow(windowSize = 4, hop = 3)
        val windows = mutableListOf<List<Float>>()

        window.appendChunk(FloatArray(10) { it + 1f }) { windows += it.toList() }

        assertEquals(
            listOf(
                listOf(1f, 2f, 3f, 4f),
                listOf(4f, 5f, 6f, 7f),
                listOf(7f, 8f, 9f, 10f),
            ),
            windows,
        )
    }

    @Test
    fun emptyChunkDoesNotAdvanceTheWindow() {
        val window = CaptureWindow(windowSize = 4, hop = 2)
        val windows = mutableListOf<List<Float>>()

        window.appendChunk(floatArrayOf(1f, 2f)) { windows += it.toList() }
        window.appendChunk(FloatArray(0)) { windows += it.toList() }
        window.appendChunk(floatArrayOf(3f, 4f)) { windows += it.toList() }

        assertEquals(listOf(listOf(1f, 2f, 3f, 4f)), windows)
    }

    @Test
    fun rejectsInvalidConfiguration() {
        assertFailsWith<IllegalArgumentException> { CaptureWindow(windowSize = 0, hop = 1) }
        assertFailsWith<IllegalArgumentException> { CaptureWindow(windowSize = 4, hop = 0) }
        assertFailsWith<IllegalArgumentException> { CaptureWindow(windowSize = 4, hop = 4) }
    }
}
