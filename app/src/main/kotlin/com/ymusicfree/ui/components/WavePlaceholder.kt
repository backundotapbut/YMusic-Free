package com.ymusicfree.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ymusicfree.data.WaveStyle
import com.ymusicfree.data.model.Track
import kotlin.math.exp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.PI
import kotlin.math.sin

/** Пустой спектр — используется как «нет реальных данных». */
val EmptyBands: FloatArray = FloatArray(0)

/** Цвета волны в паузе: жёлтый и розовый, как в Яндекс.Музыке. */
val PausedWaveColors: List<Color> = listOf(Color(0xFFFFDB4D), Color(0xFFFF6B81))

/**
 * Аудио-реактивная волна.
 *
 * Источники данных по убыванию точности:
 *  1. `bands` из `AudioEnergyController` (реальный FFT аудиосессии ExoPlayer);
 *  2. эвристика по «энергии» трека (`r128`) и фазе анимации.
 *
 * Реакция на три диапазона частот (как в Яндекс.Музыке):
 *  - low (бас) — общая динамика: выше прыгают все столбики, особенно по краям;
 *  - mid (средние) — тело волны: средние столбики breathe вместе с вокалом;
 *  - high (высокие) — мерцание «жил»: отдельные светлые полоски вспыхивают выше остальных.
 *
 * Цвета берутся из палитры обложки, поэтому волна окрашивается под трек.
 */
