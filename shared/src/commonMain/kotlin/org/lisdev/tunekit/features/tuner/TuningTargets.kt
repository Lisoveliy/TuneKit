package org.lisdev.tunekit.features.tuner

import org.lisdev.tunekit.core.music.Tuning
import org.lisdev.tunekit.core.music.nearestIndexInTuning

/**
 * Finds the index of the tuning note closest to the measured frequency by
 * delegating to [nearestIndexInTuning], the single source of truth for the
 * tuning target selection. Exposing the index here keeps the UI decoupled
 * from the result type of `nearestInTuning` while guaranteeing the same
 * tie-breaking (the first entry wins).
 *
 * @param frequencyHz Measured frequency in hertz.
 * @param a4Hz Reference pitch of `A4` in hertz.
 * @param tuning Tuning whose notes are matched.
 * @return Index of the closest entry within `tuning.notes`, or `null` when
 * the tuning contains no notes or no entry has a finite deviation.
 */
internal fun tuningNoteIndexOf(frequencyHz: Float, a4Hz: Float, tuning: Tuning): Int? =
    nearestIndexInTuning(frequencyHz, a4Hz, tuning)
