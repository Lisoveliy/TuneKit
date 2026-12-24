package org.lisdev.tunekit.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.Font
import tunekit.shared.generated.resources.FiraCode_Bold
import tunekit.shared.generated.resources.FiraCode_Medium
import tunekit.shared.generated.resources.FiraCode_Regular
import tunekit.shared.generated.resources.Res

/**
 * Creates and remembers the Fira Code [FontFamily] bundled with the app
 * (OFL license). Font resources are loaded through the Compose resource
 * system, so this function must be called from a composable context.
 *
 * @return Application-wide font family with normal, medium and bold weights.
 */
@Composable
fun rememberFiraCodeFontFamily(): FontFamily {
    val regular = Font(Res.font.FiraCode_Regular, FontWeight.Normal)
    val medium = Font(Res.font.FiraCode_Medium, FontWeight.Medium)
    val bold = Font(Res.font.FiraCode_Bold, FontWeight.Bold)
    return remember(regular, medium, bold) { FontFamily(regular, medium, bold) }
}

/**
 * Material 3 typography with Fira Code applied to every text style.
 * Must be called from a composable context because fonts are resources.
 *
 * @return Typography instance remembered for the current font family.
 */
@Composable
fun rememberTuneKitTypography(): Typography {
    val fontFamily = rememberFiraCodeFontFamily()
    return remember(fontFamily) {
        Typography(
            displayLarge = TextStyle(
                fontFamily = fontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 44.sp,
                letterSpacing = 0.sp,
            ),
            displayMedium = TextStyle(
                fontFamily = fontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 32.sp,
                letterSpacing = 0.sp,
            ),
            headlineSmall = TextStyle(
                fontFamily = fontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 22.sp,
                letterSpacing = 0.sp,
            ),
            titleMedium = TextStyle(
                fontFamily = fontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 16.sp,
                letterSpacing = 0.sp,
            ),
            titleSmall = TextStyle(
                fontFamily = fontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 14.sp,
                letterSpacing = 0.sp,
            ),
            bodyMedium = TextStyle(
                fontFamily = fontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 14.sp,
                letterSpacing = 0.sp,
            ),
            bodySmall = TextStyle(
                fontFamily = fontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 12.sp,
                letterSpacing = 0.sp,
            ),
            labelMedium = TextStyle(
                fontFamily = fontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 12.sp,
                letterSpacing = 0.sp,
            ),
            labelSmall = TextStyle(
                fontFamily = fontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 10.sp,
                letterSpacing = 0.sp,
            ),
        )
    }
}