@Composable
fun AudioWave(
    track: Track?,
    playing: Boolean,
    modifier: Modifier = Modifier,
    height: Dp = 180.dp,
    colors: List<Color>,
    bands: FloatArray = EmptyBands,
    level: Float = 0f,
    style: WaveStyle = WaveStyle.BOTH,
    sensitivity: Float = 1f,
    reduceMotion: Boolean = false,
    energy: Float = track?.energy ?: 0.5f,
) {
    val transition = rememberInfiniteTransition(label = "wave-phase")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (reduceMotion) 14000 else 4200,
                easing = LinearEasing,
            ),
            repeatMode = RepeatMode.Restart,
        ),
        label = "phase",
    )
    // Мгновенный импульс для «жил» (high): быстро загорается и медленно угасает.
    val spark by animateFloatAsState(
        targetValue = if (playing && level > 0.15f) 1f else 0f,
        animationSpec = tween(
            durationMillis = 220,
            delayMillis = 0,
            easing = LinearEasing,
        ),
        label = "spark",
    )

    val palette = if (playing) colors.ifEmpty { PausedWaveColors } else PausedWaveColors
    val start = palette.first()
    val hasRealBands = bands.isNotEmpty()
    // Смещение фазы, засеиваемое id трека: без реальных FFT-данных разные
    // треки получают разный паттерн пульсации (как в Яндекс.Музыке).
    val trackPhaseOffset = if (track != null) {
        var seed = track.id.hashCode()
        seed = (seed * 1103515245 + 12345)
        val offset = (seed and 0x7FFFFFFF).toFloat() / 0x7FFFFFFF.toFloat() * (2f * PI.toFloat())
        offset
    } else 0f
    val sens = sensitivity.coerceIn(0.4f, 2f)

    Box(modifier = modifier.fillMaxWidth().height(height)) {
        Canvas(Modifier.fillMaxSize()) {
            val width = size.width
            val canvasHeight = size.height
            val centerY = canvasHeight / 2f
            val barCount = 48
            val barWidth = width / barCount
            val safeLevel = if (playing) level.coerceIn(0f, 1f) else 0f
            // Усиленная общая реакция: без сети/FFT по-прежнему есть заметное движение.
            val baseGain = (0.45f + safeLevel * 1.4f) * sens

            // low / mid / high сигналы из FFT или эвристики.
            val signals = if (hasRealBands && playing) {
                val n = bands.size
                val lowEnd = max(1, n / 6)
                val midEnd = max(lowEnd + 1, n / 2)
                var lowSum = 0f
                for (i in 0 until lowEnd) lowSum += bands[i]
                var midSum = 0f
                for (i in lowEnd until midEnd) midSum += bands[i]
                var highSum = 0f
                for (i in midEnd until n) highSum += bands[i]
                Triple(lowSum / lowEnd, midSum / (midEnd - lowEnd), highSum / (n - midEnd))
            } else {
                // Без реального FFT генерируем псевдо-сигналы по энергии и фазе.
                val t = phase * 0.8f + trackPhaseOffset
                val kick = exp(-8f * ((t % 1f))) // низкий импульс раз в такт
                val snare = if ((t * 2f % 4f) >= 1f && (t * 2f % 4f) < 3f) exp(-9f * ((t * 2f % 1f))) else 0f
                val hat = exp(-30f * ((t * 4f) % 1f))
                val e = energy.coerceIn(0f, 1f)
                Triple(kick * e, snare * e * 0.7f, hat * e * 0.5f)
            }
            val low = signals.first
            val mid = signals.second
            val high = signals.third

            if (style != WaveStyle.LINE) {
                for (index in 0 until barCount) {
                    val t = index.toFloat() / barCount
                    val real = bandAt(bands, t)
                    // low влияет на общую высоту, mid — на середину волны, high — на отдельные вспышки.
                    val lowInfluence = low * (1f - abs(t - 0.5f) * 1.4f).coerceIn(0f, 1f)
                    val midInfluence = mid * (1f - abs(t - 0.5f) * 0.6f).coerceIn(0f, 1f)
                    val hiFlash = high * (0.3f + 0.7f * sin((t * 23f + phase * 3f).toDouble()).toFloat()).coerceIn(0f, 1f)
                    val signal = (real.coerceIn(0f, 1f) * 0.6f +
                        (lowInfluence * 0.5f + midInfluence * 0.3f + hiFlash * 0.2f) * energy)
                    val amplitude = if (playing) {
                        (0.12f + 0.62f * signal * baseGain).coerceIn(0.03f, 0.98f)
                    } else {
                        0.05f + 0.02f * sin((t * 9f).toDouble()).toFloat()
                    }
                    val barHeight = canvasHeight * 0.78f * amplitude
                    val x = barWidth * index + barWidth * 0.18f
                    val w = barWidth * 0.64f
                    // high — мерцание яркости отдельных столбиков («жилы»).
                    val hiAlpha = 0.75f + 0.25f * hiFlash + spark * 0.4f
                    val barColor = paletteColor(t, palette)
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            listOf(
                                barColor.copy(alpha = hiAlpha.coerceIn(0f, 1f)),
                                barColor.copy(alpha = 0.12f),
                            ),
                        ),
                        topLeft = Offset(x, centerY - barHeight / 2f),
                        size = Size(w, barHeight),
                        cornerRadius = CornerRadius(w / 2f),
                    )
                }
            }

            if (style != WaveStyle.BARS) {
                val path = Path()
                val steps = 128
                val amplitude = if (playing) {
                    canvasHeight * (0.10f + 0.18f * safeLevel + 0.10f * high) * sens
                } else {
                    canvasHeight * 0.04f
                }
                val speed = if (playing) 3.2f else 1.0f
                for (index in 0..steps) {
                    val x = width * index / steps
                    val norm = index.toFloat() / steps
                    val y = centerY +
                        amplitude * sin((norm * 6f * PI + phase) * speed).toFloat()
                    if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(
                    path = path,
                    brush = Brush.horizontalGradient(
                        palette + palette.first(),
                        startX = 0f,
                        endX = width,
                    ),
                    style = Stroke(width = 2.5.dp.toPx()),
                )
                val fillPath = Path().apply {
                    addPath(path)
                    lineTo(width, canvasHeight)
                    lineTo(0f, canvasHeight)
                    close()
                }
                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        listOf(start.copy(alpha = 0.18f), Color.Transparent),
                    ),
                )
            }
        }
    }
}

private fun bandAt(bands: FloatArray, t: Float): Float {
    if (bands.isEmpty()) return 0f
    val index = (t * (bands.size - 1)).toInt().coerceIn(0, bands.size - 1)
    return bands[index].coerceIn(0f, 1f)
}

/** Цвет по позиции вдоль волны: плавно проходит все 6 стопов обложки. */
private fun paletteColor(t: Float, palette: List<Color>): Color {
    if (palette.isEmpty()) return Color(0xFFFFDB4D)
    if (palette.size == 1) return palette[0]
    val position = (t.coerceIn(0f, 1f) * palette.size)
    val index = position.toInt() % palette.size
    val fraction = position - position.toInt()
    return androidx.compose.ui.graphics.lerp(
        palette[index],
        palette[(index + 1) % palette.size],
        fraction,
    )
}
