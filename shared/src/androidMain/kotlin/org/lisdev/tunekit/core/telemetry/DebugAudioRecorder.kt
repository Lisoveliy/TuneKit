package org.lisdev.tunekit.core.telemetry

import org.lisdev.tunekit.AppContextHolder
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * Debug-only recorder of the captured microphone PCM stream.
 *
 * While debug telemetry is active, the raw 16-bit mono samples of every
 * capture session are written to a separate file under the app-specific
 * external files directory (`Android/data/<package>/files/telemetry/`),
 * which stays readable with `adb pull` without root or `run-as`; the
 * internal files directory is used only when external storage is missing.
 * Older dumps beyond [MAX_FILES] are deleted at the start of a session, and
 * writing stops after [MAX_BYTES] per file to keep a forgotten debug session
 * from filling the device storage. Release builds never create the recorder
 * or touch the files.
 */
internal class DebugAudioRecorder {

    /** Buffered file stream of the active session; `null` when inactive. */
    private var stream: BufferedOutputStream? = null

    /** Reused little-endian conversion buffer for one read chunk. */
    private var byteBuffer = ByteArray(0)

    /** Bytes written to the current session file. */
    private var bytesWritten = 0L

    /** Target file of the current session; `null` when inactive. */
    private var target: File? = null

    /** Starts a fresh capture dump; a no-op outside debug builds. */
    @Synchronized
    fun start() {
        if (!DebugTelemetry.isEnabled) return
        val context = AppContextHolder.context
        val directory = context.getExternalFilesDir(TELEMETRY_DIR)
            ?: File(context.filesDir, TELEMETRY_DIR)
        if (!directory.exists()) directory.mkdirs()
        rotateFiles(directory)
        val file = File(directory, "capture-${System.currentTimeMillis()}.pcm")
        val opened = runCatching {
            BufferedOutputStream(FileOutputStream(file, false))
        }.getOrNull() ?: return
        stream = opened
        target = file
        bytesWritten = 0L
        DebugTelemetry.log("audio") { "pcm_dump_start path=${file.absolutePath}" }
    }

    /**
     * Keeps at most [MAX_FILES] newest dumps in [directory], deleting older
     * captures before a new one starts.
     */
    private fun rotateFiles(directory: File) {
        val existing = directory.listFiles { file ->
            file.isFile && file.name.startsWith(DUMP_PREFIX) && file.name.endsWith(DUMP_SUFFIX)
        } ?: return
        val excess = existing.size - (MAX_FILES - 1)
        if (excess <= 0) return
        existing.sortedBy { it.name }.take(excess).forEach { runCatching { it.delete() } }
    }

    /** Whether a dump file is open and accepting samples. */
    @Synchronized
    fun isActive(): Boolean = stream != null

    /**
     * Appends [length] samples of [samples] to the dump as little-endian
     * 16-bit PCM. Failures are swallowed so debugging can never break the
     * capture pipeline.
     */
    @Synchronized
    fun write(samples: ShortArray, length: Int) {
        if (length <= 0) return
        if (bytesWritten >= MAX_BYTES) {
            finishLocked()
            return
        }
        val output = stream ?: return
        val count = minOf(length, samples.size)
        val byteCount = count * 2
        if (byteBuffer.size < byteCount) byteBuffer = ByteArray(byteCount)
        for (index in 0 until count) {
            val value = samples[index].toInt()
            byteBuffer[index * 2] = (value and 0xFF).toByte()
            byteBuffer[index * 2 + 1] = ((value shr 8) and 0xFF).toByte()
        }
        runCatching { output.write(byteBuffer, 0, byteCount) }
        bytesWritten += byteCount
    }

    /** Flushes and closes the dump, logging the number of captured bytes. */
    @Synchronized
    fun close() {
        finishLocked()
    }

    /**
     * Closes the active stream and resets the session state, logging the
     * dump path and byte count before they are cleared. Calling it again
     * when no dump is active is a no-op.
     */
    private fun finishLocked() {
        val output = stream ?: return
        val wrote = bytesWritten
        val path = target?.absolutePath ?: "-"
        stream = null
        target = null
        bytesWritten = 0L
        runCatching { output.flush() }
        runCatching { output.close() }
        if (wrote > 0L) {
            DebugTelemetry.log("audio") { "pcm_dump_end path=$path bytes=$wrote" }
        }
    }

    private companion object {
        /** Subdirectory of the app files directory holding debug artifacts. */
        const val TELEMETRY_DIR = "telemetry"

        /** Prefix of per-session raw capture files. */
        const val DUMP_PREFIX = "capture-"

        /** Suffix of per-session raw capture files. */
        const val DUMP_SUFFIX = ".pcm"

        /** Number of newest dumps kept on the device. */
        const val MAX_FILES = 4

        /** Upper bound of one dump in bytes (about 12 minutes of 44.1 kHz mono 16-bit). */
        const val MAX_BYTES = 64L * 1024L * 1024L
    }
}
