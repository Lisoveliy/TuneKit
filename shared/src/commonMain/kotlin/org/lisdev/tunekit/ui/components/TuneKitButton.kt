package org.lisdev.tunekit.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import org.lisdev.tunekit.ui.theme.DarkGray
import org.lisdev.tunekit.ui.theme.Gray
import org.lisdev.tunekit.ui.theme.White

/** Corner radius shared by every framed button of the application. */
private val TuneKitButtonShape = RoundedCornerShape(4.dp)

/** Width of the gray outline shared by every framed button (matches the sound switch). */
private val TuneKitButtonBorderWidth = 2.dp

/** Size of square step/icon buttons. */
private val TuneKitSquareButtonSize = 40.dp

/** Interval of the repeated click while a square button is held. */
internal const val STEP_REPEAT_INTERVAL_MS = 200L

/**
 * Applies the shared framed-button surface: dark gray plate with a gray
 * outline matching the sound switch.
 *
 * @param enabled Whether the button is active; disabled buttons dim the
 * outline.
 */
private fun Modifier.framedButtonSurface(enabled: Boolean): Modifier =
    clip(TuneKitButtonShape)
        .background(DarkGray)
        .border(
            width = TuneKitButtonBorderWidth,
            color = if (enabled) Gray else DarkGray,
            shape = TuneKitButtonShape,
        )

/**
 * Square 40 dp framed button used for +/- steppers, arrow controls and
 * octave controls. Content is either a vector [icon] or a text [symbol].
 * When [repeatOnHold] is set, holding the button fires [onClick] immediately
 * and then again every [STEP_REPEAT_INTERVAL_MS] until the finger is lifted.
 *
 * @param onClick Callback invoked on press.
 * @param modifier Modifier for the button root.
 * @param enabled Whether the button reacts to presses.
 * @param description Accessibility description of the action; optional for
 * purely decorative symbols.
 * @param symbol Text symbol drawn inside the button, e.g. `+` or `−`.
 * @param icon Optional vector icon drawn inside the button.
 * @param repeatOnHold Whether holding the button repeats [onClick].
 */
@Composable
fun TuneKitSquareButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    description: String? = null,
    symbol: String? = null,
    icon: ImageVector? = null,
    repeatOnHold: Boolean = false,
) {
    val contentColor = if (enabled) White else Gray.copy(alpha = 0.5f)
    Box(
        modifier = modifier
            .size(TuneKitSquareButtonSize)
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
            .framedButtonSurface(enabled)
            .pointerInput(enabled, repeatOnHold, onClick) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = {
                        onClick()
                        if (repeatOnHold) {
                            coroutineScope {
                                val release = async { tryAwaitRelease() }
                                while (!release.isCompleted) {
                                    delay(STEP_REPEAT_INTERVAL_MS)
                                    if (release.isCompleted) break
                                    onClick()
                                }
                            }
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(22.dp),
            )
        } else {
            Text(
                text = symbol.orEmpty(),
                color = contentColor,
                style = MaterialTheme.typography.titleMedium,
            )
        }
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
    Box(
        modifier = modifier
            .framedButtonSurface(enabled)
            .semantics {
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
            .pointerInput(enabled, onClick) {
                if (!enabled) return@pointerInput
                detectTapGestures(onPress = { onClick() })
            }
            .padding(contentPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = contentColor,
            style = MaterialTheme.typography.titleMedium,
        )
    }
}
