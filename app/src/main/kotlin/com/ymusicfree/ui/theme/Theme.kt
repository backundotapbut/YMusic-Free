package com.ymusicfree.ui.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

/** Тёмная палитра: настоящий чёрный + жёлтый акцент Яндекс.Музыки. */
val YandexYellow = Color(0xFFFFDB4D)
val YandexYellowDark = Color(0xFFF2C33D)
val Accent = Color(0xFFFFC900)
val VioletAccent = Color(0xFF9E8CFF)

/** Фоны: от абсолютного чёрного до едва заметных слоёв. */
val Surface1 = Color(0xFF000000)
val Surface2 = Color(0xFF070709)
val Surface3 = Color(0xFF101014)
val Surface4 = Color(0xFF17171D)

val GlassSurface = Color(0x1AFFFFFF)
val TextPrimary = Color(0xFFFFFFFF)
val TextSecondary = Color(0xB3FFFFFF)
val TextTertiary = Color(0x80FFFFFF)
val ErrorRed = Color(0xFFFF5C5C)

/** Стиль «liquid glass», настраиваемый в приложении. */
data class GlassStyle(
    val enabled: Boolean = true,
    val alpha: Float = 0.10f,
    val corner: Dp = 18.dp,
)

val LocalGlassStyle = staticCompositionLocalOf { GlassStyle() }

private val DarkScheme = darkColorScheme(
    primary = YandexYellow,
    onPrimary = Color(0xFF141414),
    primaryContainer = Surface4,
    onPrimaryContainer = YandexYellow,
    secondary = VioletAccent,
    onSecondary = Color(0xFF141414),
    secondaryContainer = Surface4,
    onSecondaryContainer = VioletAccent,
    background = Surface1,
    onBackground = TextPrimary,
    surface = Surface2,
    onSurface = TextPrimary,
    surfaceVariant = Surface3,
    onSurfaceVariant = TextSecondary,
    outline = Color(0xFF2A2A32),
    outlineVariant = Color(0xFF1A1A20),
    error = ErrorRed,
    onError = Color.Black,
)

private val LightScheme = lightColorScheme(
    primary = YandexYellowDark,
    onPrimary = Color.White,
    background = Color(0xFFF5F5F7),
    surface = Color.White,
    onSurface = Color(0xFF1A1A1A),
)

@Composable
fun YMusicFreeTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkScheme else LightScheme
    val view = LocalContext.current

    SideEffect {
        (view as? Activity)?.window?.let { window ->
            window.statusBarColor = android.graphics.Color.BLACK
            window.navigationBarColor = android.graphics.Color.BLACK
            WindowCompat.getInsetsController(window, window.decorView)
                .isAppearanceLightStatusBars = !darkTheme
            WindowCompat.getInsetsController(window, window.decorView)
                .isAppearanceLightNavigationBars = !darkTheme
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}

val AppTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontSize = 28.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.4).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontSize = 24.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.3).sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontSize = 20.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontSize = 15.sp,
        fontWeight = FontWeight.Medium,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontSize = 15.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontSize = 13.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.1.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.2.sp,
    ),
)

val AppShapes = Shapes(
    extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
    small = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
    large = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
    extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(32.dp),
)
