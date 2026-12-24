package org.lisdev.tunekit.features.tuner

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf
import org.lisdev.tunekit.core.audio.MicrophonePermissionStatus
import org.lisdev.tunekit.core.music.Note
import org.lisdev.tunekit.core.music.NoteName
import org.lisdev.tunekit.core.music.Tuning
import org.lisdev.tunekit.core.music.TuningNote
import org.lisdev.tunekit.core.settings.TunerSettings
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark

/** Measurement status of the tuner matching the states from the specification. */
enum class TunerStatus {
    /** No signal or the signal is below the level. */
    Silence,

    /** Signal is being measured; the marker follows the current pitch. */
    Tracking,

    /** The measured pitch is inside the hit threshold. */
    InTune,
}

/**
 * Retention policy of the marker trail in [TunerMeasurementState].
 *
 * The trail is owned by the measurement pipeline rather than the Compose
 * screen: the ViewModel appends a point per accepted pitch frame and prunes
 * the expired ones, so the UI only draws the history it receives.
 */
internal object TunerTrail {

    /**
     * Maximum number of trail points kept in memory: about 2.3 s of frames
     * at the ~43 Hz frame rate, well above [MAX_AGE] but far below the draw
     * budget of a full trail per frame.
     */
    const val MAX_POINTS = 100

    /** Maximum age of a trail point before it is dropped from the list. */
    val MAX_AGE = 1.5.seconds
}

/**
 * A single historical sample of the marker position used to draw the fading
 * trail.
 *
 * Points store the actual cents deviation at the moment of the sample, not
 * the snapped marker position: while [TunerStatus.InTune] the on-screen
 * marker snaps to the scale center, whereas the trail keeps its true pitch
 * position on the scale.
 *
 * @property cents Deviation in cents at the moment of the sample.
 * @property inTune Whether the sample was taken while inside the hit
 * threshold.
 * @property mark Monotonic timestamp of the sample.
 */
@Immutable
data class TunerTrailPoint(
    val cents: Float,
    val inTune: Boolean,
    val mark: TimeMark,
)

/**
 * Draft state of the tuning editor overlay.
 *
 * Marked [Immutable] so the Compose compiler treats it as stable: the draft
 * holds a `List<TuningNote>`, which would otherwise be inferred as unstable
 * and disable skipping of the editor overlay.
 *
 * @property visible Whether the editor overlay is shown.
 * @property tuningId Identifier of the tuning being edited; `null` when a
 * new tuning is being created.
 * @property name Current value of the tuning name field.
 * @property notes Current list of tuning notes of the draft.
 */
@Immutable
data class TuningEditorState(
    val visible: Boolean = false,
    val tuningId: String? = null,
    val name: String = "",
    val notes: List<TuningNote> = emptyList(),
)

/**
 * Immutable UI state of the tuner screen exposed by [TunerViewModel].
 *
 * Holds the slowly changing part of the screen: settings, tunings and the
 * overlay draft states. The fast-changing measurement values live in a
 * separate [TunerMeasurementState] flow so that the audio pipeline updates
 * (~43 Hz) never invalidate the settings part of the composition.
 *
 * Marked [Immutable] so the Compose compiler treats the class as stable at
 * compile time: its `List<Tuning>` and the nested [TuningEditorState]
 * `List<TuningNote>` would otherwise keep the state runtime-stable at best
 * and cost an identity check on every settings recomposition.
 *
 * @property settings Persistent tuner settings.
 * @property tunings Available tunings: presets followed by custom ones.
 * @property tuningPickerVisible Whether the tuning list overlay is shown.
 * @property editor Draft state of the tuning editor overlay.
 * @property microphonePermission State of the microphone permission
 * reported by the platform; gates the capture pipeline and drives the
 * permission pop-up.
 */
@Immutable
data class TunerUiState(
    val settings: TunerSettings = TunerSettings(),
    val tunings: List<Tuning> = Tuning.presets(),
    val tuningPickerVisible: Boolean = false,
    val editor: TuningEditorState = TuningEditorState(),
    val microphonePermission: MicrophonePermissionStatus = MicrophonePermissionStatus.NotRequested,
) {

    /** Tuning currently selected in [settings], resolved from [tunings]. */
    val selectedTuning: Tuning?
        get() = tunings.firstOrNull { it.id == settings.selectedTuningId }
}

