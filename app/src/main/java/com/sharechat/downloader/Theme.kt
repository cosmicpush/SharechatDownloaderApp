package com.sharechat.downloader

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/* ============================================================================
 * Design tokens ported from the "Sharechat Downloader — Design System".
 * Semantic aliases only (see tokens/colors.css). Consume DsTheme.colors, never
 * raw ramps, so dark theme flips automatically.
 * ========================================================================== */

@Immutable
data class DsColors(
    val brand: Color,
    val brandStrong: Color,
    val brandSoft: Color,
    val brandTint: Color,
    val accent: Color,
    // media hues
    val hueViolet: Color,
    val hueSky: Color,
    val hueAmber: Color,
    val hueRose: Color,
    val hueLime: Color,
    // text
    val textStrong: Color,
    val textBody: Color,
    val textMuted: Color,
    val textFaint: Color,
    val textOnBrand: Color,
    // surfaces
    val canvas: Color,
    val surface: Color,
    val surfaceTint: Color,
    val surfaceSunken: Color,
    // borders + states
    val border: Color,
    val borderStrong: Color,
    val success: Color,
    val successSoft: Color,
    val danger: Color,
    val dangerSoft: Color,
    val isDark: Boolean,
) {
    /** --grad-brand : the hero / primary-action gradient. */
    val gradBrand: Brush
        get() = Brush.linearGradient(
            0.0f to Color(0xFF10C9AE), 0.55f to Color(0xFF06B39B), 1.0f to Color(0xFF049783),
        )
}

private val LightColors = DsColors(
    brand = Color(0xFF06B39B), brandStrong = Color(0xFF049783),
    brandSoft = Color(0xFFC4F5EC), brandTint = Color(0xFFE6FBF7),
    accent = Color(0xFFFF7A59),
    hueViolet = Color(0xFF7C6CF5), hueSky = Color(0xFF3BA7F5), hueAmber = Color(0xFFFFB23E),
    hueRose = Color(0xFFFF6B9D), hueLime = Color(0xFF5CC26A),
    textStrong = Color(0xFF14201E), textBody = Color(0xFF3C4E49),
    textMuted = Color(0xFF7C8C87), textFaint = Color(0xFFA6B3AF), textOnBrand = Color(0xFFFFFFFF),
    canvas = Color(0xFFF4FAF7), surface = Color(0xFFFFFFFF),
    surfaceTint = Color(0xFFF0F6F4), surfaceSunken = Color(0xFFF7FBF9),
    border = Color(0xFFE4EDEA), borderStrong = Color(0xFFCBD6D2),
    success = Color(0xFF1FA971), successSoft = Color(0xFFDEF5E9),
    danger = Color(0xFFF5493D), dangerSoft = Color(0xFFFDE1DF),
    isDark = false,
)

private val DarkColors = DsColors(
    brand = Color(0xFF1FC7AE), brandStrong = Color(0xFF4FDCC5),
    brandSoft = Color(0xFF123832), brandTint = Color(0xFF0E2A26),
    accent = Color(0xFFFF9377),
    hueViolet = Color(0xFF7C6CF5), hueSky = Color(0xFF3BA7F5), hueAmber = Color(0xFFFFB23E),
    hueRose = Color(0xFFFF6B9D), hueLime = Color(0xFF5CC26A),
    textStrong = Color(0xFFEAF3F0), textBody = Color(0xFFBFCFCA),
    textMuted = Color(0xFF85958F), textFaint = Color(0xFF64736E), textOnBrand = Color(0xFF06231F),
    canvas = Color(0xFF0E1917), surface = Color(0xFF16211F),
    surfaceTint = Color(0xFF1E2B28), surfaceSunken = Color(0xFF101A18),
    border = Color(0xFF253430), borderStrong = Color(0xFF33443F),
    success = Color(0xFF34C588), successSoft = Color(0xFF102E24),
    danger = Color(0xFFFF6A5F), dangerSoft = Color(0xFF35201E),
    isDark = true,
)

val LocalDsColors = staticCompositionLocalOf { LightColors }

/* ---- Type families (bundled variable fonts) ------------------------------ */
val DisplayFont = FontFamily(
    Font(R.font.outfit, FontWeight.SemiBold),
    Font(R.font.outfit, FontWeight.Bold),
    Font(R.font.outfit, FontWeight.ExtraBold),
)
val BodyFont = FontFamily(
    Font(R.font.plus_jakarta_sans, FontWeight.Normal),
    Font(R.font.plus_jakarta_sans, FontWeight.Medium),
    Font(R.font.plus_jakarta_sans, FontWeight.SemiBold),
    Font(R.font.plus_jakarta_sans, FontWeight.Bold),
)
val MonoFont = FontFamily(Font(R.font.dm_mono, FontWeight.Normal))

private val DsTypography = Typography(
    // scale: 44/32/24/19/17/15/13/11, body default 15
    displayLarge = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.ExtraBold, fontSize = 44.sp, letterSpacing = (-0.02).sp),
    headlineLarge = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.Bold, fontSize = 32.sp),
    headlineMedium = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.Bold, fontSize = 24.sp),
    titleLarge = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.SemiBold, fontSize = 19.sp),
    bodyLarge = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 19.sp),
    labelSmall = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.SemiBold, fontSize = 11.sp),
)

object DsTheme {
    val colors: DsColors
        @Composable get() = LocalDsColors.current
}

@Composable
fun SharechatTheme(darkTheme: Boolean, content: @Composable () -> Unit) {
    val colors = if (darkTheme) DarkColors else LightColors
    val m3 = if (darkTheme)
        darkColorScheme(primary = colors.brand, background = colors.canvas, surface = colors.surface)
    else
        lightColorScheme(primary = colors.brand, background = colors.canvas, surface = colors.surface)

    CompositionLocalProvider(LocalDsColors provides colors) {
        MaterialTheme(colorScheme = m3, typography = DsTypography, content = content)
    }
}
