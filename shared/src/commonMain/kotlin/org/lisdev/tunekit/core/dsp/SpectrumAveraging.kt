package org.lisdev.tunekit.core.dsp

import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow

/**
 * Exponential averaging of spectrum frames in the power domain.
 *
 * Each bin level in dB is converted to power, smoothed with
 * `p = α · pNew + (1 − α) · pOld` where `α = 1 − exp(−Δt / τ)` follows the
 * actual interval between frames, and converted back to dB. The first frame
 * after reset initializes the state without smoothing; a zero or negative
 * time constant passes every frame through unchanged.
 *
 * @param binCount Number of spectrum bins.
 * @param tauMs Averaging time constant in milliseconds; `0` disables it.
 * @param floorDb Lower bound of the returned level in dBFS.
 * @param ceilingDb Upper bound of the returned level in dBFS.
 */
class PowerSpectrumAverager(
    val binCount: Int,
    val tauMs: Int,
    private val floorDb: Float = SPECTRUM_FLOOR_DB,
    private val ceilingDb: Float = SPECTRUM_CEILING_DB,
) {

    init {
        require(binCount > 0) { "Bin count must be positive: $binCount" }
        require(tauMs >= 0) { "Averaging time constant must be non-negative: $tauMs" }
        require(ceilingDb > floorDb) { "Ceiling must exceed floor" }
    }

    /** Power of the running average per bin. */
    private val smoothedPower = DoubleArray(binCount)

    /** Whether a previous frame is available to blend with. */
    private var initialized = false

    /** Whether averaging is disabled and input is copied through. */
    private val passthrough: Boolean = tauMs == 0

    /**
     * Clears the running average so the next processed frame initializes it.
     */
    fun reset() {
        initialized = false
    }

    /**
     * Processes one frame and writes the averaged level in dBFS.
     *
     * @param inputDb New frame levels in dBFS, at least [binCount] entries.
     * @param deltaSeconds Actual interval since the previous frame in
     * seconds; non-positive values fall back to no update of the average.
     * @param outputDb Destination array of at least [binCount] entries; may
     * be the same array as [inputDb].
     */
    fun process(
        inputDb: FloatArray,
        deltaSeconds: Float,
        outputDb: FloatArray,
    ) {
        require(inputDb.size >= binCount) { "Input has ${inputDb.size} bins, expected $binCount" }
        require(outputDb.size >= binCount) { "Output has ${outputDb.size} bins, expected $binCount" }

        if (passthrough) {
            for (bin in 0 until binCount) {
                outputDb[bin] = inputDb[bin].coerceIn(floorDb, ceilingDb)
            }
            initialized = true
            return
        }

        if (!initialized) {
            for (bin in 0 until binCount) {
                val db = inputDb[bin].coerceIn(floorDb, ceilingDb)
                smoothedPower[bin] = dbToPower(db)
                outputDb[bin] = db
            }
            initialized = true
            return
        }

        val dt = deltaSeconds.toDouble()
        val alpha = if (dt > 0.0 && dt.isFinite()) {
            1.0 - exp(-dt * 1000.0 / tauMs)
        } else {
            0.0
        }
        for (bin in 0 until binCount) {
            val db = inputDb[bin].coerceIn(floorDb, ceilingDb)
            val power = dbToPower(db)
            val blended = alpha * power + (1.0 - alpha) * smoothedPower[bin]
            smoothedPower[bin] = blended
            val outDb = powerToDb(blended).coerceIn(floorDb, ceilingDb)
            outputDb[bin] = outDb
        }
    }

    /** Converts dBFS to relative power `10^(dB/10)`. */
    private fun dbToPower(db: Float): Double = 10.0.pow(db / 10.0)

    /** Converts relative power back to dBFS. */
    private fun powerToDb(power: Double): Float = if (power > 0.0) {
        (10.0 * log10(power)).toFloat()
    } else {
        floorDb
    }
}
