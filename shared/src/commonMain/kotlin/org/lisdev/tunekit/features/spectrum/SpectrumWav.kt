package org.lisdev.tunekit.features.spectrum

import kotlin.math.roundToInt

/** Size of the canonical PCM WAV header in bytes. */
internal const val WAV_HEADER_SIZE = 44

/** Bytes per sample of the 16-bit PCM recording stream. */
internal const val PCM16_BYTES_PER_SAMPLE = 2

/**
 * Converts one normalized float sample into a signed 16-bit PCM value.
 *
 * Positive full scale maps to 32767 and negative full scale maps to -32768;
 * non-finite samples become zero and values outside `-1f..1f` are clamped.
 *
 * @param sample Normalized input sample.
 * @return Signed 16-bit PCM sample in `-32768..32767`.
 */
internal fun pcm16Sample(sample: Float): Int {
    if (!sample.isFinite()) return 0
    val clamped = sample.coerceIn(-1f, 1f)
    return if (clamped >= 0f) {
        (clamped * 32767f).roundToInt().coerceIn(0, 32767)
    } else {
        (clamped * 32768f).roundToInt().coerceIn(-32768, 0)
    }
}

/**
 * Encodes normalized float samples into little-endian 16-bit PCM bytes.
 *
 * @param samples Source samples.
 * @param offset Start index in [samples].
 * @param count Number of samples to encode.
 * @param output Destination buffer with at least `outputOffset + count * 2`
 * bytes.
 * @param outputOffset Start offset in [output].
 * @return Number of bytes written (`count * 2`).
 */
internal fun encodePcm16Le(
    samples: FloatArray,
    offset: Int = 0,
    count: Int = samples.size - offset,
    output: ByteArray,
    outputOffset: Int = 0,
): Int {
    require(offset >= 0 && count >= 0 && offset + count <= samples.size) {
        "Invalid sample range [$offset, ${offset + count}) in ${samples.size}"
    }
    require(output.size - outputOffset >= count * PCM16_BYTES_PER_SAMPLE) {
        "Output buffer is too small for $count samples"
    }
    for (i in 0 until count) {
        val value = pcm16Sample(samples[offset + i])
        val index = outputOffset + i * PCM16_BYTES_PER_SAMPLE
        output[index] = (value and 0xFF).toByte()
        output[index + 1] = ((value shr 8) and 0xFF).toByte()
    }
    return count * PCM16_BYTES_PER_SAMPLE
}

/**
 * Builds a canonical 44-byte RIFF/WAVE header for 16-bit PCM.
 *
 * @param dataBytes Size of the PCM data payload in bytes.
 * @param sampleRate Sample rate in hertz.
 * @param channels Channel count.
 * @param bitsPerSample Bits per sample; only 16-bit PCM is supported.
 * @return Little-endian WAV header of [WAV_HEADER_SIZE] bytes.
 */
internal fun buildWavHeader(
    dataBytes: Long,
    sampleRate: Int,
    channels: Int = 1,
    bitsPerSample: Int = 16,
): ByteArray {
    require(dataBytes >= 0 && dataBytes <= 0xFFFFFFFFL - 36L) {
        "WAV payload is too large: $dataBytes"
    }
    require(sampleRate > 0) { "Sample rate must be positive: $sampleRate" }
    require(channels > 0) { "Channel count must be positive: $channels" }
    require(bitsPerSample == 16) { "Only 16-bit PCM is supported: $bitsPerSample" }
    val blockAlign = channels * bitsPerSample / 8
    val byteRate = sampleRate * blockAlign
    val header = ByteArray(WAV_HEADER_SIZE)
    writeAscii(header, 0, "RIFF")
    writeIntLe(header, 4, (36L + dataBytes).toInt())
    writeAscii(header, 8, "WAVE")
    writeAscii(header, 12, "fmt ")
    writeIntLe(header, 16, 16)
    writeShortLe(header, 20, 1)
    writeShortLe(header, 22, channels)
    writeIntLe(header, 24, sampleRate)
    writeIntLe(header, 28, byteRate)
    writeShortLe(header, 32, blockAlign)
    writeShortLe(header, 34, bitsPerSample)
    writeAscii(header, 36, "data")
    writeIntLe(header, 40, dataBytes.toInt())
    return header
}

/** Writes ASCII bytes into [buffer] at [offset]. */
private fun writeAscii(buffer: ByteArray, offset: Int, text: String) {
    for (i in text.indices) {
        buffer[offset + i] = text[i].code.toByte()
    }
}

/** Writes a 32-bit little-endian integer. */
private fun writeIntLe(buffer: ByteArray, offset: Int, value: Int) {
    buffer[offset] = (value and 0xFF).toByte()
    buffer[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    buffer[offset + 2] = ((value ushr 16) and 0xFF).toByte()
    buffer[offset + 3] = ((value ushr 24) and 0xFF).toByte()
}

/** Writes a 16-bit little-endian integer. */
private fun writeShortLe(buffer: ByteArray, offset: Int, value: Int) {
    buffer[offset] = (value and 0xFF).toByte()
    buffer[offset + 1] = ((value ushr 8) and 0xFF).toByte()
}
