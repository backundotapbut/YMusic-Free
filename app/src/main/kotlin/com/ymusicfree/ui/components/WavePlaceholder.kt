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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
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
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/** Пустой спектр — используется как «нет реальных данных». */
val EmptyBands: FloatArray = FloatArray(0)

/** Цвета волны в паузе: жёлтый и розовый, как в Яндекс.Музыке. */
val PausedWaveColors: List<Color> = listOf(Color(0xFFFFDB4D), Color(0xFFFF6B81))

private const val WAVE_BAR_COUNT = 48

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
 *
 * Плавность: данные Visualizer приходят с частотой ~20 Гц, поэтому высоты
 * столбиков сглаживаются на каждом кадре дисплея (60/90/120 Гц) в [WaveMotion].
 * Кадровый цикл обновляет только состояние отрисовки Canvas — компоновка
 * волны при этом не пересчитывается.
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
    /** Три частотных входа из AudioEnergyController: низ, середина, верх. */
    low: Float = 0f,
    mid: Float = 0f,
    high: Float = 0f,
    /** Коэффициент интенсивности отклика (1.3 — штатный). */
    intensity: Float = 1.3f,
    /** Автоматически усиливать тихие участки спектра. */
    dynamicEnergy: Boolean = true,
    /** Плавное сглаживание атаки/затухания. */
    smoothDynamics: Boolean = false,
    /** Коэффициент сглаживания 0..0.9. */
    smoothing: Float = 0.2f,
    style: WaveStyle = WaveStyle.BOTH,
    sensitivity: Float = 1f,
    reduceMotion: Boolean = false,
    energy: Float = track?.energy ?: 0.5f,
) {
    val palette = if (playing) colors.ifEmpty { PausedWaveColors } else PausedWaveColors
    // При «Снижении движения» фаза заморожена: волна статична.
    val phaseState: androidx.compose.runtime.State<Float> = if (reduceMotion) {
        remember { androidx.compose.runtime.mutableStateOf(0f) }
    } else {
        val transition = rememberInfiniteTransition(label = "wave-phase")
        // Значение фазы читается только в фазе отрисовки и в кадровом цикле —
        // это избавляет волну от перекомпоновки на каждом кадре.
        transition.animateFloat(
            initialValue = 0f,
            targetValue = (2 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = 4200,
                    easing = LinearEasing,
                ),
                repeatMode = RepeatMode.Restart,
            ),
            label = "phase",
        )
    }
    // Мгновенный импульс для «жил» (high): быстро загорается и медленно угасает.
    val sparkState = animateFloatAsState(
        targetValue = if (playing && level > 0.15f) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (reduceMotion) 0 else 220,
            delayMillis = 0,
            easing = LinearEasing,
        ),
        label = "spark",
    )

    // Смещение фазы, засеиваемое id трека: без реальных FFT-данных разные
    // треки получают разный паттерн пульсации (как в Яндекс.Музыке).
    val trackPhaseOffset = remember(track?.id) {
        if (track != null) {
            var seed = track.id.hashCode()
            seed = (seed * 1103515245 + 12345)
            (seed and 0x7FFFFFFF).toFloat() / 0x7FFFFFFF.toFloat() * (2f * PI.toFloat())
        } else 0f
    }

    val motion = remember { WaveMotion() }
    val curPlaying = rememberUpdatedState(playing)
    val curLow = rememberUpdatedState(low)
    val curMid = rememberUpdatedState(mid)
    val curHigh = rememberUpdatedState(high)
    val curLevel = rememberUpdatedState(level)
    val curBands = rememberUpdatedState(bands)
    val curEnergy = rememberUpdatedState(energy)
    val curSensitivity = rememberUpdatedState(sensitivity)
    val curIntensity = rememberUpdatedState(intensity)
    val curDynamicEnergy = rememberUpdatedState(dynamicEnergy)
    val curSmoothDynamics = rememberUpdatedState(smoothDynamics)
    val curSmoothing = rememberUpdatedState(smoothing)

    // Кадровый цикл: сглаживаем входы и высоты столбиков с частотой экрана.
    LaunchedEffect(motion) {
        var lastNanos = 0L
        while (isActive) {
            withFrameNanos { now ->
                val dt = if (lastNanos == 0L) {
                    1f / 60f
                } else {
                    ((now - lastNanos) / 1_000_000_000f).coerceIn(0.001f, 0.08f)
                }
                lastNanos = now
                motion.advance(
                    dt = dt,
                    playing = curPlaying.value,
                    rawLow = curLow.value,
                    rawMid = curMid.value,
                    rawHigh = curHigh.value,
                    rawLevel = curLevel.value,
                    bands = curBands.value,
                    phase = phaseState.value,
                    trackPhaseOffset = trackPhaseOffset,
                    energy = curEnergy.value,
                    sensitivity = curSensitivity.value,
                    intensity = curIntensity.value,
                    dynamicEnergy = curDynamicEnergy.value,
                    smoothDynamics = curSmoothDynamics.value,
                    smoothing = curSmoothing.value,
                )
            }
        }
    }

    Box(modifier = modifier.fillMaxWidth().height(height)) {
        Canvas(Modifier.fillMaxSize()) {
            // Подписка на тик кадров: перерисовывается только Canvas.
            val frame = motion.tick
            if (frame < 0) return@Canvas

            val phase = phaseState.value
            val spark = sparkState.value
            val width = size.width
            val canvasHeight = size.height
            val centerY = canvasHeight / 2f
            val barCount = WAVE_BAR_COUNT
            val barWidth = width / barCount
            val low = motion.low
            val mid = motion.mid
            val high = motion.high
            val safeLevel = motion.level
            val sens = (sensitivity * (intensity / 1.3f).coerceIn(0f, 2.5f)).coerceIn(0.1f, 4f)
            val hasRealBands = bands.isNotEmpty()

            if (style != WaveStyle.LINE) {
                for (index in 0 until barCount) {
                    val t = index.toFloat() / barCount
                    val amplitude = motion.bars[index]
                    val barHeight = canvasHeight * 0.78f * amplitude
                    val x = barWidth * index + barWidth * 0.18f
                    val w = barWidth * 0.64f
                    // high — мерцание яркости отдельных столбиков («жилы»).
                    val hiFlash = high * (0.3f + 0.7f * sin((t * 23f + phase * 3f).toDouble()).toFloat()).coerceIn(0f, 1f)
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
                        listOf(palette.first().copy(alpha = 0.18f), Color.Transparent),
                    ),
                )
            }
        }
    }
}

