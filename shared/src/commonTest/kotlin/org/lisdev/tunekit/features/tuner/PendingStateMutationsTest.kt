package org.lisdev.tunekit.features.tuner

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Tests for [PendingStateMutations]: the replay buffer of the tuner state
 * repository that preserves user edits made while the persisted store is
 * still loading.
 */
class PendingStateMutationsTest {

    @Test
    fun replayAppliesMutationsInOrder() {
        val buffer = PendingStateMutations<List<Int>>()
        buffer.record { it.map { value -> value + 1 } }
        buffer.record { it.filter { value -> value % 2 == 1 } }

        assertEquals(listOf(3, 5), buffer.replay(listOf(2, 3, 4)))
    }

    @Test
    fun replayWithoutMutationsReturnsBase() {
        val buffer = PendingStateMutations<String>()
        assertEquals("base", buffer.replay("base"))
    }

    @Test
    fun clearDropsRecordedMutations() {
        val buffer = PendingStateMutations<Int>()
        buffer.record { it + 1 }
        assertTrue(buffer.hasPending)

        buffer.clear()

        assertFalse(buffer.hasPending)
        assertEquals(0, buffer.replay(0))
    }

    @Test
    fun hasPendingReflectsBufferContent() {
        val buffer = PendingStateMutations<Int>()
        assertFalse(buffer.hasPending)

        buffer.record { it }
        assertTrue(buffer.hasPending)
    }
}
