package org.lisdev.tunekit.core.dsp

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests for [WaterfallHistory] and the level quantization helpers.
 */
class WaterfallHistoryTest {

    /** Quantization clamps to 0..255 and round-trips within half a step. */
    @Test
    fun quantizationRoundTripsWithinStep() {
        assertEquals(0, quantizeDbfs(SPECTRUM_FLOOR_DB))
        assertEquals(0, quantizeDbfs(-500f))
        assertEquals(0, quantizeDbfs(Float.NaN))
        assertEquals(255, quantizeDbfs(SPECTRUM_CEILING_DB))
        assertEquals(255, quantizeDbfs(10f))
        assertEquals(SPECTRUM_FLOOR_DB, dequantizeDbfs(0))
        assertEquals(SPECTRUM_CEILING_DB, dequantizeDbfs(255))

        val step = (SPECTRUM_CEILING_DB - SPECTRUM_FLOOR_DB) / 255f
        for (level in listOf(-117.3f, -93.7f, -62.1f, -31.4f, -0.3f)) {
            val decoded = dequantizeDbfs(quantizeDbfs(level))
            assertTrue(abs(decoded - level) <= step / 2f + 1e-3f, "level=$level decoded=$decoded")
        }
    }

    /** Capacity covers the requested history with spare rows. */
    @Test
    fun capacityCoversHistory() {
        assertEquals(
            648,
            waterfallCapacityRows(sampleRate = 44_100, hopSamples = 2048, historySeconds = 30f),
        )
        assertTrue(
            waterfallCapacityRows(44_100, 256, 30f) > 30 * 44_100 / 256,
        )
    }

    /** Rows are kept in chronological order while the ring overwrites old ones. */
    @Test
    fun ringOverwritesOldestRows() {
        val history = WaterfallHistory(binCount = 2, capacityRows = 3)
        history.addRow(floatArrayOf(-6f, -60f), timeSeconds = 1.0)
        history.addRow(floatArrayOf(-12f, -48f), timeSeconds = 2.0)
        history.addRow(floatArrayOf(-24f, -36f), timeSeconds = 3.0)
        assertEquals(3, history.rowCount)
        assertEquals(1.0, history.oldestTimeSeconds)
        assertEquals(3.0, history.newestTimeSeconds)

        history.addRow(floatArrayOf(-30f, -30f), timeSeconds = 4.0)

        assertEquals(3, history.rowCount)
        assertEquals(2.0, history.oldestTimeSeconds)
        assertEquals(4.0, history.newestTimeSeconds)
        assertEquals(2.0, history.rowTimeSeconds(0))
        assertEquals(3.0, history.rowTimeSeconds(1))
        assertEquals(4.0, history.rowTimeSeconds(2))
        assertEquals(-12f, history.rowLevelDb(0, 0), 0.3f)
        assertEquals(-48f, history.rowLevelDb(0, 1), 0.3f)
        assertEquals(-30f, history.rowLevelDb(2, 0), 0.3f)

        val row = FloatArray(2)
        history.copyRowDb(1, row)
        assertEquals(-24f, row[0], 0.3f)
        assertEquals(-36f, row[1], 0.3f)
    }

    /** Time lookups find the first row after a time and the nearest row. */
    @Test
    fun timeLookups() {
        val history = WaterfallHistory(binCount = 1, capacityRows = 4)
        history.addRow(floatArrayOf(-10f), timeSeconds = 1.0)
        history.addRow(floatArrayOf(-20f), timeSeconds = 2.0)
        history.addRow(floatArrayOf(-30f), timeSeconds = 3.0)

        assertEquals(1, history.firstRowAtOrAfter(1.5))
        assertEquals(2, history.firstRowAtOrAfter(2.1))
        assertEquals(3, history.firstRowAtOrAfter(4.0))
        assertEquals(0, history.firstRowAtOrAfter(0.0))

        assertEquals(0, history.nearestRowIndex(0.5))
        assertEquals(0, history.nearestRowIndex(1.4))
        assertEquals(1, history.nearestRowIndex(1.6))
        assertEquals(2, history.nearestRowIndex(10.0))
    }

    /** Clear drops every row and resets lookups. */
    @Test
    fun clearDropsRows() {
        val history = WaterfallHistory(binCount = 1, capacityRows = 2)
        history.addRow(floatArrayOf(-10f), timeSeconds = 1.0)
        history.clear()

        assertEquals(0, history.rowCount)
        assertNull(history.oldestTimeSeconds)
        assertNull(history.newestTimeSeconds)
        assertNull(history.nearestRowIndex(1.0))
    }

    /** Timestamps going backwards are rejected. */
    @Test
    fun rejectsOutOfOrderRows() {
        val history = WaterfallHistory(binCount = 1, capacityRows = 2)
        history.addRow(floatArrayOf(-10f), timeSeconds = 2.0)
        assertFailsWith<IllegalArgumentException> {
            history.addRow(floatArrayOf(-10f), timeSeconds = 1.0)
        }
    }
}
