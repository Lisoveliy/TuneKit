package org.lisdev.tunekit.features.generator

import org.lisdev.tunekit.core.music.Note
import org.lisdev.tunekit.core.music.SEMITONES_PER_OCTAVE
import org.lisdev.tunekit.core.music.noteFromSemitone

/** Fraction of the keyboard height taken by the upper part of the black keys. */
internal const val BLACK_KEY_HEIGHT_FRACTION: Float = 0.62f

/**
 * Width of a black key relative to the width of a white key; wide enough to
 * fit the note frequency label on a phone-sized keyboard.
 */
internal const val BLACK_KEY_WIDTH_FRACTION: Float = 0.66f

/** Semitone offsets of the seven white keys inside one octave. */
internal val WHITE_KEY_SEMITONES: List<Int> = listOf(0, 2, 4, 5, 7, 9, 11)

/**
 * Geometry of a black key: it sits centered on the boundary after the given
 * white key index within an octave and has the given semitone offset.
 *
 * @property boundaryWhiteIndex White key index after which the black key sits.
 * @property semitoneOffset Semitone offset of the black key within the octave.
 */
internal data class BlackKeyPlacement(
    val boundaryWhiteIndex: Int,
    val semitoneOffset: Int,
)

/** Placements of the five black keys inside one octave. */
internal val BLACK_KEY_PLACEMENTS: List<BlackKeyPlacement> = listOf(
    BlackKeyPlacement(boundaryWhiteIndex = 1, semitoneOffset = 1),
    BlackKeyPlacement(boundaryWhiteIndex = 2, semitoneOffset = 3),
    BlackKeyPlacement(boundaryWhiteIndex = 4, semitoneOffset = 6),
    BlackKeyPlacement(boundaryWhiteIndex = 5, semitoneOffset = 8),
    BlackKeyPlacement(boundaryWhiteIndex = 6, semitoneOffset = 10),
)

/**
 * Resolves which note of the synthesizer keyboard is hit at the given
 * coordinates. Black keys win in the upper part of the keyboard, white keys
 * cover the full height; coordinates outside the keyboard resolve to `null`.
 *
 * @param x Horizontal touch position in pixels from the left edge.
 * @param y Vertical touch position in pixels from the top edge.
 * @param width Keyboard width in pixels.
 * @param height Keyboard height in pixels.
 * @param startOctave Scientific octave of the first key (`C`).
 * @param octaveCount Number of visible octaves.
 * @return Hit note, or `null` when the point is outside the keyboard.
 */
internal fun keyboardNoteAt(
    x: Float,
    y: Float,
    width: Float,
    height: Float,
    startOctave: Int,
    octaveCount: Int,
): Note? {
    if (width <= 0f || height <= 0f || octaveCount < 1) return null
    if (x < 0f || x > width || y < 0f || y > height) return null
    val whiteCount = WHITE_KEYS_PER_OCTAVE * octaveCount
    val whiteWidth = width / whiteCount
    val blackHeight = height * BLACK_KEY_HEIGHT_FRACTION
    if (y <= blackHeight) {
        for (octave in 0 until octaveCount) {
            val octaveBase = octave * WHITE_KEYS_PER_OCTAVE
            for (placement in BLACK_KEY_PLACEMENTS) {
                val centerX = (octaveBase + placement.boundaryWhiteIndex) * whiteWidth
                val halfWidth = whiteWidth * BLACK_KEY_WIDTH_FRACTION / 2f
                if (x >= centerX - halfWidth && x <= centerX + halfWidth) {
                    val semitone = (startOctave + octave) * SEMITONES_PER_OCTAVE + placement.semitoneOffset
                    return noteFromSemitone(semitone)
                }
            }
        }
    }
    val whiteIndex = (x / whiteWidth).toInt().coerceIn(0, whiteCount - 1)
    val octave = whiteIndex / WHITE_KEYS_PER_OCTAVE
    val withinOctave = whiteIndex % WHITE_KEYS_PER_OCTAVE
    val semitone = (startOctave + octave) * SEMITONES_PER_OCTAVE + WHITE_KEY_SEMITONES[withinOctave]
    return noteFromSemitone(semitone)
}

/**
 * Tracks the keys held by all active pointers of the synthesizer keyboard
 * with last-note priority: a newly pressed key becomes the sounding note
 * even when older fingers are still down, and releasing it falls back to the
 * most recently pressed key that is still held.
 */
internal class KeyboardTouchTracker {

    /** Held notes keyed by pointer, in press order (oldest first). */
    private val held = LinkedHashMap<Long, Note>()

    /** Note that should currently sound, or `null` when no key is held. */
    val currentNote: Note?
        get() = held.values.lastOrNull()

    /**
     * Registers a pointer going down on [note] (or outside the keyboard when
     * `null`), making it the newest held pointer.
     */
    fun press(pointerId: Long, note: Note?) {
        held.remove(pointerId)
        if (note != null) {
            held[pointerId] = note
        }
    }

    /**
     * Updates the key under an already tracked pointer (or adds it when a
     * pointer enters the keyboard); a `null` note removes the pointer from
     * the keyboard area. The press order of an existing pointer is kept.
     */
    fun move(pointerId: Long, note: Note?) {
        if (note == null) {
            held.remove(pointerId)
            return
        }
        held[pointerId] = note
    }

    /** Removes a released pointer from the held keys. */
    fun release(pointerId: Long) {
        held.remove(pointerId)
    }
}

/** Number of white keys in one octave. */
private const val WHITE_KEYS_PER_OCTAVE = 7
