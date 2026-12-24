package org.lisdev.tunekit.core.dsp

import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.sin

/**
 * Waveform produced by the frequency generator.
 */
enum class Waveform {
    /** Pure sine wave. */
    Sine,

    /** Band-limited square wave. */
    Square,

    /** Band-limited rising sawtooth wave. */
    Saw,

    /** Triangle wave integrated from the band-limited square. */
    Triangle,
}

/**
 * Streaming signal generator of the frequency generator tool.
 *
 * The phase accumulator is kept in `double` and runs continuously across
 * frequency, waveform and playing-state changes, so the output never jumps in
 * phase. Square and sawtooth use polyBLEP anti-aliasing; the triangle is the
 * leaky integral of the band-limited square normalized back to unit
 * amplitude. The output amplitude is fixed at [OUTPUT_AMPLITUDE] (-6 dBFS),
 * with a linear [FADE_DURATION_MS] fade-in/out and a crossfade between
 * waveforms, so starting, stopping and changing the waveform never click.
 *
 * Threading: [setFrequencyHz], [setWaveform] and [setPlaying] may be called
 * from any thread (the UI thread), while [render] runs on the audio output
 * thread. [reset] must only be called while no render is in progress.
 *
 * @param sampleRate Output sample rate in hertz.
 * @param initialFrequencyHz Initial frequency in hertz.
 * @param initialWaveform Initial waveform.
 */
