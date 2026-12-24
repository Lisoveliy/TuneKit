package org.lisdev.tunekit.features.spectrum

import org.lisdev.tunekit.core.dsp.FrequencyAxisScale
import org.lisdev.tunekit.core.dsp.quantizeDbfs
import org.lisdev.tunekit.core.settings.SpectrumDbfsScale
import org.lisdev.tunekit.core.settings.SpectrumRecordFormat

/**
 * One quantized map row recorded for the PNG export.
 *
 * @property timeSeconds Time since the recording start in seconds.
 * @property levelsQ Quantized spectrum levels in `0..255` over the internal
 * -120..0 dBFS range.
 */
internal data class SpectrumRecordedRow(
    val timeSeconds: Double,
    val levelsQ: ByteArray,
)

/**
 * Chronological source of recorded waterfall rows.
 *
 * Rows are ordered oldest first with non-decreasing timestamps, so streaming
 * consumers can process a whole recording without loading it into memory.
 * [close] releases any backing resources and is safe to call multiple times.
 */
internal interface SpectrumRecordedRows {

    /** Number of stored rows. */
    val rowCount: Int

    /**
     * Returns the row at chronological [index], `0` being the oldest row.
     */
    fun row(index: Int): SpectrumRecordedRow

    /** Releases backing resources; no-op for in-memory sources. */
    fun close() {}
}

/** Empty [SpectrumRecordedRows] used when no PNG rows were recorded. */
internal object EmptySpectrumRecordedRows : SpectrumRecordedRows {

    override val rowCount: Int = 0

    override fun row(index: Int): SpectrumRecordedRow {
        throw IndexOutOfBoundsException("No recorded rows: $index")
    }
}

/** In-memory [SpectrumRecordedRows] over a copied list. */
internal class ListSpectrumRecordedRows(
    private val rows: List<SpectrumRecordedRow>,
) : SpectrumRecordedRows {

    override val rowCount: Int
        get() = rows.size

    override fun row(index: Int): SpectrumRecordedRow = rows[index]
}

/** Wraps a list as an immutable in-memory [SpectrumRecordedRows] source. */
internal fun recordedRowsOf(rows: List<SpectrumRecordedRow>): SpectrumRecordedRows =
    ListSpectrumRecordedRows(rows.toList())

/**
 * Quantizes one frame's levels into the compact waterfall byte format.
 *
 * @param levelsDb Averaged frame levels in dBFS.
 * @param binCount Expected number of bins.
 * @return Quantized levels, or `null` when the frame is shorter than [binCount].
 */
internal fun quantizeRecordedLevels(levelsDb: FloatArray, binCount: Int): ByteArray? {
    if (levelsDb.size < binCount) return null
    return ByteArray(binCount) { bin -> quantizeDbfs(levelsDb[bin]).toByte() }
}

/**
 * Recording-time waterfall buffer holding every analyzed frame for the
 * whole recording duration; rows are quantized like the on-screen map.
 *
 * Platform implementations keep the rows outside the heap (Android writes
 * them to a temporary file), because recording duration is only limited by
 * the user.
 */
internal interface RecordingMapBuffer {

    /** Number of recorded rows. */
    val rowCount: Int

    /**
     * Appends one analyzed frame.
     *
     * @param timeSeconds Time since the recording start in seconds.
     * @param levelsDb Averaged frame levels in dBFS.
     */
    fun addRow(timeSeconds: Double, levelsDb: FloatArray)

    /**
     * Opens a chronological reader over the rows accumulated so far.
     *
     * @return Row source owned by the caller; close it when done.
     */
    fun openRows(): SpectrumRecordedRows

    /** Releases the backing storage and removes temporary files. */
    fun close()
}

/**
 * Immutable model of the PNG waterfall export rendered after recording
 * stops.
 *
 * @property rows Recorded waterfall rows, oldest first.
 * @property fftSize FFT window length of the rows.
 * @property sampleRate Sample rate in hertz.
 * @property scale Frequency axis scale locked at recording start.
 * @property dbfsScale dBFS scale layout locked at recording start.
 * @property floorDb Scale floor locked at recording start.
 * @property durationSeconds Recording duration in seconds.
 */
internal data class SpectrumPngModel(
    val rows: SpectrumRecordedRows,
    val fftSize: Int,
    val sampleRate: Int,
    val scale: FrequencyAxisScale,
    val floorDb: Float,
    val durationSeconds: Float,
    val dbfsScale: SpectrumDbfsScale = SpectrumDbfsScale.Linear,
)

/**
 * One active recording session backed by the platform storage.
 *
 * The session owns the WAV sink and the PNG saver created at recording
 * start so both files share the same timestamped base name. Methods are
 * called from the ViewModel recording pipeline.
 */
internal interface SpectrumRecordingSession {

    /**
     * Appends raw captured samples to the WAV file.
     *
     * @param samples Mono PCM samples normalized to `-1f..1f`.
     */
    fun appendWav(samples: FloatArray)

    /**
     * Finalizes the WAV file and publishes it.
     *
     * @return Human-readable saved location, or `null` when WAV was not
     * requested or saving failed.
     */
    fun finishWav(): String?

    /**
     * Renders the PNG waterfall from [model] in the background and
     * publishes it.
     *
     * @param model Complete recording map model.
     * @return Human-readable saved location, or `null` when PNG was not
     * requested or saving failed.
     */
    fun savePng(model: SpectrumPngModel): String?

    /**
     * Releases temporary resources and removes any unpublished temp file.
     * Safe to call after the files were finalized and multiple times.
     */
    fun cancel()
}

/**
 * Platform backend that opens recording sessions and publishes WAV/PNG
 * files into the shared media collections (or the app-specific directory
 * fallback).
 */
internal interface SpectrumRecordingBackend {

    /**
     * Opens a recording session for the requested output format.
     *
     * @param format Recording format from the spectrum settings.
     * @return Session or `null` when the session could not be created.
     */
    fun openSession(format: SpectrumRecordFormat): SpectrumRecordingSession?

    /**
     * Creates the buffer that stores quantized waterfall rows for a PNG
     * recording. Production keeps the rows in a temporary file so a long
     * recording does not exhaust the heap.
     *
     * @param fftSize FFT window length of the recorded frames.
     */
    fun openMapBuffer(fftSize: Int): RecordingMapBuffer
}

/** Creates the platform recording backend. */
internal expect fun createSpectrumRecordingBackend(): SpectrumRecordingBackend

/**
 * Requests the legacy storage permission when running on Android API
 * 24–28 and the permission is not granted yet; no-op elsewhere.
 */
internal expect fun requestLegacyStoragePermissionIfNeeded()
