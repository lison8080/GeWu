package com.niimprint.b2pro.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

@Immutable
data class IosColors(
    val groupedBackground: Color,
    val cardBackground: Color,
    val secondaryFill: Color,
    val tertiaryFill: Color,
    val separator: Color,
    val primaryText: Color,
    val secondaryText: Color,
    val tertiaryText: Color,
    val blue: Color,
    val green: Color,
    val orange: Color,
    val red: Color,
    val purple: Color,
    val teal: Color,
    val indigo: Color,
    val navBarBackground: Color,
    val tabBarBackground: Color,
    val canvasMat: Color,
    val isDark: Boolean
)

val LightIosColors = IosColors(
    groupedBackground = Color(0xFFF2F2F7),
    cardBackground = Color(0xFFFFFFFF),
    secondaryFill = Color(0xFFE9E9EE),
    tertiaryFill = Color(0xFFF5F5F9),
    separator = Color(0xFFD1D1D6),
    primaryText = Color(0xFF000000),
    secondaryText = Color(0xFF6C6C70),
    tertiaryText = Color(0xFF8E8E93),
    blue = Color(0xFF007AFF),
    green = Color(0xFF34C759),
    orange = Color(0xFFFF9500),
    red = Color(0xFFFF3B30),
    purple = Color(0xFFAF52DE),
    teal = Color(0xFF32ADE6),
    indigo = Color(0xFF5856D6),
    navBarBackground = Color(0xF5F9F9FB),
    tabBarBackground = Color(0xF5F9F9FB),
    canvasMat = Color(0xFFE5E5EA),
    isDark = false
)

val DarkIosColors = IosColors(
    groupedBackground = Color(0xFF000000),
    cardBackground = Color(0xFF1C1C1E),
    secondaryFill = Color(0xFF2C2C2E),
    tertiaryFill = Color(0xFF242426),
    separator = Color(0xFF38383A),
    primaryText = Color(0xFFFFFFFF),
    secondaryText = Color(0xFF98989F),
    tertiaryText = Color(0xFF636366),
    blue = Color(0xFF0A84FF),
    green = Color(0xFF30D158),
    orange = Color(0xFFFF9F0A),
    red = Color(0xFFFF453A),
    purple = Color(0xFFBF5AF2),
    teal = Color(0xFF64D2FF),
    indigo = Color(0xFF5E5CE6),
    navBarBackground = Color(0xF2121214),
    tabBarBackground = Color(0xF2121214),
    canvasMat = Color(0xFF141416),
    isDark = true
)

val LocalIosColors = staticCompositionLocalOf { LightIosColors }

object IosTheme {
    val colors: IosColors
        @Composable get() = LocalIosColors.current
}

private val IosTypography = Typography(
    headlineLarge = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
    headlineMedium = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
    titleLarge = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Normal),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 10.5.sp, fontWeight = FontWeight.Medium)
)

@Composable
fun NiimIosTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val iosColors = if (darkTheme) DarkIosColors else LightIosColors
    val m3Scheme = if (darkTheme) {
        darkColorScheme(
            primary = iosColors.blue,
            secondary = iosColors.green,
            error = iosColors.red,
            background = iosColors.groupedBackground,
            surface = iosColors.cardBackground,
            onPrimary = Color.White,
            onBackground = iosColors.primaryText,
            onSurface = iosColors.primaryText
        )
    } else {
        lightColorScheme(
            primary = iosColors.blue,
            secondary = iosColors.green,
            error = iosColors.red,
            background = iosColors.groupedBackground,
            surface = iosColors.cardBackground,
            onPrimary = Color.White,
            onBackground = iosColors.primaryText,
            onSurface = iosColors.primaryText
        )
    }

    CompositionLocalProvider(LocalIosColors provides iosColors) {
        MaterialTheme(
            colorScheme = m3Scheme,
            typography = IosTypography,
            content = content
        )
    }
}
