package com.ymusicfree.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.ymusicfree.ui.theme.LocalGlassStyle

/** Форма стеклянных панелей по текущей настройке «Закругление углов». */
@Composable
fun glassShape(): RoundedCornerShape = RoundedCornerShape(LocalGlassStyle.current.corner)

/**
 * «Жидкое стекло» — панель с эффектом матового стекла поверх контента.
 *
 * Эффект собирается из нескольких слоёв (снизу вверх):
 *  1. Полупрозрачный слой — через него видно контент за панелью.
 *  2. Яркий блик по верхнему краю — имитация света, ломающегося на стекле.
 *  3. Ободковая кромка по краям панели — стеклянный край.
 *  4. Мягкое внутреннее свечение снизу — глубина и объём стекла.
 *
 * blur() НЕ применяется к содержимому панели — иначе размылись бы кнопки и текст.
 * Только фон панели остаётся прозрачным, поэтому сквозь него видно живой контент
 * под ней (обложки, волну, списки).
 *
 * Цвета подстраиваются под тему: в тёмной — светлое стекло на чёрном,
 * в светлой — затемняющая дымка с тёмными кромками на светлом фоне.
 */
@Composable
fun Modifier.glassSurface(
    shape: Shape = RoundedCornerShape(LocalGlassStyle.current.corner),
    tint: Color = MaterialTheme.colorScheme.onSurface,
    strength: Float = 1f,
): Modifier {
    val style = LocalGlassStyle.current
    val scheme = MaterialTheme.colorScheme
    if (!style.enabled) {
        return background(scheme.surfaceVariant, shape)
    }
    val isDark = scheme.background.luminance() < 0.5f
    // Насыщенность тонировки растёт линейно от слайдера «Прозрачность стёкла»
    // (2..35%). Сила панели влияет мягко, без обрезки на средних значениях —
    // поэтому весь диапазон слайдера заметно меняет вид стекла.
    val alpha = (style.alpha * (0.8f + 0.25f * strength)).coerceIn(0.01f, 0.85f)
    val edge = if (isDark) Color.White else scheme.onSurface
    val edgeStrong = if (isDark) 0.55f else 0.20f
    val edgeMid = if (isDark) 0.05f else 0.04f
    val edgeSoft = if (isDark) 0.10f else 0.08f
    val edgeFaint = if (isDark) 0.02f else 0.03f

    return clip(shape)
        // 1. Базовое стекло: полупрозрачный слой, сквозь который виден контент.
        .background(
            Brush.verticalGradient(
                listOf(
                    tint.copy(alpha = (alpha * 0.85f).coerceAtMost(0.9f)),
                    tint.copy(alpha = (alpha * 0.35f).coerceAtMost(0.9f)),
                    tint.copy(alpha = (alpha * 0.55f).coerceAtMost(0.9f)),
                ),
            ),
        )
        // 2. Блик по верхнему краю — свет, ломающийся на стекле.
        .border(
            width = 1.dp,
            brush = Brush.horizontalGradient(
                listOf(
                    edge.copy(alpha = edgeStrong),
                    edge.copy(alpha = edgeMid),
                    edge.copy(alpha = edgeStrong),
                ),
            ),
            shape = shape,
        )
        // 3. Обратный блик по нижнему краю — объём и толщина стекла.
        .border(
            width = 0.5.dp,
            brush = Brush.horizontalGradient(
                listOf(
                    edge.copy(alpha = edgeSoft),
                    edge.copy(alpha = edgeFaint),
                ),
            ),
            shape = shape,
        )
        // 4. Внутреннее свечение снизу — глубина стекла.
        .background(
            Brush.verticalGradient(
                listOf(
                    edge.copy(alpha = (alpha * 0.18f).coerceAtMost(0.5f)),
                    Color.Transparent,
                ),
            ),
        )
}

/** Стеклянная панель с содержимым. */
@Composable
fun GlassPanel(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(LocalGlassStyle.current.corner),
    tint: Color = MaterialTheme.colorScheme.onSurface,
    strength: Float = 1f,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier.glassSurface(shape = shape, tint = tint, strength = strength),
        content = content,
    )
}
