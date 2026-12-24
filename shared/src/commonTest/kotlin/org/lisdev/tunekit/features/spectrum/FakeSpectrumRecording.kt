package org.lisdev.tunekit.features.spectrum

import org.lisdev.tunekit.core.settings.SpectrumRecordFormat

/**
 * Deterministic [SpectrumRecordingBackend] fake recording opened sessions
 * and all appended chunks/PNG models.
 */
internal class FakeSpectrumRecordingBackend : SpectrumRecordingBackend {

    /** Sessions opened through [openSession] in order. */
    val sessions = mutableListOf<FakeSpectrumRecordingSession>()

    /** When `true`, [openSession] returns `null`. */
    var failOpen = false

    override fun openSession(format: SpectrumRecordFormat): SpectrumRecordingSession? {
        if (failOpen) return null
        return FakeSpectrumRecordingSession(format).also { sessions += it }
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
    var finishWavThrows = false
    var savePngThrows = false
    var finishWavCalls = 0
        private set
    var savePngCalls = 0
        private set
    var cancelled = false
        private set

    override fun appendWav(samples: FloatArray) {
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
