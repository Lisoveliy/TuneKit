package org.lisdev.tunekit.core.dsp

import org.lisdev.tunekit.core.music.centsBetween
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests for the YIN fundamental frequency estimator on synthetic signals
 * with well-known ground truth.
 */
class YinTest {

    private val yin = Yin()

    @Test
    fun detectsLowE2() {
        assertPitchDetected(82.41f)
    }

    @Test
    fun detectsG3() {
        assertPitchDetected(196f)
    }

    @Test
    fun detectsDetectionFloor() {
        assertPitchDetected(DETECTION_FLOOR_HZ)
    }

    @Test
    fun detectsDetectionCeiling() {
        assertPitchDetected(DETECTION_CEILING_HZ, CEILING_MAX_RELATIVE_ERROR)
    }

    @Test
    fun detectsA4() {
        assertPitchDetected(440f)
    }

    @Test
    fun detectsE5() {
        assertPitchDetected(659.25f)
    }

    @Test
    fun detectsA5() {
        assertPitchDetected(880f)
    }

    @Test
    fun detectsBassE1Sawtooth() {
        val samples = sawtooth(BASS_E1_HZ, SAMPLE_RATE, Yin.DEFAULT_WINDOW_SIZE)
        val actual = yin.findPitch(samples, SAMPLE_RATE)
        assertNotNull(actual, "No pitch detected for the E1 sawtooth")
        assertEquals(BASS_E1_HZ, actual, BASS_E1_HZ * MAX_RELATIVE_ERROR)
    }

    @Test
    fun detectsToneWithSuppressedFundamental() {
        val amplitude = 0.5f
        val samples = FloatArray(Yin.DEFAULT_WINDOW_SIZE) { index ->
            val t = index.toFloat() / SAMPLE_RATE
            val second = 0.3f * sin(2f * PI * 2f * LOW_E2_HZ * t)
            val third = 0.2f * sin(2f * PI * 3f * LOW_E2_HZ * t)
            val fourth = 0.1f * sin(2f * PI * 4f * LOW_E2_HZ * t)
            (amplitude * (second + third + fourth)).toFloat()
        }
        val actual = yin.findPitch(samples, SAMPLE_RATE)
        assertNotNull(actual, "No pitch detected without the fundamental")
        assertEquals(LOW_E2_HZ, actual, LOW_E2_HZ * MAX_RELATIVE_ERROR)
    }

    @Test
    fun detectsBassThroughNoise() {
        val samples = noisySine(LOW_E2_HZ, SAMPLE_RATE, Yin.DEFAULT_WINDOW_SIZE, NOISE_AMPLITUDE)
        val actual = yin.findPitch(samples, SAMPLE_RATE)
        assertNotNull(actual, "No pitch detected for the noisy ${LOW_E2_HZ}Hz tone")
        assertEquals(LOW_E2_HZ, actual, LOW_E2_HZ * NOISY_MAX_RELATIVE_ERROR)
    }

    @Test
    fun detectsDecayingTone() {
        val samples = FloatArray(Yin.DEFAULT_WINDOW_SIZE) { index ->
            val t = index.toFloat() / SAMPLE_RATE
            (SINE_AMPLITUDE * exp(-t / DECAY_TAU_SECONDS) * sin(2.0 * PI * LOW_E2_HZ * t)).toFloat()
        }
        val actual = yin.findPitch(samples, SAMPLE_RATE)
        assertNotNull(actual, "No pitch detected for the decaying tone")
        assertEquals(LOW_E2_HZ, actual, LOW_E2_HZ * DECAYED_MAX_RELATIVE_ERROR)
    }

    @Test
    fun attackGlideDampsTowardsTheSettledPitch() {
        // A plucked low string rings sharp for the first tens of
        // milliseconds and settles: the estimate integrates the whole
        // window, so the integrated glide must stay within a few cents of
        // the settled pitch and run clearly below the bias of the old
        // short 100 ms window.
        val longSamples = attackGlide(BASS_E1_HZ, SAMPLE_RATE, Yin.DEFAULT_WINDOW_SIZE)
        val longEstimate = assertNotNull(yin.findPitch(longSamples, SAMPLE_RATE))
        val longCents = abs(centsBetween(longEstimate, BASS_E1_HZ))
        assertTrue(longCents <= GLIDE_MAX_CENTS, "Attack glide drifted ${longCents}c from the settled pitch")

        val shortYin = Yin(windowSize = LEGACY_WINDOW_SIZE)
        val shortSamples = attackGlide(BASS_E1_HZ, SAMPLE_RATE, LEGACY_WINDOW_SIZE)
        val shortEstimate = assertNotNull(shortYin.findPitch(shortSamples, SAMPLE_RATE))
        val shortCents = abs(centsBetween(shortEstimate, BASS_E1_HZ))
        assertTrue(longCents < shortCents, "The longer window must damp the glide better")
    }

