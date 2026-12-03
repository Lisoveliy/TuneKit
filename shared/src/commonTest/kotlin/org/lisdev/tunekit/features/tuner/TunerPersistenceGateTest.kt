package org.lisdev.tunekit.features.tuner

import org.lisdev.tunekit.core.settings.PersistedTunerState
import org.lisdev.tunekit.core.settings.TunerLoadResult
import org.lisdev.tunekit.core.settings.TunerSettings
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Tests for the persistence gate that protects a stored tuner document
 * from being overwritten after a failed read.
 */
class TunerPersistenceGateTest {

    @Test
    fun gateIsClosedBeforeTheFirstLoad() {
        val gate = TunerPersistenceGate()

        assertFalse(gate.loadComplete)
        assertFalse(gate.canPersist)
    }

    @Test
    fun successfulLoadsOpenTheGate() {
        val loaded = TunerLoadResult.Loaded(
            PersistedTunerState(settings = TunerSettings(), customTunings = emptyList()),
        )
        val successful = TunerPersistenceGate()
        successful.onLoadResult(loaded)
        assertTrue(successful.loadComplete)
        assertTrue(successful.canPersist)

        val empty = TunerPersistenceGate()
        empty.onLoadResult(TunerLoadResult.Empty)
        assertTrue(empty.loadComplete)
        assertTrue(empty.canPersist)
    }

    @Test
    fun failedLoadClosesTheGateForever() {
        val gate = TunerPersistenceGate()
        gate.onLoadResult(TunerLoadResult.Error)

        assertTrue(gate.loadComplete)
        assertFalse(gate.canPersist)

        gate.onLoadResult(TunerLoadResult.Empty)
        assertFalse(gate.canPersist)
    }
}
