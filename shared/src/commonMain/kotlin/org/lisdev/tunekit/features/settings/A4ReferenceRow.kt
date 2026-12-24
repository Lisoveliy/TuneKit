package org.lisdev.tunekit.features.settings

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource
import org.lisdev.tunekit.core.music.Note
import org.lisdev.tunekit.core.music.NoteName
import org.lisdev.tunekit.core.settings.A4Reference
import org.lisdev.tunekit.ui.components.TuneKitSquareButton
import org.lisdev.tunekit.ui.notes.rememberNoteLabeler
import org.lisdev.tunekit.ui.theme.White
import tunekit.shared.generated.resources.Res
import tunekit.shared.generated.resources.ic_arrow_left
import tunekit.shared.generated.resources.ic_arrow_right
import tunekit.shared.generated.resources.ic_tuning_fork
import tunekit.shared.generated.resources.settings_a4_reference
import tunekit.shared.generated.resources.tuner_decrease
import tunekit.shared.generated.resources.tuner_increase
import tunekit.shared.generated.resources.unit_hz
import kotlin.math.roundToInt

/** Fixed width of the stepper value field, keeping the +/- buttons aligned. */
private val A4StepperValueWidth = 72.dp

/**
 * A4 reference calibration row of the general settings: a label with the
 * tuning fork icon, the current value in hertz and minus/plus step buttons.
 * The reference pitch is shared by the tuner, the spectrum analyzer and the
 * generator, so the row lives in the general section of the settings screen.
 *
 * @param a4Reference Current A4 reference pitch in hertz.
 * @param onStep Callback invoked with the A4 reference step: `+1` to
 * increase, `-1` to decrease.
 * @param modifier Modifier for the row root.
 */
@Composable
internal fun A4ReferenceRow(a4Reference: Float, onStep: (Int) -> Unit, modifier: Modifier = Modifier) {
    val noteLabels = rememberNoteLabeler()
    val a4Label = noteLabels.label(Note(NoteName.A, 4))
    val a4Description = stringResource(Res.string.settings_a4_reference)
    val decreaseLabel = stringResource(Res.string.tuner_decrease)
    val increaseLabel = stringResource(Res.string.tuner_increase)
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.semantics { contentDescription = a4Description },
        ) {
            Icon(
                imageVector = vectorResource(Res.drawable.ic_tuning_fork),
                contentDescription = null,
                tint = White,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = a4Label,
                color = White,
                style = MaterialTheme.typography.titleSmall,
            )
        }
        Spacer(Modifier.weight(1f))
        TuneKitSquareButton(
            icon = vectorResource(Res.drawable.ic_arrow_left),
            description = decreaseLabel,
            enabled = a4Reference > A4Reference.MIN_HZ,
            onClick = { onStep(-1) },
        )
        Text(
            text = "${a4Reference.roundToInt()} " + stringResource(Res.string.unit_hz),
            color = White,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(A4StepperValueWidth),
        )
        TuneKitSquareButton(
            icon = vectorResource(Res.drawable.ic_arrow_right),
            description = increaseLabel,
            enabled = a4Reference < A4Reference.MAX_HZ,
            onClick = { onStep(1) },
        )
    }
}