    @Test
    fun shallowDipIsRescuedByFallback() {
        // A non-stationary bass frame whose dips never sink below a strict
        // absolute threshold: the estimator without the fallback rejects it,
        // while the default one still detects the fundamental.
        val samples = FloatArray(Yin.DEFAULT_WINDOW_SIZE) { index ->
            val t = index.toFloat() / SAMPLE_RATE
            val modulation = 1f + AM_DEPTH * sin(2.0 * PI * AM_RATE_HZ * t)
            (SINE_AMPLITUDE * modulation * sin(2.0 * PI * LOW_E2_HZ * t)).toFloat()
        }
        val strict = Yin(threshold = STRICT_THRESHOLD, fallbackThreshold = STRICT_THRESHOLD)
        assertNull(strict.findPitch(samples, SAMPLE_RATE), "Strict YIN must reject the shallow dip")
        val actual = yin.findPitch(samples, SAMPLE_RATE)
        assertNotNull(actual, "Default YIN must rescue the frame via the fallback")
        assertEquals(LOW_E2_HZ, actual, LOW_E2_HZ * NOISY_MAX_RELATIVE_ERROR)
    }

    @Test
    fun silenceReturnsNull() {
        val samples = FloatArray(Yin.DEFAULT_WINDOW_SIZE)
        assertNull(yin.findPitch(samples, SAMPLE_RATE))
    }

    @Test
    fun constantSignalReturnsNull() {
        val samples = FloatArray(Yin.DEFAULT_WINDOW_SIZE) { 0.5f }
        assertNull(yin.findPitch(samples, SAMPLE_RATE))
    }

    @Test
    fun whiteNoiseReturnsNull() {
        val random = Random(RANDOM_SEED)
        val samples = FloatArray(Yin.DEFAULT_WINDOW_SIZE) { random.nextFloat() * 2f - 1f }
        assertNull(yin.findPitch(samples, SAMPLE_RATE))
    }

    @Test
    fun frequencyBelowDetectionRangeReturnsNull() {
        val samples = sine(BELOW_RANGE_HZ, SAMPLE_RATE, Yin.DEFAULT_WINDOW_SIZE)
        assertNull(yin.findPitch(samples, SAMPLE_RATE))
    }

    @Test
    fun frequencyAboveDetectionRangeReturnsNull() {
        val samples = sine(ABOVE_RANGE_HZ, SAMPLE_RATE, Yin.DEFAULT_WINDOW_SIZE)
        assertNull(yin.findPitch(samples, SAMPLE_RATE))
    }

    /**
     * Feeds the estimator with a pure sine at [expectedHz] and asserts the
     * estimate stays within the given relative tolerance of the expected
     * frequency.
     *
     * @param maxRelativeError Accepted relative error for this estimate;
     * the default `0.1%` holds for musically sampled notes, while the
     * detection ceiling needs a wider margin because one lag of the coarse
     * sub-sample grid covers a larger frequency step up there.
     */
    private fun assertPitchDetected(expectedHz: Float, maxRelativeError: Float = MAX_RELATIVE_ERROR) {
        val samples = sine(expectedHz, SAMPLE_RATE, Yin.DEFAULT_WINDOW_SIZE)
        val actual = yin.findPitch(samples, SAMPLE_RATE)
        assertNotNull(actual, "No pitch detected for ${expectedHz}Hz")
        val tolerance = expectedHz * maxRelativeError
        assertEquals(expectedHz, actual, tolerance, "Expected ${expectedHz}Hz, got ${actual}Hz")
    }

    /**
     * Builds a pure sine used by the tests. The amplitude of `0.5` and the
     * zero starting phase are far above the silence level and carry many
     * full periods inside the window for every tested frequency, which is
     * exactly the input shape YIN expects.
     */
    private fun sine(
        frequencyHz: Float,
        sampleRate: Int,
        length: Int,
        amplitude: Float = SINE_AMPLITUDE,
    ): FloatArray = FloatArray(length) { index ->
        amplitude * sin(2.0 * PI * frequencyHz * index / sampleRate).toFloat()
    }

