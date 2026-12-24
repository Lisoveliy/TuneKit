package org.lisdev.tunekit.features.spectrum

import org.lisdev.tunekit.core.dsp.SPECTRUM_FLOOR_DB
import org.lisdev.tunekit.core.dsp.dequantizeDbfs
import org.lisdev.tunekit.core.dsp.quantizeDbfs
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Host tests for the file-backed [AndroidRecordingMapBuffer]: rows round-trip
 * through the temp file and the file is removed on close.
 */
class RecordingMapBufferAndroidTest {

    private fun withTempDir(block: (File) -> Unit) {
        val dir = File(System.getProperty("java.io.tmpdir"), "tunekit-rows-${System.nanoTime()}")
        assertTrue(dir.mkdirs())
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rowsRoundTripThroughTempFile() = withTempDir { dir ->
        val buffer = AndroidRecordingMapBuffer(fftSize = 1024, cacheDir = dir)
        val first = FloatArray(513) { -40f }
        val second = FloatArray(513) { -20f }
        second[10] = -10f

        buffer.addRow(timeSeconds = 0.25, levelsDb = first)
        buffer.addRow(timeSeconds = 1.5, levelsDb = second)

        assertEquals(2, buffer.rowCount)
        val rows = buffer.openRows()
        assertEquals(2, rows.rowCount)
        val row0 = rows.row(0)
        val row1 = rows.row(1)
        assertEquals(0.25, row0.timeSeconds, 1e-9)
        assertEquals(1.5, row1.timeSeconds, 1e-9)
        assertEquals(513, row0.levelsQ.size)
        assertEquals(quantizeDbfs(-40f), row0.levelsQ[0].toInt() and 0xFF)
        assertEquals(quantizeDbfs(-10f), row1.levelsQ[10].toInt() and 0xFF)
        assertEquals(-40f, dequantizeDbfs(row0.levelsQ[0].toInt() and 0xFF), 0.3f)
        assertEquals(SPECTRUM_FLOOR_DB, dequantizeDbfs(quantizeDbfs(SPECTRUM_FLOOR_DB)))
        rows.close()

        assertFalse(dir.listFiles().isNullOrEmpty(), "Temp file should exist before close")
        buffer.close()
        assertTrue(dir.listFiles().isNullOrEmpty(), "Temp file should be deleted on close")
    }

    @Test
    fun shortFrameIsIgnored() = withTempDir { dir ->
        val buffer = AndroidRecordingMapBuffer(fftSize = 1024, cacheDir = dir)
        buffer.addRow(0.0, FloatArray(10))
        assertEquals(0, buffer.rowCount)
        val rows = buffer.openRows()
        assertEquals(0, rows.rowCount)
        rows.close()
        buffer.close()
    }
}
