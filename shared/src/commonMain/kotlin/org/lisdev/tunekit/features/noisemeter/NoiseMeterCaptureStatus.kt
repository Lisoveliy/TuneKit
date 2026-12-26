package org.lisdev.tunekit.features.noisemeter

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-wide status of the last capture source used by the sound level
 * meter or its calibration screen.
 *
 * Only the generic `MIC` source is considered processed: `UNPROCESSED` and
 * `VOICE_RECOGNITION` are clean sources (Android CDD requires
 * `VOICE_RECOGNITION` to disable AGC and noise suppression by default). The
 * flag is shared so the global settings screen can show the warning next to
 * the calibration block after the user leaves the meter or calibration
 * overlay; it is not persisted across app restarts.
 */
internal object NoiseMeterCaptureStatus {

    private val _processedSource = MutableStateFlow(false)

    /** Whether the last capture chunk came from the processed `MIC` source. */
    val processedSource: StateFlow<Boolean> = _processedSource.asStateFlow()

    /**
     * Updates the processed-source status.
     *
     * @param processed Whether the active source is the processed `MIC` one.
     * @return `true` when the value changed.
     */
    fun update(processed: Boolean): Boolean {
        if (_processedSource.value == processed) return false
        _processedSource.value = processed
        return true
    }
}