/**
 * Fast-changing measurement part of the tuner state, updated on every
 * pitch frame of the measurement engine (~43 Hz) through a dedicated flow.
 *
 * @property centsOffset Current deviation from the target in cents.
 * @property currentFrequency Currently measured frequency in hertz.
 * @property targetNote Target musical note, e.g. `A4`; `null` when the
 * target is defined by an explicit frequency in the tuning. Kept as a
 * [Note] so the UI formats it with the current note naming convention.
 * @property targetFrequency Reference frequency of the target in hertz.
 * @property status Current measurement status.
 * @property tuningNoteIndex Index of the current target within the notes
 * of the selected tuning; `null` when the target is not resolved against
 * a tuning (chromatic mode, no tuning selected) or no tuning entry
 * matches. Keeps the value of the last measurement while silent.
 * @property trail Recent marker positions retained for the fading trail.
 * Points keep their actual cents deviation even while the marker snaps to
 * the center inside the threshold (see [TunerTrailPoint]).
 * @property inTuneLatched Whether the green In-Tune highlight stays lit
 * after the signal disappeared: set when the last measured pitch was
 * In-Tune and cleared as soon as a new pitch frame leaves the threshold.
 */
@Immutable
data class TunerMeasurementState(
    val centsOffset: Float = 0f,
    val currentFrequency: Float = 440f,
    val targetNote: Note? = Note(NoteName.A, 4),
    val targetFrequency: Float = 440f,
    val status: TunerStatus = TunerStatus.Silence,
    val tuningNoteIndex: Int? = null,
    val trail: PersistentList<TunerTrailPoint> = persistentListOf(),
    val inTuneLatched: Boolean = false,
) {

    /**
     * Whether the scale and marker should be rendered green: either the
     * current status is [TunerStatus.InTune] or the latched highlight keeps
     * the last In-Tune reading visible after the sound stopped.
     */
    val isInTuneLit: Boolean
        get() = status == TunerStatus.InTune || (status == TunerStatus.Silence && inTuneLatched)

    /**
     * Slow-changing slice of this measurement: everything a composable needs
     * to render the target rather than the live pitch. See [TunerTargetState].
     */
    val target: TunerTargetState
        get() = TunerTargetState(
            status = status,
            targetNote = targetNote,
            targetFrequency = targetFrequency,
            tuningNoteIndex = tuningNoteIndex,
            inTuneLatched = inTuneLatched,
        )
}

/**
 * Slow-changing target slice of [TunerMeasurementState]: what the tuner
 * measures against instead of how far the current pitch is from it.
 *
 * `centsOffset` and `currentFrequency` change on nearly every audio frame,
 * while the target changes rarely (a new note, a new status or a different
 * tuning entry). Composables that render only the target — the target
 * values block and the tuner settings panel — receive this slice instead of
 * the full measurement, so they skip the ~43 Hz updates and recompose only
 * when the target itself changes.
 *
 * @property status Current measurement status.
 * @property targetNote Target musical note, e.g. `A4`; `null` when the
 * target is defined by an explicit frequency in the tuning. Formatted by
 * the UI with the current note naming convention.
 * @property targetFrequency Reference frequency of the target in hertz.
 * @property tuningNoteIndex Index of the current target within the notes
 * of the selected tuning; `null` outside the automatic mode or when no
 * tuning entry matches.
 * @property inTuneLatched Whether the last In-Tune highlight survives the
 * loss of the signal (see [TunerMeasurementState.inTuneLatched]).
 */
@Immutable
data class TunerTargetState(
    val status: TunerStatus = TunerStatus.Silence,
    val targetNote: Note? = Note(NoteName.A, 4),
    val targetFrequency: Float = 440f,
    val tuningNoteIndex: Int? = null,
    val inTuneLatched: Boolean = false,
) {

    /** Whether the target block should be rendered green. */
    val isInTuneLit: Boolean
        get() = status == TunerStatus.InTune || (status == TunerStatus.Silence && inTuneLatched)
}