class SignalGenerator(
    sampleRate: Int,
    initialFrequencyHz: Double = DEFAULT_FREQUENCY_HZ,
    initialWaveform: Waveform = Waveform.Sine,
) {
    private val sampleRate: Double = sampleRate.toDouble().coerceAtLeast(1.0)

    /** Envelope and waveform-crossfade increment per sample. */
    private val fadeStep: Double = 1.0 / (FADE_DURATION_MS / 1000.0 * this.sampleRate)

    /** Requested frequency read by the render loop, hertz. */
    @Volatile
    private var requestedFrequencyHz: Double = initialFrequencyHz

    /** Requested waveform read by the render loop. */
    @Volatile
    private var requestedWaveform: Waveform = initialWaveform

    /** Whether the envelope should ramp toward full amplitude. */
    @Volatile
    private var playing: Boolean = false

    /** Phase accumulator in turns (`0..1`), owned by the render thread. */
    private var phase: Double = 0.0

    /** Amplitude envelope in `0..1`, owned by the render thread. */
    private var envelope: Double = 0.0

    /** Leaky integrator state of the triangle waveform, owned by the render thread. */
    private var triangleIntegrator: Double = 0.0

    /** Waveform currently being rendered. */
    private var activeWaveform: Waveform = initialWaveform

    /** Waveform the active one is crossfading from. */
    private var crossfadeFrom: Waveform = initialWaveform

    /** Crossfade progress in `0..1`; `1` means no crossfade is active. */
    private var crossfadeProgress: Double = 1.0

    /**
     * Sets the output frequency in hertz. The new frequency takes effect from
     * the next rendered buffer with a continuous phase; non-finite and
     * non-positive values are ignored.
     *
     * @param frequencyHz Frequency in hertz.
     */
    fun setFrequencyHz(frequencyHz: Double) {
        if (frequencyHz.isFinite() && frequencyHz > 0.0) {
            requestedFrequencyHz = frequencyHz
        }
    }

    /**
     * Selects the waveform. Switching while playing crossfades from the
     * previous waveform to the new one over [FADE_DURATION_MS] without a
     * discontinuity.
     *
     * @param waveform New waveform.
     */
    fun setWaveform(waveform: Waveform) {
        if (requestedWaveform != waveform) {
            requestedWaveform = waveform
        }
    }

    /**
     * Starts or stops the tone. Starting ramps the amplitude up from its
     * current value to [OUTPUT_AMPLITUDE]; stopping ramps it down to silence.
     *
     * @param playing Whether the tone should be playing.
     */
    fun setPlaying(playing: Boolean) {
        this.playing = playing
    }

    /**
     * Resets the phase, envelope, triangle integrator and crossfade state for
     * a fresh stream. The requested frequency and waveform are kept, and the
     * playing state is set to `false`. Must only be called while no render is
     * in progress.
     */
    fun reset() {
        phase = 0.0
        envelope = 0.0
        triangleIntegrator = 0.0
        activeWaveform = requestedWaveform
        crossfadeFrom = requestedWaveform
        crossfadeProgress = 1.0
        playing = false
    }

    /**
     * Renders the next chunk of mono samples into [buffer]. Every element of
     * the buffer is overwritten with a sample in `-1f..1f`; the generator
     * output is scaled to [OUTPUT_AMPLITUDE].
     *
     * @param buffer Destination buffer, fully overwritten.
     * @param count Number of leading samples to fill; defaults to the whole
     * buffer.
     */
    fun render(buffer: FloatArray, count: Int = buffer.size) {
        val frames = count.coerceIn(0, buffer.size)
        if (frames == 0) return

        val frequency = requestedFrequencyHz
        val dt = (frequency / sampleRate).coerceIn(0.0, 0.5)
        val targetWaveform = requestedWaveform
        if (targetWaveform != activeWaveform) {
            crossfadeFrom = activeWaveform
            activeWaveform = targetWaveform
            crossfadeProgress = 0.0
        }
        val envelopeTarget = if (playing) 1.0 else 0.0
        val fadeIncrement = fadeStep

        for (index in 0 until frames) {
            val square = squareSample(phase, dt)
            triangleIntegrator = dt * square + (1.0 - dt) * triangleIntegrator
            val triangle = (4.0 * triangleIntegrator).coerceIn(-1.0, 1.0)
            val sample = if (crossfadeProgress < 1.0) {
                val progress = crossfadeProgress
                val from = waveformSample(crossfadeFrom, phase, dt, square, triangle)
                val to = waveformSample(activeWaveform, phase, dt, square, triangle)
                from * (1.0 - progress) + to * progress
            } else {
                waveformSample(activeWaveform, phase, dt, square, triangle)
            }

            if (envelope < envelopeTarget) {
                envelope = minOf(envelopeTarget, envelope + fadeIncrement)
            } else if (envelope > envelopeTarget) {
                envelope = maxOf(envelopeTarget, envelope - fadeIncrement)
            }
            if (crossfadeProgress < 1.0) {
                crossfadeProgress = minOf(1.0, crossfadeProgress + fadeIncrement)
            }

            val scaled = sample.coerceIn(-1.0, 1.0) * envelope * OUTPUT_AMPLITUDE
            buffer[index] = scaled.toFloat()

            phase += dt
            if (phase >= 1.0) phase -= 1.0
        }
    }

    /** Value of [waveform] at the given phase and phase increment. */
    private fun waveformSample(
        waveform: Waveform,
        phase: Double,
        dt: Double,
        square: Double,
        triangle: Double,
    ): Double = when (waveform) {
        Waveform.Sine -> sin(2.0 * PI * phase)
        Waveform.Square -> square
        Waveform.Saw -> 2.0 * phase - 1.0 - polyBlep(phase, dt)
        Waveform.Triangle -> triangle
    }

    /** Naive square wave with polyBLEP smoothing at both transitions. */
    private fun squareSample(phase: Double, dt: Double): Double {
        val naive = if (phase < 0.5) 1.0 else -1.0
        val halfPhase = if (phase < 0.5) phase + 0.5 else phase - 0.5
        return naive + polyBlep(phase, dt) - polyBlep(halfPhase, dt)
    }

    /**
     * Two-sample polynomial band-limited step correction around a phase
     * wrap, following the standard polyBLEP formulation.
     */
    private fun polyBlep(phase: Double, dt: Double): Double {
        if (dt <= 0.0) return 0.0
        return when {
            phase < dt -> {
                val x = phase / dt
                x + x - x * x - 1.0
            }

            phase > 1.0 - dt -> {
                val x = (phase - 1.0) / dt
                x * x + x + x + 1.0
            }

            else -> 0.0
        }
    }

    companion object {
        /** Fixed digital output amplitude (-6 dBFS). */
        const val OUTPUT_AMPLITUDE = 0.5f

        /** Duration of the linear fade-in, fade-out and waveform crossfade in milliseconds. */
        const val FADE_DURATION_MS = 20

        /** Default frequency of the generator in hertz. */
        const val DEFAULT_FREQUENCY_HZ = 440.0
    }
}