    /** Naively sampled sawtooth: full harmonic stack over the fundamental. */
    private fun sawtooth(frequencyHz: Float, sampleRate: Int, length: Int): FloatArray {
        val period = sampleRate / frequencyHz
        return FloatArray(length) { index ->
            (((index % period) / period) * 2f - 1f) * SINE_AMPLITUDE * SAWTOOTH_AMPLITUDE_FACTOR
        }
    }

    /** Sine of [frequencyHz] mixed with seeded uniform noise. */
    private fun noisySine(
        frequencyHz: Float,
        sampleRate: Int,
        length: Int,
        noiseAmplitude: Float,
    ): FloatArray {
        val random = Random(RANDOM_SEED)
        return FloatArray(length) { index ->
            val tone = SINE_AMPLITUDE * sin(2.0 * PI * frequencyHz * index / sampleRate)
            val noise = (random.nextFloat() * 2f - 1f) * noiseAmplitude
            (tone + noise).toFloat()
        }
    }

    /**
     * Harmonic stack whose instantaneous frequency glides down from
     * `+30c` to the settled [frequencyHz] with the [ATTACK_GLIDE_TAU] time
     * constant — a stylized attack of a plucked low string.
     */
    private fun attackGlide(frequencyHz: Float, sampleRate: Int, length: Int): FloatArray {
        var phase = 0.0
        return FloatArray(length) { index ->
            val t = index.toFloat() / sampleRate
            val instant = 2.0 * PI * frequencyHz * (1.0 + ATTACK_GLIDE * exp(-t / ATTACK_GLIDE_TAU_SECONDS))
            phase += instant / sampleRate
            var sum = 0.0
            for (harmonic in 1..5) {
                sum += (1.0 / harmonic) * sin(harmonic * phase)
            }
            (ATTACK_GLIDE_AMPLITUDE * sum).toFloat()
        }
    }

    private companion object {
        /** Sample rate of the synthetic signals in hertz. */
        const val SAMPLE_RATE = 44_100

        /** Amplitude of the test sines; scale-independent for YIN. */
        const val SINE_AMPLITUDE = 0.5f

        /** Seed that fixes the white noise realization of the noise test. */
        const val RANDOM_SEED = 42

        /** E1 tested as a harmonic-rich sawtooth. */
        const val BASS_E1_HZ = 41.203f

        /** Low E2 used by the weak-signal and fallback tests. */
        const val LOW_E2_HZ = 82.41f

        /** Amplitude of the noise mixed into the bass tone. */
        const val NOISE_AMPLITUDE = 0.08f

        /** Decay time constant of the decaying-tone test in seconds. */
        const val DECAY_TAU_SECONDS = 0.15f

        /** Depth of the amplitude modulation in the fallback test. */
        const val AM_DEPTH = 0.8f

        /** Rate of the amplitude modulation in hertz. */
        const val AM_RATE_HZ = 8f

        /** Threshold so strict that the modulated frame never passes it. */
        const val STRICT_THRESHOLD = 0.01f

        /** Attenuation of the raw sawtooth against the pure sine tests. */
        const val SAWTOOTH_AMPLITUDE_FACTOR = 0.5f

        /** Lower bound of the detection range in hertz. */
        const val DETECTION_FLOOR_HZ = 21f

        /** Upper bound of the detection range in hertz. */
        const val DETECTION_CEILING_HZ = 4_000f

        /** Frequency below the supported detection floor in hertz. */
        const val BELOW_RANGE_HZ = 15f

        /** Frequency above the supported detection ceiling in hertz. */
        const val ABOVE_RANGE_HZ = 8_500f

        /** Maximum accepted relative error of the pitch estimate. */
        const val MAX_RELATIVE_ERROR = 0.001f

        /** Wider tolerance for the detection ceiling estimate. */
        const val CEILING_MAX_RELATIVE_ERROR = 0.004f

        /** Tolerance for the noise-perturbed and fallback estimates. */
        const val NOISY_MAX_RELATIVE_ERROR = 0.01f

        /** Tolerance for the decaying-tone estimate. */
        const val DECAYED_MAX_RELATIVE_ERROR = 0.006f

        /** Initial pitch glide of the attack model, `+30c`. */
        const val ATTACK_GLIDE = 0.0174f

        /** Settling time constant of the attack glide in seconds. */
        const val ATTACK_GLIDE_TAU_SECONDS = 0.03f

        /** Amplitude of the attack-glide test signal. */
        const val ATTACK_GLIDE_AMPLITUDE = 0.2f

        /** Accepted bias of the settled-window estimate in cents. */
        const val GLIDE_MAX_CENTS = 5f

        /** Legacy 100 ms window kept as the gliding reference point. */
        const val LEGACY_WINDOW_SIZE = 4410
    }
}
