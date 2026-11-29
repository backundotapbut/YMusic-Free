package com.ymusicfree.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.ymusicfree.ui.theme.LocalGlassStyle

/**
 * «Жидкое стекло» — панель с эффектом матового стекла поверх контента.
 *
 * Эффект собирается из нескольких слоёв (снизу вверх):
 *  1. Полупрозрачный тёмный слой — через него видно контент за панелью.
 *  2. Яркий блик по верхнему краю — имитация света, ломающегося на стекле.
 *  3. Светлая ободковая кромка по краям панели — стеклянный край.
 *  4. Мягкое внутреннее свечение снизу — глубина и объём стекла.
 *
 * blur() НЕ применяется к содержимому панели — иначе размылись бы кнопки и текст.
 * Только фон панели остаётся прозрачным, поэтому сквозь него видно живой контент
 * под ней (обложки, волну, списки).
 */
@Composable
fun Modifier.glassSurface(
    shape: Shape = RoundedCornerShape(LocalGlassStyle.current.corner),
    tint: Color = Color.White,
    strength: Float = 1f,
): Modifier {
    val style = LocalGlassStyle.current
    if (!style.enabled) {
        return background(Color(0xFF000000), shape)
    }
    val alpha = (style.alpha * strength).coerceIn(0.02f, 0.55f)

    return clip(shape)
        // 1. Базовое стекло: полупрозрачный слой, сквозь который виден контент.
        .background(
            Brush.verticalGradient(
                listOf(
                    tint.copy(alpha = alpha * 0.55f),
                    tint.copy(alpha = alpha * 0.20f),
                    tint.copy(alpha = alpha * 0.35f),
                ),
            ),
        )
        // 2. Блик по верхнему краю — свет, ломающийся на стекле.
        .border(
            width = 1.dp,
            brush = Brush.horizontalGradient(
                listOf(
                    Color.White.copy(alpha = 0.55f),
                    Color.White.copy(alpha = 0.05f),
                    Color.White.copy(alpha = 0.55f),
                ),
            ),
            shape = shape,
        )
        // 3. Обратный блик по нижнему краю — объём и толщина стекла.
        .border(
            width = 0.5.dp,
            brush = Brush.horizontalGradient(
                listOf(
                    Color.White.copy(alpha = 0.10f),
                    Color.White.copy(alpha = 0.02f),
                ),
            ),
            shape = shape,
        )
        // 4. Внутреннее свечение снизу — глубина стекла.
        .background(
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = alpha * 0.10f),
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
    tint: Color = Color.White,
    strength: Float = 1f,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier.glassSurface(shape = shape, tint = tint, strength = strength),
        content = content,
    )
}
