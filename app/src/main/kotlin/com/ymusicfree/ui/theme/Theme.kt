package com.ymusicfree.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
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

/**
 * Фоны тёмной темы: от абсолютного чёрного до едва заметных слоёв.
 * Все оттенки строго нейтральные (R=G=B), без синевы — иначе на чёрном
 * фоне панели и диалоги выглядели тёмно-синими.
 */
val Surface1 = Color(0xFF000000)
val Surface2 = Color(0xFF0A0A0A)
val Surface3 = Color(0xFF121212)
val Surface4 = Color(0xFF1C1C1C)

private val DarkTextPrimary = Color(0xFFFFFFFF)
private val DarkTextSecondary = Color(0xB3FFFFFF)

/** Текст, привязанный к текущей теме: белый в тёмной, тёмный в светлой. */
val TextPrimary: Color
    @Composable get() = MaterialTheme.colorScheme.onBackground

val TextSecondary: Color
    @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant

val TextTertiary: Color
    @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)

val GlassSurface = Color(0x1AFFFFFF)
val ErrorRed = Color(0xFFFF5C5C)

/** Стиль «liquid glass», настраиваемый в приложении. */
data class GlassStyle(
    val enabled: Boolean = true,
    val alpha: Float = 0.02f,
    val corner: Dp = 18.dp,
)

val LocalGlassStyle = staticCompositionLocalOf { GlassStyle() }

/** Режим «Снижение движения»: отключает переходы, появление и бесконечные анимации. */
val LocalReduceMotion = staticCompositionLocalOf { false }

/** Тёмные ли сейчас иконки системных баров (false — тёмные на светлом фоне). */
private val LocalSystemBarsDark = staticCompositionLocalOf { true }

private val DarkScheme = darkColorScheme(
    primary = YandexYellow,
    onPrimary = Color(0xFF141414),
    primaryContainer = Surface4,
    onPrimaryContainer = YandexYellow,
    secondary = YandexYellow,
    onSecondary = Color(0xFF141414),
    secondaryContainer = Surface4,
    onSecondaryContainer = YandexYellow,
    tertiary = YandexYellow,
    onTertiary = Color(0xFF141414),
    background = Surface1,
    onBackground = DarkTextPrimary,
    surface = Surface2,
    onSurface = DarkTextPrimary,
    surfaceVariant = Surface3,
    onSurfaceVariant = DarkTextSecondary,
    surfaceTint = YandexYellow,
    inverseSurface = Color(0xFFEDEDED),
    inverseOnSurface = Color(0xFF1B1B1B),
    inversePrimary = Color(0xFF8A5B00),
    error = ErrorRed,
    onError = Color.Black,
    errorContainer = Color(0xFF5C1A1A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF2E2E2E),
    outlineVariant = Color(0xFF1F1F1F),
    scrim = Color.Black,
    surfaceBright = Surface4,
    surfaceDim = Surface1,
    surfaceContainerLowest = Surface1,
    surfaceContainerLow = Surface2,
    surfaceContainer = Surface2,
    surfaceContainerHigh = Surface3,
    surfaceContainerHighest = Surface4,
)

private val LightScheme = lightColorScheme(
    // В светлой теме акцент остаётся жёлтым, как в Яндекс.Музыке:
    // тёмный текст/иконки поверх жёлтого читаются, а сам жёлтый не темнеет.
    primary = YandexYellow,
    onPrimary = Color(0xFF1B1B1B),
    primaryContainer = Color(0xFFFFF0B8),
    onPrimaryContainer = Color(0xFF2E1F00),
    secondary = YandexYellowDark,
    onSecondary = Color(0xFF1B1B1B),
    secondaryContainer = Color(0xFFFFF0B8),
    onSecondaryContainer = Color(0xFF2E1F00),
    tertiary = YandexYellowDark,
    onTertiary = Color.White,
    background = Color(0xFFF5F5F7),
    onBackground = Color(0xFF1B1B1F),
    surface = Color.White,
    onSurface = Color(0xFF1B1B1F),
    surfaceVariant = Color(0xFFEDEDF2),
    onSurfaceVariant = Color(0xFF55555F),
    surfaceTint = YandexYellow,
    inverseSurface = Color(0xFF2F3033),
    inverseOnSurface = Color(0xFFF1F0F4),
    inversePrimary = YandexYellow,
    error = Color(0xFFB3261E),
    onError = Color.White,
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    outline = Color(0xFFC5C5CE),
    outlineVariant = Color(0xFFDCDCE3),
    scrim = Color.Black,
    surfaceBright = Color.White,
    surfaceDim = Color(0xFFDEDEE4),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFAFAFC),
    surfaceContainer = Color(0xFFF2F2F5),
    surfaceContainerHigh = Color(0xFFECECF0),
    surfaceContainerHighest = Color(0xFFE6E6EA),
)

@Composable
fun YMusicFreeTheme(
    darkTheme: Boolean = true,
    /** Цвет иконок системных баров; по умолчанию совпадает с темой. */
    darkSystemBars: Boolean = darkTheme,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkScheme else LightScheme
    val view = LocalContext.current

    // Прозрачные системные бары + рисование под ними: контент уходит под
    // статус-бар и навигацию, поэтому над/под интерфейсом нет цветных «рамок».
    DisposableEffect(view, darkSystemBars) {
        applySystemBars(view, darkSystemBars)
        onDispose { }
    }

    CompositionLocalProvider(
        LocalSystemBarsDark provides darkSystemBars,
        // Базовый цвет текста и иконок для всего UI. Без Surface/Scaffold
        // Material-компоненты берут LocalContentColor, а его значение по
        // умолчанию — чёрный, из-за чего текст оставался чёрным в тёмной теме.
        LocalContentColor provides colorScheme.onBackground,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}

/**
 * Принудительно тёмная палитра для контента поверх тёмного фона
 * (полноэкранный плеер и экран текста лежат на размытой обложке).
 * Также переключает иконки системных баров на светлые и восстанавливает
 * их при закрытии.
 */
@Composable
fun ForceDarkTheme(content: @Composable () -> Unit) {
    val view = LocalContext.current
    val outerDarkSystemBars = LocalSystemBarsDark.current
    DisposableEffect(view, outerDarkSystemBars) {
        applySystemBars(view, darkBars = true)
        onDispose { applySystemBars(view, outerDarkSystemBars) }
    }
    CompositionLocalProvider(
        LocalSystemBarsDark provides true,
        LocalContentColor provides DarkScheme.onBackground,
    ) {
        MaterialTheme(
            colorScheme = DarkScheme,
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}

private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}

private fun applySystemBars(context: Context, darkBars: Boolean) {
    val window = context.findActivity()?.window ?: return
    window.statusBarColor = android.graphics.Color.TRANSPARENT
    window.navigationBarColor = android.graphics.Color.TRANSPARENT
    WindowCompat.setDecorFitsSystemWindows(window, false)
    if (Build.VERSION.SDK_INT >= 29) {
        window.isStatusBarContrastEnforced = false
        window.isNavigationBarContrastEnforced = false
    }
    val controller = WindowCompat.getInsetsController(window, window.decorView)
    controller.isAppearanceLightStatusBars = !darkBars
    controller.isAppearanceLightNavigationBars = !darkBars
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
