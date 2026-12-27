package org.lisdev.tunekit.ui.components

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.lisdev.tunekit.ui.theme.Gray
import org.lisdev.tunekit.ui.theme.White

/** Corner radius shared by every framed button of the application. */
private val TuneKitButtonShape = RoundedCornerShape(4.dp)

/** Width of the outline shared by every framed button (matches the sound switch). */
private val TuneKitButtonBorderWidth = 2.dp

/** Size of square step/icon buttons. */
private val TuneKitSquareButtonSize = 40.dp

/** Interval of the repeated click while a square button is held. */
internal const val STEP_REPEAT_INTERVAL_MS = 200L

/**
 * Applies the shared framed-button surface matching the sound switch: the
 * switch track fill ([containerColor]) with its outline ([borderColor]).
 *
 * @param containerColor Plate fill color.
 * @param borderColor Outline color.
 */
private fun Modifier.framedButtonSurface(containerColor: Color, borderColor: Color): Modifier = clip(TuneKitButtonShape)
    .background(containerColor)
    .border(
        width = TuneKitButtonBorderWidth,
        color = borderColor,
        shape = TuneKitButtonShape,
    )

/**
 * Resolves the switch-matched fill and outline colors for a framed button:
 * the same `surfaceContainerHighest` track and `outline` border as the sound
 * switch toggle, dimming the outline when disabled.
 */
@Composable
private fun framedButtonColors(enabled: Boolean): Pair<Color, Color> {
    val outline = MaterialTheme.colorScheme.outline
    return MaterialTheme.colorScheme.surfaceContainerHighest to
        if (enabled) outline else outline.copy(alpha = 0.5f)
}

/**
 * Square 40 dp framed button used for arrow steppers and octave controls.
 * When [repeatOnHold] is set, holding the button fires [onClick] immediately
 * and then again every [STEP_REPEAT_INTERVAL_MS] until the finger is lifted.
 *
 * @param icon Vector icon drawn inside the button.
 * @param onClick Callback invoked on press.
 * @param modifier Modifier for the button root.
 * @param enabled Whether the button reacts to presses.
 * @param description Accessibility description of the action; optional for
 * purely decorative icons.
 * @param repeatOnHold Whether holding the button repeats [onClick].
 */
@Composable
fun TuneKitSquareButton(
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    description: String? = null,
    repeatOnHold: Boolean = false,
) {
    val contentColor = if (enabled) White else Gray.copy(alpha = 0.5f)
    val (containerColor, borderColor) = framedButtonColors(enabled)
    val interactionSource = remember { MutableInteractionSource() }
    val indication = LocalIndication.current
    val feedbackModifier = if (repeatOnHold) {
        Modifier
            .semantics {
                if (description != null) {
                    contentDescription = description
                }
                role = Role.Button
                if (enabled) {
                    onClick {
                        onClick()
                        true
                    }
                } else {
                    disabled()
                }
            }
            .indication(interactionSource = interactionSource, indication = indication)
            .pointerInput(enabled, onClick, interactionSource) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = { offset ->
                        val press = PressInteraction.Press(offset)
                        interactionSource.emit(press)
                        onClick()
                        var released = false
                        try {
                            coroutineScope {
                                val release = async { tryAwaitRelease() }
                                while (!release.isCompleted) {
                                    delay(STEP_REPEAT_INTERVAL_MS)
                                    if (release.isCompleted) break
                                    onClick()
                                }
                                released = release.await()
                            }
                        } finally {
                            val completion = if (released) {
                                PressInteraction.Release(press)
                            } else {
                                PressInteraction.Cancel(press)
                            }
                            withContext(NonCancellable) {
                                interactionSource.emit(completion)
                            }
                        }
                    },
                )
            }
    } else {
        val described = if (description != null) {
            Modifier.semantics { contentDescription = description }
        } else {
            Modifier
        }
        described.clickable(
            enabled = enabled,
            role = Role.Button,
            onClick = onClick,
        )
    }
    Box(
        modifier = modifier
            .size(TuneKitSquareButtonSize)
            .framedButtonSurface(containerColor, borderColor)
            .then(feedbackModifier),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(22.dp),
        )
    }
}

/**
 * Wide framed text button sharing the same plate, corner radius and gray
 * outline as [TuneKitSquareButton]. Used for full-width actions such as
 * Play/Stop and Reset.
 *
 * @param label Localized button label.
 * @param onClick Callback invoked on tap.
 * @param modifier Modifier for the button root.
 * @param enabled Whether the button reacts to taps.
 * @param contentColor Color of the label; defaults to white or dimmed gray
 * when disabled.
 * @param contentPadding Padding inside the plate.
 */
@Composable
fun TuneKitButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentColor: Color = if (enabled) White else Gray.copy(alpha = 0.5f),
    contentPadding: PaddingValues = PaddingValues(vertical = 14.dp),
) {
    val (containerColor, borderColor) = framedButtonColors(enabled)
    Box(
        modifier = modifier
            .framedButtonSurface(containerColor, borderColor)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(contentPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = contentColor,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
    }
}