/**
 * Покадровое состояние волны: сглаженные low/mid/high, громкость и высоты
 * каждого столбика. Все буферы переиспользуются, покадровых аллокаций нет.
 */
private class WaveMotion {
    val bars = FloatArray(WAVE_BAR_COUNT)
    private val inputs = FloatArray(3)

    var low = 0f
        private set
    var mid = 0f
        private set
    var high = 0f
        private set
    var level = 0f
        private set

    /** Счётчик кадров: чтение в Canvas подписывает отрисовку на обновления. */
    var tick by mutableIntStateOf(0)
        private set

    private var initialized = false

    fun advance(
        dt: Float,
        playing: Boolean,
        rawLow: Float,
        rawMid: Float,
        rawHigh: Float,
        rawLevel: Float,
        bands: FloatArray,
        phase: Float,
        trackPhaseOffset: Float,
        energy: Float,
        sensitivity: Float,
        intensity: Float,
        dynamicEnergy: Boolean,
        smoothDynamics: Boolean,
        smoothing: Float,
    ) {
        val frames = (dt * 60f).coerceIn(0.1f, 6f)
        if (!initialized) {
            inputs[0] = rawLow
            inputs[1] = rawMid
            inputs[2] = rawHigh
            level = rawLevel
            initialized = true
        } else if (smoothDynamics) {
            // Тот же коэффициент сглаживания, что и раньше, но с поправкой на dt.
            val k = 1f - smoothing.coerceIn(0f, 0.9f).pow(frames)
            inputs[0] += (rawLow - inputs[0]) * k
            inputs[1] += (rawMid - inputs[1]) * k
            inputs[2] += (rawHigh - inputs[2]) * k
        } else {
            inputs[0] = rawLow
            inputs[1] = rawMid
            inputs[2] = rawHigh
        }
        // Громкость: быстрая атака, плавный спад.
        val levelK = 1f - exp(-dt * if (rawLevel > level) 22f else 9f)
        level += (rawLevel - level) * levelK
        low = inputs[0]
        mid = inputs[1]
        high = inputs[2]

        val hasFrequencyInputs = low > 0.002f || mid > 0.002f || high > 0.002f
        // Динамическая компенсация тихих участков для графического стиля волны.
        val autoGain = if (dynamicEnergy && hasFrequencyInputs && playing) {
            val average = (low + mid + high) / 3f
            if (average > 0.02f) (0.32f / average).coerceIn(0.75f, 2.0f) else 1f
        } else {
            1f
        }
        val lowSig: Float
        val midSig: Float
        val highSig: Float
        if (hasFrequencyInputs && playing) {
            lowSig = (low * autoGain).coerceIn(0f, 1f)
            midSig = (mid * autoGain).coerceIn(0f, 1f)
            highSig = (high * autoGain).coerceIn(0f, 1f)
        } else if (bands.isNotEmpty() && playing) {
            val n = bands.size
            val lowEnd = max(1, n / 6)
            val midEnd = max(lowEnd + 1, n / 2)
            var lowSum = 0f
            for (i in 0 until lowEnd) lowSum += bands[i]
            var midSum = 0f
            for (i in lowEnd until midEnd) midSum += bands[i]
            var highSum = 0f
            for (i in midEnd until n) highSum += bands[i]
            lowSig = lowSum / lowEnd
            midSig = midSum / (midEnd - lowEnd)
            highSig = highSum / (n - midEnd)
        } else {
            // Без реального FFT генерируем псевдо-сигналы по энергии и фазе.
            val t = phase * 0.8f + trackPhaseOffset
            val kick = exp(-8f * (t % 1f))
            val snare = if ((t * 2f % 4f) >= 1f && (t * 2f % 4f) < 3f) exp(-9f * (t * 2f % 1f)) else 0f
            val hat = exp(-30f * ((t * 4f) % 1f))
            val e = energy.coerceIn(0f, 1f)
            lowSig = kick * e
            midSig = snare * e * 0.7f
            highSig = hat * e * 0.5f
        }

        val sens = (sensitivity * (intensity / 1.3f).coerceIn(0f, 2.5f)).coerceIn(0.1f, 4f)
        val safeLevel = if (playing) level.coerceIn(0f, 1f) else 0f
        val baseGain = (0.45f + safeLevel * 1.4f) * sens
        val e = energy.coerceIn(0f, 1f)
        for (index in 0 until WAVE_BAR_COUNT) {
            val t = index.toFloat() / WAVE_BAR_COUNT
            val real = bandAt(bands, t)
            val lowInfluence = lowSig * (1f - abs(t - 0.5f) * 1.4f).coerceIn(0f, 1f)
            val midInfluence = midSig * (1f - abs(t - 0.5f) * 0.6f).coerceIn(0f, 1f)
            val hiFlash = highSig * (0.3f + 0.7f * sin((t * 23f + phase * 3f).toDouble()).toFloat()).coerceIn(0f, 1f)
            val signal = real.coerceIn(0f, 1f) * 0.6f +
                (lowInfluence * 0.5f + midInfluence * 0.3f + hiFlash * 0.2f) * e
            val target = if (playing) {
                (0.12f + 0.62f * signal * baseGain).coerceIn(0.03f, 0.98f)
            } else {
                0.05f + 0.02f * sin((t * 9f).toDouble()).toFloat()
            }
            val current = bars[index]
            // Быстрая атака и плавное затухание на каждом кадре дисплея:
            // столбики двигаются с частотой экрана, а не рывками по 10–20 Гц.
            val tau = if (target > current) 0.045f else 0.17f
            val k = 1f - exp(-dt / tau)
            bars[index] = current + (target - current) * k
        }
        tick++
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
