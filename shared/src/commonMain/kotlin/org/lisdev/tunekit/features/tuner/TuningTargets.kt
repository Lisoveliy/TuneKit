package org.lisdev.tunekit.features.tuner

import org.lisdev.tunekit.core.music.Tuning
import org.lisdev.tunekit.core.music.TuningNote
import org.lisdev.tunekit.core.music.centsBetween
import org.lisdev.tunekit.core.music.nearestInTuning
import org.lisdev.tunekit.core.music.noteFrequency
import kotlin.math.abs

/**
 * Finds the index of the tuning note closest to the measured frequency,
 * mirroring the arithmetic of [nearestInTuning]: note-based entries are
 * evaluated at [noteFrequency] for the given A4 reference, entries with an
 * explicit frequency match at that very frequency, and the closest entry
 * is the one with the smallest absolute cents deviation (ties keep the
 * first entry). The function exists to expose the position of the current
 * target to the UI without coupling it to the result type of
 * [nearestInTuning].
 *
 * @param frequencyHz Measured frequency in hertz.
 * @param a4Hz Reference pitch of `A4` in hertz.
 * @param tuning Tuning whose notes are matched.
 * @return Index of the closest entry within `tuning.notes`, or `null` when
 * the tuning contains no notes.
 */
internal fun tuningNoteIndexOf(frequencyHz: Float, a4Hz: Float, tuning: Tuning): Int? {
    var closestIndex: Int? = null
    var closestCents = 0f
    for ((index, entry) in tuning.notes.withIndex()) {
        val targetHz = when (entry) {
            is TuningNote.ByNote -> noteFrequency(entry.note, a4Hz)
            is TuningNote.ByFrequency -> entry.frequency
        }
        val cents = centsBetween(frequencyHz, targetHz)
        if (closestIndex == null || abs(cents) < abs(closestCents)) {
            closestIndex = index
            closestCents = cents
        }
    }
    return closestIndex
}
