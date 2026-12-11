package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R

val CairoFontFamily = FontFamily(
    Font(R.font.cairo, FontWeight.Normal),
    Font(R.font.cairo, FontWeight.Medium),
    Font(R.font.cairo, FontWeight.SemiBold),
    Font(R.font.cairo, FontWeight.Bold)
)

val JetBrainsMonoFontFamily = FontFamily(
    Font(R.font.jetbrains_mono, FontWeight.Normal),
    Font(R.font.jetbrains_mono, FontWeight.Medium),
    Font(R.font.jetbrains_mono, FontWeight.Bold)
)

@Immutable
data class ExtendedColors(
    val signal: Color,
    val onSignal: Color,
    val success: Color,
    val logBackground: Color,
    val logText: Color,
    val subtleOutline: Color,
    val mutedText: Color,
    val activeTint: Color
)

private val LightExtendedColors = ExtendedColors(
    signal = Color(0xFFF0B429),
    onSignal = Color(0xFF231A00),
    success = Color(0xFF1F7A4D),
    logBackground = Color(0xFF12201B),
    logText = Color(0xFFCFE3D6),
    subtleOutline = Color(0xFFC3CFC5),
    mutedText = Color(0xFF5B6B62),
    activeTint = Color(0x140E4A43)
)

private val DarkExtendedColors = ExtendedColors(
    signal = Color(0xFFF0B429),
    onSignal = Color(0xFF231A00),
    success = Color(0xFF5FD39B),
    logBackground = Color(0xFF0B1511),
    logText = Color(0xFFBCD6C6),
    subtleOutline = Color(0xFF2C4036),
    mutedText = Color(0xFF92A69A),
    activeTint = Color(0x1A3FB59F)
)

val LocalExtendedColors = staticCompositionLocalOf { LightExtendedColors }

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF0E4A43),
    onPrimary = Color(0xFFF2F7F3),
    primaryContainer = Color(0xFFD5E8E2),
    onPrimaryContainer = Color(0xFF092F2A),
    secondary = Color(0xFFF0B429),
    onSecondary = Color(0xFF231A00),
    secondaryContainer = Color(0xFFFFECC2),
    onSecondaryContainer = Color(0xFF2A1F00),
    background = Color(0xFFE8EDE6),
    onBackground = Color(0xFF17261F),
    surface = Color(0xFFF6F8F4),
    onSurface = Color(0xFF17261F),
    surfaceVariant = Color(0xFFE3EAE3),
    onSurfaceVariant = Color(0xFF5B6B62),
    outline = Color(0xFFC3CFC5),
    error = Color(0xFFA4262C),
    onError = Color(0xFFFFFFFF)
)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF3FB59F),
    onPrimary = Color(0xFF0B1A15),
    primaryContainer = Color(0xFF194B40),
    onPrimaryContainer = Color(0xFFCBECE3),
    secondary = Color(0xFFF0B429),
    onSecondary = Color(0xFF231A00),
    secondaryContainer = Color(0xFF4F3B00),
    onSecondaryContainer = Color(0xFFFFE5A3),
    background = Color(0xFF101A16),
    onBackground = Color(0xFFE3EDE6),
    surface = Color(0xFF17251F),
    onSurface = Color(0xFFE3EDE6),
    surfaceVariant = Color(0xFF20322A),
    onSurfaceVariant = Color(0xFF92A69A),
    outline = Color(0xFF2C4036),
    error = Color(0xFFFF8A8F),
    onError = Color(0xFF42080B)
)

private val AppTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = CairoFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        lineHeight = 34.sp
    ),
    titleLarge = TextStyle(
        fontFamily = CairoFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 28.sp
    ),
    titleMedium = TextStyle(
        fontFamily = CairoFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        lineHeight = 24.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = CairoFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 23.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = CairoFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 21.sp
    ),
    bodySmall = TextStyle(
        fontFamily = CairoFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 18.sp
    ),
    labelLarge = TextStyle(
        fontFamily = CairoFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelMedium = TextStyle(
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )
)

private val AppShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp)
)

@Composable
fun ApkPatcherTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val extendedColors = if (darkTheme) DarkExtendedColors else LightExtendedColors

    CompositionLocalProvider(LocalExtendedColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            shapes = AppShapes,
            content = content
        )
    }
}
