package com.dirtywrap.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.dirtywrap.app.core.ThemeMode

// ── 品牌色板 ────────────────────────────────────────────
val Mint = Color(0xFF6EF2B2)
val MintDeep = Color(0xFF0B6B4C)
val Lime = Color(0xFFC6FF4D)
val Ink = Color(0xFF07100D)
val InkSurface = Color(0xFF0E1814)
val InkElevated = Color(0xFF15231D)
val InkOutline = Color(0xFF24382F)
val Amber = Color(0xFFFFC857)
val Coral = Color(0xFFFF7A7A)
val Sky = Color(0xFF7AB8FF)

@Immutable
data class DwStatusColors(
    val ok: Color,
    val warn: Color,
    val error: Color,
    val info: Color,
)

private val DarkStatusColors = DwStatusColors(
    ok = Mint,
    warn = Amber,
    error = Coral,
    info = Sky,
)

private val LightStatusColors = DwStatusColors(
    ok = MintDeep,
    warn = Color(0xFFB26A00),
    error = Color(0xFFBA1A1A),
    info = Color(0xFF1565C0),
)

val LocalStatusColors = staticCompositionLocalOf { DarkStatusColors }

private val DarkColors = darkColorScheme(
    primary = Mint,
    onPrimary = androidx.compose.ui.graphics.Color(0xFF02291B),
    primaryContainer = androidx.compose.ui.graphics.Color(0xFF0F3E2D),
    onPrimaryContainer = androidx.compose.ui.graphics.Color(0xFFB9F7DB),
    secondary = androidx.compose.ui.graphics.Color(0xFF9FC9B8),
    onSecondary = androidx.compose.ui.graphics.Color(0xFF08251B),
    secondaryContainer = androidx.compose.ui.graphics.Color(0xFF1B3229),
    onSecondaryContainer = androidx.compose.ui.graphics.Color(0xFFD2EBDD),
    tertiary = Lime,
    onTertiary = androidx.compose.ui.graphics.Color(0xFF1B2E00),
    tertiaryContainer = androidx.compose.ui.graphics.Color(0xFF33461B),
    onTertiaryContainer = androidx.compose.ui.graphics.Color(0xFFE2FFB0),
    background = Ink,
    onBackground = androidx.compose.ui.graphics.Color(0xFFE7F2EC),
    surface = InkSurface,
    onSurface = androidx.compose.ui.graphics.Color(0xFFE7F2EC),
    surfaceVariant = InkElevated,
    onSurfaceVariant = androidx.compose.ui.graphics.Color(0xFFA3B8AE),
    surfaceContainerLowest = androidx.compose.ui.graphics.Color(0xFF060D0A),
    surfaceContainerLow = androidx.compose.ui.graphics.Color(0xFF0B1511),
    surfaceContainer = InkSurface,
    surfaceContainerHigh = InkElevated,
    surfaceContainerHighest = androidx.compose.ui.graphics.Color(0xFF1C2E26),
    outline = androidx.compose.ui.graphics.Color(0xFF3A5045),
    outlineVariant = InkOutline,
    error = Coral,
    onError = androidx.compose.ui.graphics.Color(0xFF3A0A0A),
    errorContainer = androidx.compose.ui.graphics.Color(0xFF4A1A1A),
    onErrorContainer = androidx.compose.ui.graphics.Color(0xFFFFDAD6),
    inverseSurface = androidx.compose.ui.graphics.Color(0xFFE7F2EC),
    inverseOnSurface = androidx.compose.ui.graphics.Color(0xFF10201A),
    inversePrimary = MintDeep,
    scrim = androidx.compose.ui.graphics.Color(0xFF000000),
)

private val LightColors = lightColorScheme(
    primary = MintDeep,
    onPrimary = androidx.compose.ui.graphics.Color.White,
    primaryContainer = androidx.compose.ui.graphics.Color(0xFFD3F6E5),
    onPrimaryContainer = androidx.compose.ui.graphics.Color(0xFF00301F),
    secondary = androidx.compose.ui.graphics.Color(0xFF4E6459),
    onSecondary = androidx.compose.ui.graphics.Color.White,
    secondaryContainer = androidx.compose.ui.graphics.Color(0xFFD6E9DD),
    onSecondaryContainer = androidx.compose.ui.graphics.Color(0xFF0C1F16),
    tertiary = androidx.compose.ui.graphics.Color(0xFF4C6500),
    onTertiary = androidx.compose.ui.graphics.Color.White,
    tertiaryContainer = androidx.compose.ui.graphics.Color(0xFFD8F58C),
    onTertiaryContainer = androidx.compose.ui.graphics.Color(0xFF131F00),
    background = androidx.compose.ui.graphics.Color(0xFFF3F7F4),
    onBackground = androidx.compose.ui.graphics.Color(0xFF111C17),
    surface = androidx.compose.ui.graphics.Color(0xFFFBFDFB),
    onSurface = androidx.compose.ui.graphics.Color(0xFF111C17),
    surfaceVariant = androidx.compose.ui.graphics.Color(0xFFE4ECE7),
    onSurfaceVariant = androidx.compose.ui.graphics.Color(0xFF4A5A51),
    surfaceContainerLowest = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
    surfaceContainerLow = androidx.compose.ui.graphics.Color(0xFFF5F9F6),
    surfaceContainer = androidx.compose.ui.graphics.Color(0xFFEEF4F0),
    surfaceContainerHigh = androidx.compose.ui.graphics.Color(0xFFE8EFEA),
    surfaceContainerHighest = androidx.compose.ui.graphics.Color(0xFFE1E9E4),
    outline = androidx.compose.ui.graphics.Color(0xFF7A8D82),
    outlineVariant = androidx.compose.ui.graphics.Color(0xFFCDD9D2),
    error = androidx.compose.ui.graphics.Color(0xFFBA1A1A),
    onError = androidx.compose.ui.graphics.Color.White,
    errorContainer = androidx.compose.ui.graphics.Color(0xFFFFDAD6),
    onErrorContainer = androidx.compose.ui.graphics.Color(0xFF410002),
    inverseSurface = androidx.compose.ui.graphics.Color(0xFF0E1814),
    inverseOnSurface = androidx.compose.ui.graphics.Color(0xFFE7F2EC),
    inversePrimary = Mint,
    scrim = androidx.compose.ui.graphics.Color(0xFF000000),
)

val DwTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        letterSpacing = (-0.5).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.4).sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 19.sp,
        lineHeight = 25.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 19.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontSize = 15.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontSize = 12.sp,
        lineHeight = 17.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.1.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 15.sp,
        letterSpacing = 0.3.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 10.5.sp,
        lineHeight = 13.sp,
        letterSpacing = 0.6.sp,
    ),
)

val MonoFamily = FontFamily.Monospace

@Composable
fun DirtyWrapTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val context = LocalContext.current
    val colors = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> DarkColors
        else -> LightColors
    }
    val statusColors = if (dark) DarkStatusColors else LightStatusColors
    CompositionLocalProvider(LocalStatusColors provides statusColors) {
        MaterialTheme(colorScheme = colors, typography = DwTypography, content = content)
    }
}
