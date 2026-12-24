package org.lisdev.tunekit.features.spectrum

import org.lisdev.tunekit.core.dsp.FrequencyAxisScale
import org.lisdev.tunekit.core.dsp.quantizeDbfs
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
 * Recording-time waterfall buffer holding every analyzed frame for the
 * whole recording duration; rows are quantized like the on-screen map.
 *
 * @param fftSize FFT window length of the recorded frames.
 */
internal class RecordingMapBuffer(private val fftSize: Int) {

    private val binCount = fftSize / 2 + 1
    private val rows = ArrayList<SpectrumRecordedRow>()

    /** Number of recorded rows. */
    val rowCount: Int
        get() = rows.size

    /**
     * Appends one analyzed frame.
     *
     * @param timeSeconds Time since the recording start in seconds.
     * @param levelsDb Averaged frame levels in dBFS.
     */
    fun addRow(timeSeconds: Double, levelsDb: FloatArray) {
        if (levelsDb.size < binCount) return
        val levelsQ = ByteArray(binCount) { bin ->
            quantizeDbfs(levelsDb[bin]).toByte()
        }
        rows.add(SpectrumRecordedRow(timeSeconds, levelsQ))
    }

    /**
     * Returns an immutable snapshot of the rows accumulated so far, oldest
     * first.
     */
    fun snapshotRows(): List<SpectrumRecordedRow> = rows.toList()
}

/**
 * Immutable model of the PNG waterfall export rendered after recording
 * stops.
 *
 * @property rows Recorded waterfall rows, oldest first.
 * @property fftSize FFT window length of the rows.
 * @property sampleRate Sample rate in hertz.
 * @property scale Frequency axis scale locked at recording start.
 * @property floorDb Scale floor locked at recording start.
 * @property durationSeconds Recording duration in seconds.
 */
internal data class SpectrumPngModel(
    val rows: List<SpectrumRecordedRow>,
    val fftSize: Int,
    val sampleRate: Int,
    val scale: FrequencyAxisScale,
    val floorDb: Float,
    val durationSeconds: Float,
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
}

/** Creates the platform recording backend. */
internal expect fun createSpectrumRecordingBackend(): SpectrumRecordingBackend

/**
 * Requests the legacy storage permission when running on Android API
 * 24–28 and the permission is not granted yet; no-op elsewhere.
 */
internal expect fun requestLegacyStoragePermissionIfNeeded()
