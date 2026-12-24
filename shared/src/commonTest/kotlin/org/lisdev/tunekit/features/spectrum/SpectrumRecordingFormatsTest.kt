package org.lisdev.tunekit.features.spectrum

import org.lisdev.tunekit.core.dsp.FrequencyAxisScale
import org.lisdev.tunekit.core.dsp.quantizeDbfs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tests for the WAV encoder, PNG map rasterizer and recording timer.
 */
class SpectrumRecordingFormatsTest {

    private fun readIntLe(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private fun readShortLe(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8))
            .toShort()
            .toInt()

    @Test
    fun pcmSampleConvertsAndClamps() {
        assertEquals(0, pcm16Sample(0f))
        assertEquals(32767, pcm16Sample(1f))
        assertEquals(-32768, pcm16Sample(-1f))
        assertEquals(32767, pcm16Sample(2f))
        assertEquals(-32768, pcm16Sample(-2f))
        assertEquals(0, pcm16Sample(Float.NaN))
        assertEquals(8192, pcm16Sample(0.25f))
        assertEquals(-8192, pcm16Sample(-0.25f))
    }

    @Test
    fun encodesLittleEndianPcm16() {
        val samples = floatArrayOf(0f, 0.25f, -0.25f, 1f)
        val output = ByteArray(samples.size * 2)

        val written = encodePcm16Le(samples, output = output)

        assertEquals(8, written)
        assertEquals(0, readShortLe(output, 0))
        assertEquals(8192, readShortLe(output, 2))
        assertEquals(-8192, readShortLe(output, 4))
        assertEquals(32767, readShortLe(output, 6))
    }

    @Test
    fun wavHeaderHasCanonicalFields() {
        val header = buildWavHeader(dataBytes = 1000L, sampleRate = 44_100)

        assertEquals(44, header.size)
        assertEquals("RIFF", header.copyOfRange(0, 4).decodeToString())
        assertEquals("WAVE", header.copyOfRange(8, 12).decodeToString())
        assertEquals("fmt ", header.copyOfRange(12, 16).decodeToString())
        assertEquals("data", header.copyOfRange(36, 40).decodeToString())
        assertEquals(1036, readIntLe(header, 4))
        assertEquals(16, readIntLe(header, 16))
        assertEquals(1, readShortLe(header, 20))
        assertEquals(1, readShortLe(header, 22))
        assertEquals(44_100, readIntLe(header, 24))
        assertEquals(88_200, readIntLe(header, 28))
        assertEquals(2, readShortLe(header, 32))
        assertEquals(16, readShortLe(header, 34))
        assertEquals(1000, readIntLe(header, 40))
    }

    @Test
    fun formatsRecordingTimer() {
        assertEquals("00:00", formatRecordingTimer(0))
        assertEquals("00:05", formatRecordingTimer(5))
        assertEquals("01:05", formatRecordingTimer(65))
        assertEquals("59:59", formatRecordingTimer(3599))
        assertEquals("60:00", formatRecordingTimer(3600))
        assertEquals("100:00", formatRecordingTimer(6000))
        assertEquals("00:00", formatRecordingTimer(-5))
    }

    private fun recordedRow(timeSeconds: Double, levelDb: Float): SpectrumRecordedRow {
        val q = quantizeDbfs(levelDb).toByte()
        return SpectrumRecordedRow(timeSeconds, ByteArray(513) { q })
    }

    @Test
    fun pngMapRendersOldestTopNewestBottomAndFloorBlack() {
        val model = SpectrumPngModel(
            rows = recordedRowsOf(
                listOf(
                    recordedRow(0.0, -100f),
                    recordedRow(1.0, -20f),
                ),
            ),
            fftSize = 1024,
            sampleRate = 44_100,
            scale = FrequencyAxisScale.Linear,
            floorDb = -60f,
            durationSeconds = 1f,
        )

        val pixels = renderSpectrumPngMapPixels(model, width = 1, height = 2)

        // Top band covers the old row (-100 dBFS, below the -60 floor).
        assertEquals(0xFF000000.toInt(), pixels[0])
        // Bottom band covers the new row (-20 dBFS, above the floor).
        val bottom = pixels[1]
        assertEquals(0xFF, (bottom ushr 24) and 0xFF)
        val red = (bottom ushr 16) and 0xFF
        assertEquals(red, (bottom ushr 8) and 0xFF)
        assertEquals(red, bottom and 0xFF)
        assertTrue(red > 0)
    }

    @Test
    fun pngMapDecimatesRowsByColumnMaximum() {
        val geometry = SpectrumPngModel(
            rows = recordedRowsOf(emptyList()),
            fftSize = 1024,
            sampleRate = 44_100,
            scale = FrequencyAxisScale.Linear,
            floorDb = -100f,
            durationSeconds = 1f,
        )
        val quiet = renderSpectrumPngMapPixels(
            geometry.copy(rows = recordedRowsOf(listOf(recordedRow(0.0, -80f)))),
            width = 1,
            height = 1,
        )
        val mixed = renderSpectrumPngMapPixels(
            geometry.copy(
                rows = recordedRowsOf(listOf(recordedRow(0.0, -80f), recordedRow(0.5, -20f))),
            ),
            width = 1,
            height = 1,
        )
        val quietGray = quiet[0] and 0xFF
        val mixedGray = mixed[0] and 0xFF
        assertTrue(mixedGray > quietGray, "Bucket max must keep the louder row")
    }

    @Test
    fun pngMapWithoutRowsIsBlack() {
        val model = SpectrumPngModel(
            rows = recordedRowsOf(emptyList()),
            fftSize = 1024,
            sampleRate = 44_100,
            scale = FrequencyAxisScale.Logarithmic,
            floorDb = -100f,
            durationSeconds = 3f,
        )
        val pixels = renderSpectrumPngMapPixels(model, width = 2, height = 2)
        assertTrue(pixels.all { it == 0xFF000000.toInt() })
    }
}
