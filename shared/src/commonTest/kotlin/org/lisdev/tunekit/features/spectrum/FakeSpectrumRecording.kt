package org.lisdev.tunekit.features.spectrum

import org.lisdev.tunekit.core.settings.SpectrumRecordFormat

/**
 * Deterministic [SpectrumRecordingBackend] fake recording opened sessions
 * and all appended chunks/PNG models.
 */
internal class FakeSpectrumRecordingBackend : SpectrumRecordingBackend {

    /** Sessions opened through [openSession] in order. */
    val sessions = mutableListOf<FakeSpectrumRecordingSession>()

    /** Map buffers opened through [openMapBuffer] in order. */
    val mapBuffers = mutableListOf<InMemoryRecordingMapBuffer>()

    /** When `true`, [openSession] returns `null`. */
    var failOpen = false

    override fun openSession(format: SpectrumRecordFormat): SpectrumRecordingSession? {
        if (failOpen) return null
        return FakeSpectrumRecordingSession(format).also { sessions += it }
    }

    override fun openMapBuffer(fftSize: Int): RecordingMapBuffer =
        InMemoryRecordingMapBuffer(fftSize).also { mapBuffers += it }
}

/**
 * In-memory [RecordingMapBuffer] for tests; production keeps rows in a temp
 * file. [openRows] snapshots the rows so closing the buffer does not
 * invalidate a model already handed to a fake recording session.
 */
internal class InMemoryRecordingMapBuffer(
    private val fftSize: Int,
) : RecordingMapBuffer {

    private val binCount = fftSize / 2 + 1
    private val rows = mutableListOf<SpectrumRecordedRow>()

    /** Whether [close] was called. */
    var closed = false
        private set

    /** When `true`, [addRow] throws like a failing disk write. */
    var addRowThrows = false

    /** When `true`, [openRows] throws like an unreadable temp file. */
    var openRowsThrows = false

    /** Number of [addRow] calls. */
    var addRowCalls = 0
        private set

    override val rowCount: Int
        get() = rows.size

    override fun addRow(timeSeconds: Double, levelsDb: FloatArray) {
        addRowCalls += 1
        if (addRowThrows) throw IllegalStateException("Map row write failed")
        if (closed) return
        val levelsQ = quantizeRecordedLevels(levelsDb, binCount) ?: return
        rows += SpectrumRecordedRow(timeSeconds, levelsQ)
    }

    override fun openRows(): SpectrumRecordedRows {
        if (openRowsThrows) throw IllegalStateException("Map rows open failed")
        return recordedRowsOf(rows)
    }

    override fun close() {
        closed = true
        rows.clear()
    }
}

/**
 * Deterministic [SpectrumRecordingSession] fake.
 *
 * @param format Format requested by the ViewModel.
 */
internal class FakeSpectrumRecordingSession(
    val format: SpectrumRecordFormat,
) : SpectrumRecordingSession {

    val wavChunks = mutableListOf<FloatArray>()
    val pngModels = mutableListOf<SpectrumPngModel>()

    var finishWavResult: String? = "Music/TuneKit/spectrum-fake.wav"
    var savePngResult: String? = "Pictures/TuneKit/spectrum-fake.png"
    var appendWavThrows = false
    var finishWavThrows = false
    var savePngThrows = false
    var appendWavCalls = 0
        private set
    var finishWavCalls = 0
        private set
    var savePngCalls = 0
        private set
    var cancelled = false
        private set

    override fun appendWav(samples: FloatArray) {
        appendWavCalls += 1
        if (appendWavThrows) throw IllegalStateException("WAV append failed")
        wavChunks += samples.copyOf()
    }

    override fun finishWav(): String? {
        finishWavCalls += 1
        if (finishWavThrows) throw IllegalStateException("WAV finalization failed")
        return finishWavResult
    }

    override fun savePng(model: SpectrumPngModel): String? {
        savePngCalls += 1
        pngModels += model
        if (savePngThrows) throw IllegalStateException("PNG rendering failed")
        return savePngResult
    }

    override fun cancel() {
        cancelled = true
    }
}
