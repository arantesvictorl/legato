package dev.legato.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Cobalto: ink, paper and one flat blue, after the Blue Note record sleeves. */
object LegatoColors {
    val Ink = Color(0xFF0D1017)
    val Paper = Color(0xFFF3F4F6)
    val Cobalt = Color(0xFF2447E0)
    val CobaltSoft = Color(0xFF7D99FF)
    val Pill = Color(0xFF0B0B0C)
}

/** Whether the enclosing [LegatoTheme] is the dark one. */
val LocalLegatoDark = staticCompositionLocalOf { false }

/** Cobalt on light backgrounds, its softer tone on dark ones, so it stays readable in both. */
@Composable
@ReadOnlyComposable
fun cobaltAdaptive(): Color = if (LocalLegatoDark.current) LegatoColors.CobaltSoft else LegatoColors.Cobalt

/** The "legato" wordmark: a medium serif italic, as in the Mac settings sidebar. */
val LegatoWordmarkStyle = TextStyle(
    fontFamily = FontFamily.Serif,
    fontStyle = FontStyle.Italic,
    fontWeight = FontWeight.Medium,
    fontSize = 26.sp,
    letterSpacing = 0.sp,
)

// Surfaces are ink or paper laid over the background at low alpha, flattened to opaque
// colors so cards read like the Mac's grouped settings sections on any parent.
private fun tint(over: Color, with: Color, alpha: Float): Color = with.copy(alpha = alpha).compositeOver(over)

private val ErrorLight = Color(0xFFC2362B)
private val ErrorDark = Color(0xFFFF8A80)

private val LightScheme: ColorScheme = run {
    val ink = LegatoColors.Ink
    val paper = LegatoColors.Paper
    lightColorScheme(
        primary = LegatoColors.Cobalt,
        onPrimary = Color.White,
        primaryContainer = tint(paper, LegatoColors.Cobalt, 0.14f),
        onPrimaryContainer = LegatoColors.Cobalt,
        inversePrimary = LegatoColors.CobaltSoft,
        secondary = LegatoColors.Cobalt,
        onSecondary = Color.White,
        secondaryContainer = tint(paper, ink, 0.09f),
        onSecondaryContainer = ink,
        tertiary = ink,
        onTertiary = paper,
        tertiaryContainer = tint(paper, ink, 0.09f),
        onTertiaryContainer = ink,
        background = paper,
        onBackground = ink,
        surface = paper,
        onSurface = ink,
        surfaceVariant = tint(paper, ink, 0.06f),
        onSurfaceVariant = tint(paper, ink, 0.62f),
        surfaceTint = Color.Transparent,
        inverseSurface = ink,
        inverseOnSurface = paper,
        error = ErrorLight,
        onError = Color.White,
        errorContainer = tint(paper, ErrorLight, 0.14f),
        onErrorContainer = ErrorLight,
        outline = tint(paper, ink, 0.32f),
        outlineVariant = tint(paper, ink, 0.12f),
        scrim = Color.Black,
        surfaceBright = Color.White,
        surfaceDim = tint(paper, ink, 0.08f),
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = tint(paper, Color.White, 0.6f),
        surfaceContainer = tint(paper, ink, 0.035f),
        surfaceContainerHigh = tint(paper, ink, 0.06f),
        surfaceContainerHighest = tint(paper, ink, 0.09f),
    )
}

private val DarkScheme: ColorScheme = run {
    val ink = LegatoColors.Ink
    val paper = LegatoColors.Paper
    darkColorScheme(
        primary = LegatoColors.CobaltSoft,
        onPrimary = ink,
        primaryContainer = tint(ink, LegatoColors.CobaltSoft, 0.2f),
        onPrimaryContainer = LegatoColors.CobaltSoft,
        inversePrimary = LegatoColors.Cobalt,
        secondary = LegatoColors.CobaltSoft,
        onSecondary = ink,
        secondaryContainer = tint(ink, paper, 0.12f),
        onSecondaryContainer = paper,
        tertiary = paper,
        onTertiary = ink,
        tertiaryContainer = tint(ink, paper, 0.12f),
        onTertiaryContainer = paper,
        background = ink,
        onBackground = paper,
        surface = ink,
        onSurface = paper,
        surfaceVariant = tint(ink, paper, 0.08f),
        onSurfaceVariant = tint(ink, paper, 0.62f),
        surfaceTint = Color.Transparent,
        inverseSurface = paper,
        inverseOnSurface = ink,
        error = ErrorDark,
        onError = ink,
        errorContainer = tint(ink, ErrorDark, 0.2f),
        onErrorContainer = ErrorDark,
        outline = tint(ink, paper, 0.34f),
        outlineVariant = tint(ink, paper, 0.13f),
        scrim = Color.Black,
        surfaceBright = tint(ink, paper, 0.14f),
        surfaceDim = ink,
        surfaceContainerLowest = tint(ink, Color.Black, 0.3f),
        surfaceContainerLow = tint(ink, paper, 0.035f),
        surfaceContainer = tint(ink, paper, 0.055f),
        surfaceContainerHigh = tint(ink, paper, 0.085f),
        surfaceContainerHighest = tint(ink, paper, 0.12f),
    )
}

// The system font throughout, at the Mac settings window's hierarchy (title2 semibold for
// a page title, title3 for a heading, callout for secondary text) moved up to phone sizes.
private val LegatoTypography: Typography = Typography().run {
    copy(
        headlineLarge = headlineLarge.copy(fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.SemiBold),
        headlineMedium = headlineMedium.copy(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold),
        headlineSmall = headlineSmall.copy(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold),
        titleLarge = titleLarge.copy(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.sp),
        titleSmall = titleSmall.copy(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.sp),
        bodyLarge = bodyLarge.copy(fontSize = 16.sp, lineHeight = 22.sp, letterSpacing = 0.sp),
        bodyMedium = bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.sp),
        bodySmall = bodySmall.copy(fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.sp),
        labelLarge = labelLarge.copy(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.sp),
        labelMedium = labelMedium.copy(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.sp),
        labelSmall = labelSmall.copy(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.sp),
    )
}

private val LegatoShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

/** The app theme. The palette is fixed: no dynamic color, so it looks the same on every phone. */
@Composable
fun LegatoTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLegatoDark provides dark) {
        MaterialTheme(
            colorScheme = if (dark) DarkScheme else LightScheme,
            typography = LegatoTypography,
            shapes = LegatoShapes,
            content = content,
        )
    }
}
