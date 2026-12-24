package org.lisdev.tunekit.core.music

import org.lisdev.tunekit.core.dsp.PITCH_MAX_FREQUENCY_HZ
import org.lisdev.tunekit.core.dsp.PITCH_MIN_FREQUENCY_HZ
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt

/** Absolute semitone offset of the reference note `A4` counted from `C0`. */
const val A4_SEMITONE = 57

/**
 * Frequencies accepted for explicit-frequency tuning notes, in hertz,
 * inclusive. Matches the detection range of the tuner pitch detectors
 * ([PITCH_MIN_FREQUENCY_HZ]..[PITCH_MAX_FREQUENCY_HZ]): a note outside of
 * it can never be measured by the tuner, so the editor and the persistence
 * codec share this single range with the engine instead of defining their
 * own copies.
 */
val TUNING_NOTE_FREQUENCY_RANGE_HZ: ClosedFloatingPointRange<Float> =
    PITCH_MIN_FREQUENCY_HZ..PITCH_MAX_FREQUENCY_HZ

/**
 * Frequency of a note in the equal temperament tuned by the given A4
 * reference pitch.
 *
 * @param note Musical note to convert.
 * @param a4Hz Reference pitch of `A4` in hertz, e.g. `415f..466f`.
 * @return Frequency of the note in hertz.
 */
fun noteFrequency(note: Note, a4Hz: Float): Float {
    val semitoneDistance = note.semitone - A4_SEMITONE
    return a4Hz * 2f.pow(semitoneDistance / SEMITONES_PER_OCTAVE.toFloat())
}

/**
 * Note at the given absolute semitone position counted from `C0`.
 *
 * @param semitone Absolute semitone offset; negative values map to octaves
 * below zero using floored division.
 * @return Note represented in scientific pitch notation.
 */
fun noteFromSemitone(semitone: Int): Note {
    val offset = ((semitone % SEMITONES_PER_OCTAVE) + SEMITONES_PER_OCTAVE) % SEMITONES_PER_OCTAVE
    val octave = (semitone - offset) / SEMITONES_PER_OCTAVE
    return Note(NoteName.fromOffset(offset), octave)
}

/**
 * Deviation of a measured frequency from a reference frequency in cents
 * (1/100 of a semitone). Signed: positive when the measured frequency is
 * above the reference.
 *
 * @param measuredHz Measured frequency in hertz.
 * @param referenceHz Reference frequency in hertz.
 * @return Signed deviation in cents.
 */
fun centsBetween(measuredHz: Float, referenceHz: Float): Float = 1200f * log2(measuredHz / referenceHz)

/**
 * Result of matching a measured frequency against a musical target.
 *
 * @property note Musical note of the target; `null` when the target is
 * defined by an explicit frequency (see [TuningNote.ByFrequency]).
 * @property frequency Target frequency in hertz.
 * @property centsOffset Signed deviation of the measured frequency from
 * [frequency] in cents.
 */
data class PitchTarget(
    val note: Note?,
    val frequency: Float,
    val centsOffset: Float,
)

/**
 * Finds the nearest chromatic pitch for the measured frequency: the nearest
 * equal-temperament note tuned by [a4Hz].
 *
 * @param frequencyHz Measured frequency in hertz.
 * @param a4Hz Reference pitch of `A4` in hertz.
 * @return Target note with its frequency and the cents offset.
 */
fun nearestChromatically(frequencyHz: Float, a4Hz: Float): PitchTarget {
    require(frequencyHz.isFinite() && frequencyHz > 0f) {
        "frequencyHz must be finite and positive: $frequencyHz"
    }
    require(a4Hz.isFinite() && a4Hz > 0f) {
        "a4Hz must be finite and positive: $a4Hz"
    }
    val position = A4_SEMITONE + SEMITONES_PER_OCTAVE.toFloat() * log2(frequencyHz / a4Hz)
    val note = noteFromSemitone(position.roundToInt())
    val targetHz = noteFrequency(note, a4Hz)
    return PitchTarget(note, targetHz, centsBetween(frequencyHz, targetHz))
}

/**
 * Finds the index of the entry of [tuning] closest to the measured
 * frequency: note-based entries are evaluated at [noteFrequency] for the
 * given A4 reference, entries with an explicit frequency match at that very
 * frequency, and the closest entry is the one with the smallest absolute
 * cents deviation. Entries whose cents deviation is non-finite are skipped.
 *
 * This is the single source of truth for the tuning target selection; the
 * public [nearestInTuning] target and the UI note index wrap it so both
 * always agree, including on ties (the first entry wins).
 *
 * @param frequencyHz Measured frequency in hertz.
 * @param a4Hz Reference pitch of `A4` in hertz.
 * @param tuning Tuning whose notes are matched.
 * @return Index of the closest entry within `tuning.notes`, or `null` when
 * the tuning contains no notes or no entry has a finite deviation.
 */
fun nearestIndexInTuning(frequencyHz: Float, a4Hz: Float, tuning: Tuning): Int? {
    var closestIndex: Int? = null
    var closestCents = 0f
    for ((index, entry) in tuning.notes.withIndex()) {
        val cents = centsBetween(frequencyHz, tuningNoteTargetFrequency(entry, a4Hz))
        if (!cents.isFinite()) continue
        if (closestIndex == null || abs(cents) < abs(closestCents)) {
            closestIndex = index
            closestCents = cents
        }
    }
    return closestIndex
}

/**
 * Finds the note of [tuning] closest to the measured frequency. Tuning
 * notes given by an explicit frequency are matched directly and are
 * unaffected by [a4Hz].
 *
 * @param frequencyHz Measured frequency in hertz.
 * @param a4Hz Reference pitch of `A4` in hertz.
 * @param tuning Tuning whose notes are matched.
 * @return Target with [PitchTarget.note] set to `null` when the closest
 * tuning note is defined by an explicit frequency; `null` when the tuning
 * contains no notes or no entry with a finite deviation.
 */
fun nearestInTuning(frequencyHz: Float, a4Hz: Float, tuning: Tuning): PitchTarget? {
    val index = nearestIndexInTuning(frequencyHz, a4Hz, tuning) ?: return null
    val entry = tuning.notes[index]
    val targetHz = tuningNoteTargetFrequency(entry, a4Hz)
    return PitchTarget(
        note = (entry as? TuningNote.ByNote)?.note,
        frequency = targetHz,
        centsOffset = centsBetween(frequencyHz, targetHz),
    )
}

/** Frequency of a single tuning entry for the given A4 reference. */
private fun tuningNoteTargetFrequency(entry: TuningNote, a4Hz: Float): Float = when (entry) {
    is TuningNote.ByNote -> noteFrequency(entry.note, a4Hz)
    is TuningNote.ByFrequency -> entry.frequency
}
