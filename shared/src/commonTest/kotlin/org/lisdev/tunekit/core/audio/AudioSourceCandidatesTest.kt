package org.lisdev.tunekit.core.audio

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Tests for [audioSourceCandidates]: the automatic fallback order, explicit
 * preferences tried first and unsupported `UNPROCESSED` fallback.
 */
class AudioSourceCandidatesTest {

    @Test
    fun autoKeepsStereoAndMonoFallbackOrders() {
        assertEquals(
            listOf(
                AudioSourcePreference.Unprocessed,
                AudioSourcePreference.Mic,
                AudioSourcePreference.VoiceRecognition,
            ),
            audioSourceCandidates(
                preferred = AudioSourcePreference.Auto,
                unprocessedSupported = true,
                stereo = true,
            ),
        )
        assertEquals(
            listOf(AudioSourcePreference.Mic, AudioSourcePreference.VoiceRecognition),
            audioSourceCandidates(
                preferred = AudioSourcePreference.Auto,
                unprocessedSupported = false,
                stereo = true,
            ),
        )
        assertEquals(
            listOf(
                AudioSourcePreference.Unprocessed,
                AudioSourcePreference.VoiceRecognition,
                AudioSourcePreference.Mic,
            ),
            audioSourceCandidates(
                preferred = AudioSourcePreference.Auto,
                unprocessedSupported = true,
                stereo = false,
            ),
        )
    }

    @Test
    fun explicitPreferenceIsTriedFirstThenAutomaticFallback() {
        assertEquals(
            listOf(
                AudioSourcePreference.VoiceRecognition,
                AudioSourcePreference.Unprocessed,
                AudioSourcePreference.Mic,
            ),
            audioSourceCandidates(
                preferred = AudioSourcePreference.VoiceRecognition,
                unprocessedSupported = true,
                stereo = true,
            ),
        )
        assertEquals(
            listOf(
                AudioSourcePreference.Mic,
                AudioSourcePreference.VoiceRecognition,
            ),
            audioSourceCandidates(
                preferred = AudioSourcePreference.Mic,
                unprocessedSupported = false,
                stereo = false,
            ),
        )
        assertEquals(
            listOf(
                AudioSourcePreference.Unprocessed,
                AudioSourcePreference.Mic,
                AudioSourcePreference.VoiceRecognition,
            ),
            audioSourceCandidates(
                preferred = AudioSourcePreference.Unprocessed,
                unprocessedSupported = true,
                stereo = true,
            ),
        )
    }

    @Test
    fun unsupportedUnprocessedFallsBackToAutomaticOrder() {
        assertEquals(
            listOf(AudioSourcePreference.VoiceRecognition, AudioSourcePreference.Mic),
            audioSourceCandidates(
                preferred = AudioSourcePreference.Unprocessed,
                unprocessedSupported = false,
                stereo = false,
            ),
        )
    }
}
