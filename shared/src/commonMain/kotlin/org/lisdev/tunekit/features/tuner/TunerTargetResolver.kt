package org.lisdev.tunekit.features.tuner

import org.lisdev.tunekit.core.music.PitchTarget
import org.lisdev.tunekit.core.music.Tuning
import org.lisdev.tunekit.core.music.nearestChromatically
import org.lisdev.tunekit.core.music.nearestInTuning
import org.lisdev.tunekit.core.settings.TunerMode
import org.lisdev.tunekit.core.settings.TunerSettings

/**
 * Target of one measured pitch frame together with its status.
 *
 * @property target Resolved target note or explicit frequency.
 * @property tuningNoteIndex Index of the target within the selected tuning;
 * `null` outside the automatic mode, without a tuning or when the tuning
 * has no notes.
 * @property status Status derived from the hit threshold.
 */
internal data class ResolvedTunerTarget(
    val target: PitchTarget,
    val tuningNoteIndex: Int?,
    val status: TunerStatus,
)

/**
 * Resolves a measured frequency against the active mode.
 *
 * In [TunerMode.Chromatic] the nearest equal-temperament note is used. In
 * [TunerMode.AutoByTuning] the nearest note of [tuning] wins; without a
 * selected tuning or with an empty tuning the resolver falls back to the
 * chromatic target. The tuning index is resolved from the same snapshot as
 * the target, so it always points at the entry the target came from.
 *
 * @param frequencyHz Measured frequency in hertz.
 * @param settings Current tuner settings.
 * @param tuning Selected tuning, or `null` when none is available.
 * @return Target, tuning index and measurement status.
 */
internal fun resolveTunerTarget(
    frequencyHz: Float,
    settings: TunerSettings,
    tuning: Tuning?,
): ResolvedTunerTarget {
    val tuningTarget = if (settings.mode == TunerMode.AutoByTuning) {
        tuning?.let { nearestInTuning(frequencyHz, settings.a4Reference, it) }
    } else {
        null
    }
    val target = tuningTarget ?: nearestChromatically(frequencyHz, settings.a4Reference)
    val tuningNoteIndex = if (tuningTarget != null && tuning != null) {
        tuningNoteIndexOf(frequencyHz, settings.a4Reference, tuning)
    } else {
        null
    }
    val status = if (settings.isInTune(target.centsOffset)) {
        TunerStatus.InTune
    } else {
        TunerStatus.Tracking
    }
    return ResolvedTunerTarget(
        target = target,
        tuningNoteIndex = tuningNoteIndex,
        status = status,
    )
}
