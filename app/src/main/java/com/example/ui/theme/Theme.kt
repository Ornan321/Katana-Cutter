package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import com.example.core.models.AppFontStyle

@Immutable
data class KatanaExtendedColors(
    val isDark: Boolean,
    val bgDeepest: Color,
    val glassSurface: Color,
    val cardSurface: Color,
    val neonPurple: Color,
    val neonCyan: Color,
    val indigoAccent: Color,
    val borderGlow: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
    val mutedText: Color,
    val logConsoleBg: Color
)

private val DarkExtended = KatanaExtendedColors(
    isDark = true,
    bgDeepest = DarkBgDeepest,
    glassSurface = DarkSurfaceGlass,
    cardSurface = DarkSurfaceCard,
    neonPurple = DarkNeonPurple,
    neonCyan = DarkElectricCyan,
    indigoAccent = DarkIndigoAccent,
    borderGlow = DarkBorderPurple,
    success = KatanaSuccess,
    warning = KatanaWarning,
    danger = KatanaError,
    mutedText = DarkTextMuted,
    logConsoleBg = Color(0x99000000)
)

private val LightExtended = KatanaExtendedColors(
    isDark = false,
    bgDeepest = LightBgBase,
    glassSurface = LightSurfaceGlass,
    cardSurface = LightSurfaceCard,
    neonPurple = LightRoyalPurple,
    neonCyan = LightDeepCyan,
    indigoAccent = LightIndigoAccent,
    borderGlow = LightBorderPurple,
    success = KatanaSuccess,
    warning = KatanaWarning,
    danger = KatanaError,
    mutedText = LightTextMuted,
    logConsoleBg = Color(0xE6F1F5F9)
)

val LocalKatanaColors = staticCompositionLocalOf { DarkExtended }

private val DarkColorScheme = darkColorScheme(
    primary = DarkNeonPurple,
    onPrimary = Color.White,
    primaryContainer = DarkPurpleDeep,
    onPrimaryContainer = DarkPurpleSoft,
    secondary = DarkElectricCyan,
    onSecondary = DarkBgDeepest,
    secondaryContainer = Color(0x3300F0FF),
    onSecondaryContainer = DarkCyanAccent,
    tertiary = DarkIndigoAccent,
    onTertiary = Color.White,
    background = DarkBgDeepest,
    onBackground = DarkTextPrimary,
    surface = DarkSurfaceCard,
    onSurface = DarkTextPrimary,
    surfaceVariant = DarkSurfaceElevated,
    onSurfaceVariant = DarkTextMuted,
    outline = DarkBorderPurple,
    error = KatanaError,
    onError = Color.White
)

private val LightColorScheme = lightColorScheme(
    primary = LightRoyalPurple,
    onPrimary = Color.White,
    primaryContainer = LightPurpleSoft,
    onPrimaryContainer = LightRoyalPurple,
    secondary = LightDeepCyan,
    onSecondary = Color.White,
    secondaryContainer = Color(0x260369A1),
    onSecondaryContainer = LightDeepCyan,
    tertiary = LightIndigoAccent,
    onTertiary = Color.White,
    background = LightBgBase,
    onBackground = LightTextPrimary,
    surface = LightSurfaceCard,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceMuted,
    onSurfaceVariant = LightTextMuted,
    outline = LightBorderPurple,
    error = KatanaError,
    onError = Color.White
)

private val KatanaShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun KatanaCutterTheme(
    darkTheme: Boolean = true,
    fontStyle: AppFontStyle = AppFontStyle.OTAKU_MODERN,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val extendedColors = if (darkTheme) DarkExtended else LightExtended
    val typography = buildKatanaTypography(fontStyle)

    CompositionLocalProvider(LocalKatanaColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            shapes = KatanaShapes,
            content = content
        )
    }
}
