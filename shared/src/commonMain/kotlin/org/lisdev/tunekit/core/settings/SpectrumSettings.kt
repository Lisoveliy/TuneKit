package org.lisdev.tunekit.core.settings

import kotlin.math.roundToInt

/** Display mode of the spectrum analyzer. */
enum class SpectrumViewMode {
    /** Frequency/level spectrum graph only. */
    Spectrum,

    /** Time/frequency waterfall map only. */
    Map,

    /** Spectrum graph and waterfall map together. */
    Both,
}

/**
 * FFT window size of the spectrum analyzer.
 *
 * @property samples Window length in samples at [org.lisdev.tunekit.core.audio.AudioFormatSpec.SAMPLE_RATE].
 */
enum class SpectrumFftSize(val samples: Int) {
    /** 1024 samples: 23 ms window, 43 Hz per bin. */
    Fft1024(1024),

    /** 2048 samples: 46 ms window, 21.5 Hz per bin. */
    Fft2048(2048),

    /** 4096 samples: 93 ms window, 10.8 Hz per bin. */
    Fft4096(4096),

    /** 8192 samples: 186 ms window, 5.4 Hz per bin. */
    Fft8192(8192),
}

/**
 * Overlap between consecutive FFT windows.
 *
 * @property percent Overlap percentage; hop = (1 − percent / 100) × window size.
 */
enum class SpectrumOverlap(val percent: Int) {
    /** Half-overlap: hop is N/2. */
    Percent50(50),

    /** Three-quarter overlap: hop is N/4. */
    Percent75(75),
    ;

    /**
     * Number of samples between consecutive FFT frames.
     *
     * @param fftSize Selected FFT window size.
     */
    fun hopSamples(fftSize: SpectrumFftSize): Int = fftSize.samples * (100 - percent) / 100
}

/**
 * Exponential averaging time constant of the spectrum.
 *
 * @property tauMs Time constant in milliseconds; `0` means no averaging.
 */
enum class SpectrumAveraging(val tauMs: Int) {
    /** No temporal smoothing. */
    Off(0),

    /** Very fast smoothing: 50 ms. */
    Ms50(50),

    /** Fast smoothing: 100 ms. */
    Ms100(100),

    /** Medium smoothing: 300 ms. */
    Ms300(300),

    /** Slow smoothing: 1 s. */
    Ms1000(1000),
}

/** Frequency axis scale of the spectrum graph and the waterfall map. */
enum class SpectrumScale {
    /** Logarithmic 20 Hz – 20 kHz axis. */
    Log,

    /** Linear 0 – 20 kHz axis. */
    Linear,
}

/**
 * Peak-hold duration of the spectrum graph.
 *
 * @property seconds How long a held peak stays at its maximum after the
 * last update; `null` means infinite hold until the manual reset.
 */
enum class SpectrumPeakHold(val seconds: Int?) {
    /** Hold peaks for 1 s. */
    Seconds1(1),

    /** Hold peaks for 5 s. */
    Seconds5(5),

    /** Hold peaks for 10 s. */
    Seconds10(10),

    /** Hold peaks for 30 s. */
    Seconds30(30),

    /** Hold peaks until the user resets them. */
    Infinite(null),
}

/**
 * Visible history duration of the waterfall map.
 *
 * @property seconds History length in seconds.
 */
enum class SpectrumMapHistory(val seconds: Int) {
    /** 5 s of history. */
    Seconds5(5),

    /** 10 s of history. */
    Seconds10(10),

    /** 30 s of history. */
    Seconds30(30),
}

/** Items saved by the spectrum analyzer recording. */
enum class SpectrumRecordFormat {
    /** Raw microphone stream as a WAV file. */
    Wav,

    /** Waterfall map over the whole recording as a PNG image. */
    Png,

    /** Both WAV and PNG files. */
    WavAndPng,
}

/**
 * Persistent settings of the spectrum analyzer tool.
 *
 * The floor is the bottom of the dBFS scale; the top is always 0 dBFS. The
 * value is kept within [FLOOR_MIN_DB]..[FLOOR_MAX_DB] and snapped to
 * [FLOOR_STEP_DB] by [withFloorDb], matching the on-screen floor slider.
 * Constructing the settings with an out-of-range floor throws
 * [IllegalArgumentException] so the UI and the renderer never have to deal
 * with an unrepresentable scale.
 *
 * @property viewMode Selected display mode.
 * @property fftSize FFT window size.
 * @property overlap Overlap of consecutive FFT windows.
 * @property averaging Exponential averaging time constant.
 * @property scale Frequency axis scale.
 * @property floorDb Bottom of the dBFS axis.
 * @property peakHold Peak-hold duration.
 * @property mapHistory Visible history length of the map.
 * @property recordFormat Files produced by the recording button.
 */
data class SpectrumSettings(
    val viewMode: SpectrumViewMode = SpectrumViewMode.Spectrum,
    val fftSize: SpectrumFftSize = SpectrumFftSize.Fft4096,
    val overlap: SpectrumOverlap = SpectrumOverlap.Percent50,
    val averaging: SpectrumAveraging = SpectrumAveraging.Ms300,
    val scale: SpectrumScale = SpectrumScale.Log,
    val floorDb: Float = DEFAULT_FLOOR_DB,
    val peakHold: SpectrumPeakHold = SpectrumPeakHold.Seconds5,
    val mapHistory: SpectrumMapHistory = SpectrumMapHistory.Seconds10,
    val recordFormat: SpectrumRecordFormat = SpectrumRecordFormat.WavAndPng,
) {
    init {
        require(floorDb in FLOOR_MIN_DB..FLOOR_MAX_DB) {
            "Floor $floorDb dBFS must be within $FLOOR_MIN_DB..$FLOOR_MAX_DB"
        }
    }

    /**
     * Returns a copy with the floor clamped to the supported range and
     * snapped to [FLOOR_STEP_DB].
     *
     * @param value Requested floor in dBFS.
     */
    fun withFloorDb(value: Float): SpectrumSettings {
        val clamped = value.coerceIn(FLOOR_MIN_DB, FLOOR_MAX_DB)
        val steps = ((clamped - FLOOR_MIN_DB) / FLOOR_STEP_DB).roundToInt()
        val snapped = (FLOOR_MIN_DB + steps * FLOOR_STEP_DB).coerceIn(FLOOR_MIN_DB, FLOOR_MAX_DB)
        return copy(floorDb = snapped)
    }

    companion object {
        /** Lowest supported floor of the dBFS scale. */
        const val FLOOR_MIN_DB = -120f

        /** Highest supported floor of the dBFS scale. */
        const val FLOOR_MAX_DB = -40f

        /** Step of the floor slider and of the snapped floor value. */
        const val FLOOR_STEP_DB = 5f

        /** Default floor of the dBFS scale. */
        const val DEFAULT_FLOOR_DB = -100f
    }
}
