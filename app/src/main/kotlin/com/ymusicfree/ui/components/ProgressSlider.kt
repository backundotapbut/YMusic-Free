package com.ymusicfree.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Компактный слайдер прогресса.
 *
 * Собственная реализация вместо Material Slider нужна по двум причинам:
 *  - перемотка должна работать и на паузе (локальное состояние драга не
 *    перебивается обновлением позиции плеера);
 *  - нужен тонкий «музыкальный» вид: 3-пиксельная дорожка, маленький кружок,
 *    заливка акцентным цветом темы.
 *
 * Цвета дорожки и ползунка берутся из темы, чтобы слайдер был виден и в
 * тёмной, и в светлой теме.
 */
@Composable
fun ProgressSlider(
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accent: Color? = null,
    showThumb: Boolean = true,
    height: Dp = 28.dp,
    trackThickness: Dp = 4.dp,
    onDragStarted: (() -> Unit)? = null,
    onDragEnded: (() -> Unit)? = null,
    onSeekPreview: ((Long) -> Unit)? = null,
) {
    val safeDuration = durationMs.coerceAtLeast(1L)
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val progress = if (dragging) {
        dragFraction
    } else {
        (positionMs.toFloat() / safeDuration).coerceIn(0f, 1f)
    }
    val resolvedAccent = accent ?: MaterialTheme.colorScheme.primary
    val trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
    val thumbHaloColor = Color.Black.copy(alpha = 0.35f)
    val thumbColor = MaterialTheme.colorScheme.onSurface

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .pointerInput(safeDuration, enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // Поглощаем нажатие, иначе родительский clickable
                    // (сворачивание полноэкранного плеера) закроет его при отпускании.
                    down.consume()
                    dragging = true
                    onDragStarted?.invoke()
                    dragFraction = (down.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                    onSeekPreview?.invoke((dragFraction * safeDuration).toLong())
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            change.consume()
                            break
                        }
                        dragFraction = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                        onSeekPreview?.invoke((dragFraction * safeDuration).toLong())
                        change.consume()
                    }
                    onSeek((dragFraction * safeDuration).toLong())
                    dragging = false
                    onDragEnded?.invoke()
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val centerY = size.height / 2f
            val thickness = trackThickness.toPx()
            val radius = CornerRadius(thickness / 2f)

            drawRoundRect(
                color = trackColor,
                topLeft = Offset(0f, centerY - thickness / 2f),
                size = Size(size.width, thickness),
                cornerRadius = radius,
            )

            val filled = size.width * progress
            if (filled > 0f) {
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        listOf(resolvedAccent.copy(alpha = 0.75f), resolvedAccent),
                    ),
                    topLeft = Offset(0f, centerY - thickness / 2f),
                    size = Size(filled, thickness),
                    cornerRadius = radius,
                )
            }

            if (showThumb) {
                val thumbRadius = (thickness * 1.7f).coerceAtLeast(5.dp.toPx())
                drawCircle(
                    color = thumbHaloColor,
                    radius = thumbRadius + 1.5f,
                    center = Offset(filled, centerY),
                )
                drawCircle(
                    color = thumbColor,
                    radius = thumbRadius,
                    center = Offset(filled, centerY),
                )
            }
        }
    }
}
