package com.ymusicfree.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

/**
 * NCS-волна из `wave_studio`: кольцо из тонких линий, которое дышит
 * в такт треку. Это «родная» анимация Яндекс.Музыки, а не просто спектр.
 *
 * Рисуем несколько концентрических слоёв, у каждого своя фаза и скорость,
 * поэтому кольцо выглядит живым даже на паузе. Цвета берутся из палитры
 * обложки, яркость и амплитуда — из реального FFT (если он есть).
 */
@Composable
fun NcsWave(
    playing: Boolean,
    colors: List<Color>,
    modifier: Modifier = Modifier,
    height: Dp = 300.dp,
    bands: FloatArray = EmptyBands,
    level: Float = 0f,
    sensitivity: Float = 1f,
    reduceMotion: Boolean = false,
) {
    // При «Снижении движения» кольцо не вращается и не пульсирует.
    val phase: Float
    val spin: Float
    if (reduceMotion) {
        phase = 0f
        spin = 0f
    } else {
        val transition = rememberInfiniteTransition(label = "ncs-wave")
        phase = transition.animateFloat(
            initialValue = 0f,
            targetValue = (2 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = if (playing) 7600 else 16000,
                    easing = LinearEasing,
                ),
                repeatMode = RepeatMode.Restart,
            ),
            label = "phase",
        ).value
        spin = transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = 42000,
                    easing = LinearEasing,
                ),
                repeatMode = RepeatMode.Restart,
            ),
            label = "spin",
        ).value
    }

    val palette = colors.ifEmpty { listOf(Color(0xFFFFDB4D), Color(0xFF8E7BFF)) }
    val glowStart = palette[0]
    val glowMiddle = palette.getOrNull(1) ?: glowStart
    val glowEnd = palette.getOrNull(2) ?: glowMiddle

    Box(modifier = modifier.fillMaxWidth().height(height)) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val baseRadius = min(size.width, size.height) * 0.455f
            val safeLevel = if (playing) level.coerceIn(0f, 1f) else 0f
            val gain = sensitivity.coerceIn(0.4f, 2f)
            val amplitude = (0.026f + 0.055f * safeLevel) * gain *
                if (playing) 1f else 0.55f
            val spinRad = spin * PI.toFloat() / 180f

            // Мягкое свечение под кольцом — «жидкое стекло» без рамки.
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        glowStart.copy(alpha = 0.13f),
                        glowMiddle.copy(alpha = 0.06f),
                        Color.Transparent,
                    ),
                    center = Offset(cx, cy),
                    radius = baseRadius * 1.55f,
                ),
                radius = baseRadius * 1.55f,
                center = Offset(cx, cy),
            )

            val ringCount = 6
            val lineCount = 176
            for (ring in 0 until ringCount) {
                val ringRadius = baseRadius * (0.72f + ring * 0.045f)
                val ringPhase = phase * (1f + ring * 0.07f) + ring * 0.55f
                val lineLength = baseRadius * (0.046f + ring * 0.002f)
                // Чётные слои вращаются в одну сторону, нечётные — в другую.
                val ringSpin = spinRad * if (ring % 2 == 0) 1f else -0.55f
                for (i in 0 until lineCount) {
                    val angle = i.toFloat() / lineCount * (2f * PI.toFloat()) + ringSpin
                    val wave =
                        sin(angle * 3f + ringPhase) * 0.55f +
                            sin(angle * 5f - ringPhase * 0.8f + ring) * 0.28f +
                            sin(angle * 9f + ringPhase * 1.4f) * 0.12f
                    val outer = ringRadius * (1f + wave * amplitude)
                    val inner = outer - lineLength *
                        (0.9f + 0.2f * sin(angle * 7f + ringPhase))
                    val cosA = cos(angle)
                    val sinA = sin(angle)
                    val from = Offset(cx + cosA * inner, cy + sinA * inner)
                    val to = Offset(cx + cosA * outer, cy + sinA * outer)
                    val color = ringColor(angle, palette)

                    // Широкий полупрозрачный штрих — дешёвое свечение.
                    drawLine(
                        color = color.copy(alpha = 0.10f),
                        start = from,
                        end = to,
                        strokeWidth = 4.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = color.copy(alpha = 0.62f),
                        start = from,
                        end = to,
                        strokeWidth = 1.1.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }

            // Редкие искры по внешнему краю — как в NCS-воркере.
            val sparkCount = 30
            for (i in 0 until sparkCount) {
                val angle = i.toFloat() / sparkCount * (2f * PI.toFloat()) + phase * 0.25f
                val radius = baseRadius * (0.99f + 0.05f * sin(phase * 1.6f + i))
                val alpha = 0.12f + 0.38f *
                    (0.5f + 0.5f * sin(phase * 2.1f + i * 1.7f))
                drawCircle(
                    color = Color.White.copy(alpha = alpha * 0.55f),
                    radius = 1.3.dp.toPx(),
                    center = Offset(cx + cos(angle) * radius, cy + sin(angle) * radius),
                )
            }
        }
    }
}

/** Плавный переход по кругу через все 6 стопов обложки. */
private fun ringColor(angle: Float, palette: List<Color>): Color {
    if (palette.isEmpty()) return Color(0xFFFFDB4D)
    if (palette.size == 1) return palette[0]
    val turn = ((angle / (2f * PI.toFloat())) % 1f + 1f) % 1f
    val position = turn * palette.size
    val index = floor(position).toInt() % palette.size
    val fraction = position - floor(position)
    return lerp(palette[index], palette[(index + 1) % palette.size], fraction)
}
