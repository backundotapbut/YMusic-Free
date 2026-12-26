package com.ymusicfree.ui.components

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.util.Log
import android.view.View
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Настоящая анимация «Vibe» из `wave_studio` (web/worker.js), а не её
 * Compose-перерисовка.
 *
 * Оригинальный воркер рисует три прохода:
 *   1. noise cache — симплекс-шум в R/G/B/A (общий шум + три слоя блобов);
 *   2. spark LUT — 512×1 текстура искр по углу;
 *   3. composite — три цветных блоба, их свечение и искры.
 *
 * Здесь тот же GLSL ES 1.0 без изменений; меняются только uniform-значения:
 * время, масштаб, 6 стопов обложки, аудио-полосы и реакция на лайк.
 * Рендерим в квадратный буфер 720×720 и растягиваем по карточке, как это
 * делает CSS в wave_studio.
 */
@Composable
fun VibeWave(
    playing: Boolean,
    colors: List<Color>,
    modifier: Modifier = Modifier,
    height: Dp = 300.dp,
    bands: FloatArray = EmptyBands,
    level: Float = 0f,
    /** Три частотных входа: низ 20–250 Гц, середина 250–2500 Гц, верх 2500–12000 Гц. */
    low: Float = 0f,
    mid: Float = 0f,
    high: Float = 0f,
    sensitivity: Float = 1f,
    reduceMotion: Boolean = false,
    /** false — волна скрыта (полноэкранный плеер, меню, детали). */
    active: Boolean = true,
    /** Энергия текущего трека 0..1 (из Track.energy). */
    energy: Float = 0.5f,
    /** Сила реакции волны на энергию трека (0..2). */
    energyStrength: Float = 1f,
    /** Множитель размера волны и её пятен (0.5..2). */
    size: Float = 1f,
    /** id трека — используется для засеивания псевдо-ритма, когда Visualizer недоступен. */
    trackId: String = "",
    /** Фон под волной; по умолчанию — фон текущей темы (чёрный в тёмной, светлый в светлой). */
    backgroundColor: Color? = null,
    /** Коэффициент интенсивности отклика (0..2.5; 1.3 — штатный). */
    intensity: Float = 1.3f,
    /** Автоматически усиливать тихие участки спектра. */
    dynamicEnergy: Boolean = true,
    /** Плавное сглаживание атаки/затухания вместо мгновенной атаки. */
    smoothDynamics: Boolean = false,
    /** Коэффициент сглаживания 0..0.9 (больше — плавнее). */
    smoothing: Float = 0.2f,
    /** Частота обновления, кадров в секунду (15..60). */
    fps: Int = 30,
    /** Разрешение квадратного GL-буфера (540, 720 или 1080). */
    resolution: Int = 720,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val renderer = remember { VibeRenderer() }
    val resolvedBackground = backgroundColor ?: MaterialTheme.colorScheme.background
    val safeFps = fps.coerceIn(15, 60)
    val safeResolution = resolution.coerceIn(360, 1440)

    // Передаём состояние в GL-поток. Массивы копируются внутри renderer,
    // чтобы кадр не увидел наполовину обновлённые данные.
    SideEffect {
        renderer.setBackgroundColor(resolvedBackground)
        renderer.update(
            playing = playing,
            colors = if (playing) colors else PausedWaveColors,
            bands = bands,
            level = level,
            low = low,
            mid = mid,
            high = high,
            sensitivity = sensitivity,
            reduceMotion = reduceMotion,
            energy = energy,
            energyStrength = energyStrength,
            size = size,
            trackId = trackId,
            intensity = intensity,
            dynamicEnergy = dynamicEnergy,
            smoothDynamics = smoothDynamics,
            smoothing = smoothing,
        )
    }

    val glView = remember(context, safeResolution) {
        GLSurfaceView(context).apply {
            setEGLContextClientVersion(2)
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            // Квадратный буфер выбранного разрешения — волна рисуется в 1:1,
            // затем масштабируется под размер карточки через параметр size.
            holder.setFixedSize(safeResolution, safeResolution)
            // В Compose обычный SurfaceView прячется за окном: поднимаем
            // GL-слой над окном, иначе волна выглядит чёрным прямоугольником.
            setZOrderOnTop(true)
            setRenderer(renderer)
            // Рисуем по запросу с выбранной частотой. В CONTINUOUSLY
            // пропущенные кадры на части драйверов показывают чёрный буфер —
            // именно это выглядело как частое мерцание.
            renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
            setBackgroundColor(resolvedBackground.toArgb())
        }
    }

    // Фон GL-вьюхи и шейдера меняется вместе с темой.
    SideEffect {
        glView.setBackgroundColor(resolvedBackground.toArgb())
    }

    LaunchedEffect(glView, active, safeFps) {
        if (!active) return@LaunchedEffect
        val frameDelay = (1000L / safeFps).coerceAtLeast(16L)
        while (isActive) {
            glView.requestRender()
            delay(frameDelay)
        }
    }

    DisposableEffect(lifecycleOwner, glView, active) {
        // SurfaceView с ZOrderOnTop рисуется поверх всего окна, поэтому на
        // время полноэкранного плеера/меню его нужно именно скрыть, а не
        // просто перестать обновлять.
        glView.visibility = if (active) View.VISIBLE else View.GONE
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> if (active) glView.onResume()
                Lifecycle.Event.ON_PAUSE -> glView.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (active && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            glView.onResume()
        } else if (!active) {
            glView.onPause()
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            glView.onPause()
        }
    }

    AndroidView(
        factory = { glView },
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .onSizeChanged { size ->
                if (size.width > 0 && size.height > 0) {
                    renderer.setHostScale(
                        min(size.width, size.height).toFloat() /
                            max(size.width, size.height).toFloat(),
                    )
                }
            },
    )
}

private const val TAG = "VibeWave"

private const val NOISE_SIZE = 360
private const val SPARK_SIZE = 512

private val FALLBACK_COLORS = PausedWaveColors
private val EMPTY_BANDS = FloatArray(0)

/** STOP_PRIORITY: topStart, middleStart, bottomStart, topEnd, middleEnd, bottomEnd. */
private val SHADER_ORDER = intArrayOf(2, 1, 0, 5, 4, 3)

/**
 * Заполняет [out] цветами в порядке, который ждёт composite-шейдер:
 * vColor[0..2] — начала слоёв (снизу вверх), vColor[3..5] — их концы.
 * Ничего не аллоцирует.
 */
private fun fillShaderColors(colors: List<Color>, out: FloatArray) {
    val source = colors.ifEmpty { FALLBACK_COLORS }
    val size = source.size
    for (dst in 0 until 6) {
        val color = source[SHADER_ORDER[dst] % size]
        out[dst * 3] = color.red
        out[dst * 3 + 1] = color.green
        out[dst * 3 + 2] = color.blue
    }
}

private fun initialShaderColors(): FloatArray {
    val out = FloatArray(18)
    fillShaderColors(emptyList(), out)
    return out
}

private class VibeRenderer : GLSurfaceView.Renderer {
    @Volatile private var playing = false
    @Volatile private var sensitivity = 1f
    @Volatile private var reduceMotion = false
    @Volatile private var level = 0f
    @Volatile private var bands: FloatArray = FloatArray(0)
    @Volatile private var hostScale = 1f
    @Volatile private var colorTarget: FloatArray = initialShaderColors()
    @Volatile private var externalEnergy = 0.5f
    @Volatile private var energyStrength = 1f
    @Volatile private var sizeMultiplier = 1f
    @Volatile private var trackId = ""
    @Volatile private var audioLow = 0f
    @Volatile private var audioMid = 0f
    @Volatile private var audioHigh = 0f
    @Volatile private var intensity = 1.3f
    @Volatile private var dynamicEnergy = true
    @Volatile private var smoothDynamics = false
    @Volatile private var smoothing = 0.2f
    @Volatile private var bgR = 0f
    @Volatile private var bgG = 0f
    @Volatile private var bgB = 0f

    private val colorCurrent = FloatArray(18)
    private val audioRaw = FloatArray(3)
    private val audio = FloatArray(3)
    private val audioTargetsBuf = FloatArray(3)
    private val pendingColors = FloatArray(18)
    private val blobParams = FloatArray(12)
    private val react = FloatArray(3)
    private val releaseMs = floatArrayOf(350f, 500f, 220f)
    private val rotations = floatArrayOf(
        -0.3f, 0.3f, 0.2f,
        -0.3f, -0.3f, -0.2f,
        -0.3f, -0.3f, 0.2f,
    )
    private var bandsBuf = EMPTY_BANDS
    private var audioRatio = 0f
    private var energy = 0.2f
    private var dynamicAvg = 0.32f
    private var trackRngValue = 0.5f
    private var time = (Math.random() * 3600.0).toFloat()
    private var lastNanos = 0L

    private var surfaceWidth = 720
    private var surfaceHeight = 720
    private var vScale = 0.62f

    private var noiseProgram = 0
    private var sparkProgram = 0
    private var compositeProgram = 0
    private var noiseFbo = 0
    private var noiseTexture = 0
    private var sparkFbo = 0
    private var sparkTexture = 0
    private var quad: FloatBuffer? = null
    private val noiseUniforms = HashMap<String, Int>()
    private val sparkUniforms = HashMap<String, Int>()
    private val compositeUniforms = HashMap<String, Int>()

    @Synchronized
    fun update(
        playing: Boolean,
        colors: List<Color>,
        bands: FloatArray,
        level: Float,
        low: Float = 0f,
        mid: Float = 0f,
        high: Float = 0f,
        sensitivity: Float = 1f,
        reduceMotion: Boolean = false,
        energy: Float = 0.5f,
        energyStrength: Float = 1f,
        size: Float = 1f,
        trackId: String = "",
        intensity: Float = 1.3f,
        dynamicEnergy: Boolean = true,
        smoothDynamics: Boolean = false,
        smoothing: Float = 0.2f,
    ) {
        this.playing = playing
        // Три частотных входа приоритетнее старого массива полос. Массив
        // полос копируется только если частотные входы не переданы (старые
        // вызовы) и только в переиспользуемый буфер.
        this.audioLow = low.coerceIn(0f, 1f)
        this.audioMid = mid.coerceIn(0f, 1f)
        this.audioHigh = high.coerceIn(0f, 1f)
        val useBands = low == 0f && mid == 0f && high == 0f
        if (useBands && bands.isNotEmpty()) {
            if (bandsBuf.size != bands.size) bandsBuf = FloatArray(bands.size)
            bands.copyInto(bandsBuf)
            this.bands = bandsBuf
        } else {
            this.bands = EMPTY_BANDS
        }
        this.level = level.coerceIn(0f, 1f)
        this.sensitivity = sensitivity.coerceIn(0.2f, 3f)
        this.reduceMotion = reduceMotion
        fillShaderColors(colors, pendingColors)
        if (!pendingColors.contentEquals(colorTarget)) {
            colorTarget = pendingColors.copyOf()
        }
        this.externalEnergy = energy.coerceIn(0f, 1f)
        this.energyStrength = energyStrength.coerceIn(0f, 2f)
        this.sizeMultiplier = size.coerceIn(0.5f, 2f)
        this.trackId = trackId
        this.trackRngValue = trackRng(trackId)
        this.intensity = intensity.coerceIn(0f, 2.5f)
        this.dynamicEnergy = dynamicEnergy
        this.smoothDynamics = smoothDynamics
        this.smoothing = smoothing.coerceIn(0f, 0.9f)
    }

    fun setBackgroundColor(color: Color) {
        bgR = color.red
        bgG = color.green
        bgB = color.blue
    }

    fun setHostScale(scale: Float) {
        hostScale = scale.coerceIn(0.35f, 1f)
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        releaseGl()
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glClearColor(bgR, bgG, bgB, 1f)

        noiseUniforms.clear()
        sparkUniforms.clear()
        compositeUniforms.clear()

        noiseProgram = buildProgram(VERTEX_SHADER, NOISE_FRAGMENT)
        sparkProgram = buildProgram(VERTEX_SHADER, SPARK_FRAGMENT)
        compositeProgram = buildProgram(VERTEX_SHADER, COMPOSITE_FRAGMENT)

        val noise = createRenderTarget(NOISE_SIZE, NOISE_SIZE)
        noiseFbo = noise[0]
        noiseTexture = noise[1]
        val spark = createRenderTarget(SPARK_SIZE, 1)
        sparkFbo = spark[0]
        sparkTexture = spark[1]

        val buffer = ByteBuffer.allocateDirect(16 * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
        buffer.put(
            floatArrayOf(
                -1f, -1f, 0f, 1f,
                1f, -1f, 0f, 1f,
                -1f, 1f, 0f, 1f,
                1f, 1f, 0f, 1f,
            ),
        )
        buffer.position(0)
        quad = buffer

        colorTarget.copyInto(colorCurrent)
        lastNanos = 0L
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        surfaceWidth = width.coerceAtLeast(1)
        surfaceHeight = height.coerceAtLeast(1)
        vScale = (0.62f * hostScale * sizeMultiplier).coerceIn(0.3f, 0.8f)
        GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        if (lastNanos == 0L) lastNanos = now
        val dtMs = ((now - lastNanos) / 1_000_000.0).toFloat()
        lastNanos = now
        val step = dtMs.coerceIn(16f, 100f)
        advance(step)

        if (noiseProgram == 0 || sparkProgram == 0 || compositeProgram == 0) return
        val quadBuffer = quad ?: return

        vScale = (0.62f * hostScale * sizeMultiplier).coerceIn(0.3f, 0.8f)
        val w = surfaceWidth.toFloat()
        val h = surfaceHeight.toFloat()

        // 1. Noise cache: общий шум и три слоя блобов.
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, noiseFbo)
        GLES20.glViewport(0, 0, NOISE_SIZE, NOISE_SIZE)
        GLES20.glClearColor(0f, 0f, 0f, 0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(noiseProgram)
        uniform2f(noiseProgram, noiseUniforms, "vScreenSize", w, h)
        uniform1f(noiseProgram, noiseUniforms, "vTime", time)
        uniform1f(noiseProgram, noiseUniforms, "vScale", vScale)
        GLES20.glUniform4fv(
            uniform(noiseProgram, noiseUniforms, "vBlobParams"),
            3,
            blobParams,
            0,
        )
        GLES20.glUniform1fv(uniform(noiseProgram, noiseUniforms, "vReact"), 3, react, 0)
        drawQuad(noiseProgram, quadBuffer)

        // 2. Spark LUT: 512 значений по кругу.
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, sparkFbo)
        GLES20.glViewport(0, 0, SPARK_SIZE, 1)
        GLES20.glClearColor(0f, 0f, 0f, 0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(sparkProgram)
        uniform1f(sparkProgram, sparkUniforms, "vTime", time)
        drawQuad(sparkProgram, quadBuffer)

        // 3. Composite: цветные блобы поверх фона текущей темы.
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
        GLES20.glClearColor(bgR, bgG, bgB, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(compositeProgram)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, noiseTexture)
        GLES20.glUniform1i(uniform(compositeProgram, compositeUniforms, "vNoiseCache"), 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, sparkTexture)
        GLES20.glUniform1i(uniform(compositeProgram, compositeUniforms, "vSparkLut"), 1)

        uniform2f(compositeProgram, compositeUniforms, "vScreenSize", w, h)
        uniform1f(compositeProgram, compositeUniforms, "vScale", vScale)
        GLES20.glUniform3f(
            uniform(compositeProgram, compositeUniforms, "vColorBackground"),
            bgR,
            bgG,
            bgB,
        )
        GLES20.glUniform3fv(
            uniform(compositeProgram, compositeUniforms, "vColor"),
            6,
            colorCurrent,
            0,
        )
        GLES20.glUniform4fv(
            uniform(compositeProgram, compositeUniforms, "vBlobParams"),
            3,
            blobParams,
            0,
        )
        GLES20.glUniform1fv(
            uniform(compositeProgram, compositeUniforms, "vAudio"),
            3,
            audio,
            0,
        )
        GLES20.glUniform1fv(
            uniform(compositeProgram, compositeUniforms, "vReact"),
            3,
            react,
            0,
        )
        drawQuad(compositeProgram, quadBuffer)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glUseProgram(0)
    }

    /** Тот же расчёт, что `dt.update(t)` в worker.js. Без аллокаций на кадр. */
    private fun advance(dtMs: Float) {
        val dt = dtMs / 1000f
        val targetEnergy = if (playing) 0.65f else 0.2f
        val motion = if (reduceMotion) 0.35f else 1f
        // Энергия трека ускоряет анимацию волны: чем энергетичнее трек, тем быстрее он «дышит».
        val trackBoost = externalEnergy * energyStrength * 0.35f
        energy += (targetEnergy * motion + trackBoost - energy) * min(1f, dtMs / 250f)
        time = (time + energy * dt) % 86400f

        val target = colorTarget
        val colorK = min(1f, dtMs / 300f)
        for (i in 0 until 18) {
            colorCurrent[i] += (target[i] - colorCurrent[i]) * colorK
        }

        val targets = audioTargetsBuf
        fillAudioTargets(targets)

        // Интенсивность — множитель к штатной реакции (1.3 = 100%).
        val intensityGain = (intensity / 1.3f).coerceIn(0f, 2.5f)
        var autoGain = 1f
        if (dynamicEnergy) {
            // Медленная оценка средней энергии: тихие треки/участки получают
            // больше усиления, громкие — меньше, чтобы волна не «залипала».
            val average = (targets[0] + targets[1] + targets[2]) / 3f
            dynamicAvg += (average - dynamicAvg) * min(1f, dtMs / 1500f)
            autoGain = if (dynamicAvg > 0.02f) (0.32f / dynamicAvg).coerceIn(0.75f, 2.0f) else 1f
        }
        val gain = (sensitivity * intensityGain * autoGain).coerceIn(0f, 5f)

        if (smoothDynamics) {
            // Сглаживание: коэффициент 0..0.9 задаёт долю удержания за кадр 33 мс.
            val retain = smoothing.coerceIn(0f, 0.9f)
            val frameK = (1f - Math.pow(retain.toDouble(), (dtMs / 33f).toDouble())).toFloat()
                .coerceIn(0.02f, 1f)
            for (i in 0..2) {
                val next = (targets[i] * gain).coerceIn(0f, 1f)
                audioRaw[i] += (next - audioRaw[i]) * frameK
            }
        } else {
            for (i in 0..2) {
                val next = (targets[i] * gain).coerceIn(0f, 1f)
                audioRaw[i] = if (next >= audioRaw[i]) {
                    next
                } else {
                    max(next, audioRaw[i] - dtMs / releaseMs[i])
                }
            }
        }
        val ratioTarget = if (playing) 1f else 0f
        audioRatio += (ratioTarget - audioRatio) * min(1f, dtMs / 300f)
        for (i in 0..2) audio[i] = audioRaw[i] * audioRatio

        for (layer in 0..2) {
            val base = layer * 3
            val spin = time * rotations[base + 2]
            val sinSpin = sin(spin)
            val cosSpin = cos(spin)
            val phase = 1.57f * layer
            val out = layer * 4
            blobParams[out] = rotations[base] * cosSpin - rotations[base + 1] * sinSpin
            blobParams[out + 1] = rotations[base] * sinSpin + rotations[base + 1] * cosSpin
            blobParams[out + 2] = sin(time + phase) + 1f
            blobParams[out + 3] = -0.5f * sin(2f * time + 0.5f * phase)
        }
    }

    /** Заполняет [out] тремя целями low/mid/high. Ничего не аллоцирует. */
    private fun fillAudioTargets(out: FloatArray) {
        val lowInput = audioLow
        val midInput = audioMid
        val highInput = audioHigh
        if (lowInput > 0.002f || midInput > 0.002f || highInput > 0.002f) {
            out[0] = lowInput
            out[1] = midInput
            out[2] = highInput
            return
        }
        val currentBands = bands
        if (currentBands.isNotEmpty()) {
            var any = false
            for (value in currentBands) {
                if (value > 0.002f) {
                    any = true
                    break
                }
            }
            if (any) {
                val n = currentBands.size
                val lowEnd = max(1, n / 6)
                val midEnd = max(lowEnd + 1, n / 2)
                var low = 0f
                for (i in 0 until lowEnd) low += currentBands[i]
                low /= lowEnd
                var mid = 0f
                for (i in lowEnd until midEnd) mid += currentBands[i]
                mid /= (midEnd - lowEnd).coerceAtLeast(1)
                var high = 0f
                for (i in midEnd until n) high += currentBands[i]
                high /= (n - midEnd).coerceAtLeast(1)
                out[0] = (low * 2.6f).coerceIn(0f, 1f)
                out[1] = (mid * 2.6f).coerceIn(0f, 1f)
                out[2] = (high * 3.0f).coerceIn(0f, 1f)
                return
            }
        }

        // Нет реальных FFT-данных (Visualizer недоступен — нет RECORD_AUDIO).
        // Генерируем псевдо-ритм, засеиваемый id трека, чтобы разные треки
        // пульсировали по-разному (low/mid/high + энергия трека + темп).
        val rng = trackRngValue
        val bpm = (65f + rng * 90f).coerceIn(60f, 160f)
        val beat = time * (bpm / 60f)
        val beatPhase = beat % 1f
        val bar = beat % 4f
        val barPhase = bar % 1f
        val kick = exp(-6.5f * beatPhase)
        val snareOn = (bar >= 1f && bar < 2f) || (bar >= 3f && bar < 4f)
        val snare = if (snareOn) exp(-7.5f * barPhase) else 0f
        val hat = exp(-26f * ((beat * 2f) % 1f))
        val pseudoIntensity = if (level > 0.01f) level else 0.5f
        out[0] = (pseudoIntensity * (0.2f + 0.8f * kick + rng * 0.2f)).coerceIn(0f, 1f)
        out[1] = (pseudoIntensity * (0.15f + 0.6f * snare + (rng - 0.5f) * 0.3f)).coerceIn(0f, 1f)
        out[2] = (pseudoIntensity * (0.05f + 0.5f * hat + (rng - 0.5f) * 0.4f)).coerceIn(0f, 1f)
    }

    /** Простой LCG, засеиваемый id трека: возвращает 0..1 детерминированно для каждого трека. */
    private fun trackRng(trackId: String): Float {
        var seed = trackId.hashCode()
        seed = (seed * 1103515245 + 12345)
        return (seed and 0x7FFFFFFF).toFloat() / 0x7FFFFFFF.toFloat()
    }

    private fun drawQuad(program: Int, buffer: FloatBuffer) {
        val position = GLES20.glGetAttribLocation(program, "position")
        if (position < 0) return
        GLES20.glEnableVertexAttribArray(position)
        buffer.position(0)
        GLES20.glVertexAttribPointer(position, 4, GLES20.GL_FLOAT, false, 0, buffer)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(position)
    }

    private fun uniform(program: Int, cache: HashMap<String, Int>, name: String): Int =
        cache.getOrPut(name) { GLES20.glGetUniformLocation(program, name) }

    private fun uniform1f(
        program: Int,
        cache: HashMap<String, Int>,
        name: String,
        value: Float,
    ) {
        GLES20.glUniform1f(uniform(program, cache, name), value)
    }

    private fun uniform2f(
        program: Int,
        cache: HashMap<String, Int>,
        name: String,
        x: Float,
        y: Float,
    ) {
        GLES20.glUniform2f(uniform(program, cache, name), x, y)
    }

    private fun buildProgram(vertexSource: String, fragmentSource: String): Int {
        val vertex = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
        val fragment = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vertex)
        GLES20.glAttachShader(program, fragment)
        GLES20.glLinkProgram(program)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e(TAG, "Program link failed: ${GLES20.glGetProgramInfoLog(program)}")
        }
        GLES20.glDeleteShader(vertex)
        GLES20.glDeleteShader(fragment)
        return program
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e(TAG, "Shader compile failed: ${GLES20.glGetShaderInfoLog(shader)}")
        }
        return shader
    }

    /** Освобождает GL-объекты перед пересозданием поверхности. */
    private fun releaseGl() {
        if (noiseProgram != 0) GLES20.glDeleteProgram(noiseProgram)
        if (sparkProgram != 0) GLES20.glDeleteProgram(sparkProgram)
        if (compositeProgram != 0) GLES20.glDeleteProgram(compositeProgram)
        if (noiseFbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(noiseFbo), 0)
        if (sparkFbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(sparkFbo), 0)
        if (noiseTexture != 0) GLES20.glDeleteTextures(1, intArrayOf(noiseTexture), 0)
        if (sparkTexture != 0) GLES20.glDeleteTextures(1, intArrayOf(sparkTexture), 0)
        noiseProgram = 0
        sparkProgram = 0
        compositeProgram = 0
        noiseFbo = 0
        sparkFbo = 0
        noiseTexture = 0
        sparkTexture = 0
        noiseUniforms.clear()
        sparkUniforms.clear()
        compositeUniforms.clear()
    }

    private fun createRenderTarget(width: Int, height: Int): IntArray {
        val texture = IntArray(1)
        GLES20.glGenTextures(1, texture, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture[0])
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            GLES20.GL_RGBA,
            width,
            height,
            0,
            GLES20.GL_RGBA,
            GLES20.GL_UNSIGNED_BYTE,
            null,
        )
        GLES20.glTexParameteri(
            GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_MIN_FILTER,
            GLES20.GL_LINEAR,
        )
        GLES20.glTexParameteri(
            GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_MAG_FILTER,
            GLES20.GL_LINEAR,
        )
        GLES20.glTexParameteri(
            GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_WRAP_S,
            GLES20.GL_CLAMP_TO_EDGE,
        )
        GLES20.glTexParameteri(
            GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_WRAP_T,
            GLES20.GL_CLAMP_TO_EDGE,
        )
        val framebuffer = IntArray(1)
        GLES20.glGenFramebuffers(1, framebuffer, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffer[0])
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER,
            GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D,
            texture[0],
            0,
        )
        val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
            Log.e(TAG, "Framebuffer incomplete: $status")
        }
        return intArrayOf(framebuffer[0], texture[0])
    }
}

// ─── Оригинальные шейдеры из wave_studio/web/worker.js ─────────────────

private const val VERTEX_SHADER = """
precision highp float;

attribute vec4 position;
varying highp vec2 textureUv;

void main() {
  textureUv = position.xy * 0.5 + 0.5;
  gl_Position = position;
}
"""

private const val NOISE_FRAGMENT = """
precision highp float;

varying highp vec2 textureUv;

uniform vec2 vScreenSize;
uniform float vTime;
uniform float vScale;
uniform vec4 vBlobParams[3];
uniform float vReact[3];

vec4 permute(vec4 x){return mod(((x*34.0)+1.0)*x, 289.0);}
vec4 taylorInvSqrt(vec4 r){return 1.79284291400159 - 0.85373472095314 * r;}

float snoise3(vec3 v) {
  const vec2 C = vec2(0.1666667, 0.3333333);
  const vec4 D = vec4(0.0, 0.5, 1.0, 2.0);

  vec3 i = floor(v + dot(v, C.yyy));
  vec3 x0 = v - i + dot(i, C.xxx);

  vec3 g = step(x0.yzx, x0.xyz);
  vec3 l = 1.0 - g;
  vec3 i1 = min(g.xyz, l.zxy);
  vec3 i2 = max(g.xyz, l.zxy);

  vec3 x1 = x0 - i1 + C.xxx;
  vec3 x2 = x0 - i2 + 2.0 * C.xxx;
  vec3 x3 = x0 - 1.0 + 3.0 * C.xxx;

  i = mod(i, 289.0);
  vec4 p = permute(permute(permute(
             i.z + vec4(0.0, i1.z, i2.z, 1.0))
           + i.y + vec4(0.0, i1.y, i2.y, 1.0))
           + i.x + vec4(0.0, i1.x, i2.x, 1.0));

  float n_ = 0.142857142857;
  vec3 ns = n_ * D.wyz - D.xzx;

  vec4 j = p - 49.0 * floor(p * ns.z * ns.z);
  vec4 x_ = floor(j * ns.z);
  vec4 y_ = floor(j - 7.0 * x_);

  vec4 x = x_ * ns.x + ns.yyyy;
  vec4 y = y_ * ns.x + ns.yyyy;
  vec4 h = 1.0 - abs(x) - abs(y);

  vec4 b0 = vec4(x.xy, y.xy);
  vec4 b1 = vec4(x.zw, y.zw);
  vec4 s0 = floor(b0) * 2.0 + 1.0;
  vec4 s1 = floor(b1) * 2.0 + 1.0;
  vec4 sh = -step(h, vec4(0.0));
  vec4 a0 = b0.xzyw + s0.xzyw * sh.xxyy;
  vec4 a1 = b1.xzyw + s1.xzyw * sh.zzww;

  vec3 p0 = vec3(a0.xy, h.x);
  vec3 p1 = vec3(a0.zw, h.y);
  vec3 p2 = vec3(a1.xy, h.z);
  vec3 p3 = vec3(a1.zw, h.w);
  vec4 norm = taylorInvSqrt(vec4(
    dot(p0, p0), dot(p1, p1), dot(p2, p2), dot(p3, p3)
  ));
  p0 *= norm.x;
  p1 *= norm.y;
  p2 *= norm.z;
  p3 *= norm.w;

  vec4 m = max(0.6 - vec4(
    dot(x0, x0), dot(x1, x1), dot(x2, x2), dot(x3, x3)
  ), 0.0);
  m *= m;
  return 42.0 * dot(m * m, vec4(
    dot(p0, x0), dot(p1, x1), dot(p2, x2), dot(p3, x3)
  ));
}

vec2 getEffectUv() {
  vec2 invScreenScale = 1.0 / (vScreenSize * vScale);
  return (textureUv * 2.0 - 1.0) * vScreenSize * invScreenScale;
}

float getLayerNoise(vec2 uv, float reaction, vec2 noiseOffset, float offset) {
  vec2 localUv = uv * (1.0 - reaction * 0.5) + noiseOffset;
  return clamp(
    snoise3(vec3(localUv * 1.2 + offset, vTime * 0.5 + offset)) * 0.5 + 0.5,
    0.0,
    1.0
  );
}

void main() {
  vec2 uv = getEffectUv();
  float sharedNoise = clamp(snoise3(vec3(uv * 1.2, vTime * 0.5)), -1.0, 1.0);

  float layerNoise0 = 0.5;
  float layerNoise1 = 0.5;
  float layerNoise2 = 0.5;
  layerNoise0 = getLayerNoise(uv, vReact[0], vBlobParams[0].xy, 0.00);
  layerNoise1 = getLayerNoise(uv, vReact[1], vBlobParams[1].xy, 1.57);
  layerNoise2 = getLayerNoise(uv, vReact[2], vBlobParams[2].xy, 3.14);

  gl_FragColor = vec4(
    sharedNoise * 0.5 + 0.5,
    layerNoise0,
    layerNoise1,
    layerNoise2
  );
}
"""

private const val SPARK_FRAGMENT = """
precision highp float;

varying highp vec2 textureUv;
uniform float vTime;

#define EFFECT_PI 3.1415
#define TWO_EFFECT_PI 6.283
#define MATH_PI 3.14159265359
#define TWO_MATH_PI 6.28318530718
#define INV_TWO_EFFECT_PI 0.15915963712

float tri(float x){return abs(fract(x) - 0.5);}
vec3 tri3(vec3 p){
  float triangleX = tri(p.x);
  return vec3(
    tri(p.z + tri(p.y * 20.0)),
    tri(p.z + triangleX),
    tri(p.y + triangleX)
  );
}

float triNoise3D(vec3 p) {
  float z = 0.4;
  float result = 0.1;
  vec3 base = p;
  float timeShift = vTime * 0.01;
  {
    vec3 displacement = tri3(base * 0.01);
    p += displacement + timeShift;
    base *= 4.0;
    z *= 0.9;
    p *= 1.6;
    result += tri(p.z + tri(0.6 * p.x + 0.1 * tri(p.y))) / z;
  }
  {
    vec3 displacement = tri3(base * 0.01);
    p += displacement + timeShift;
    base *= 4.0;
    z *= 0.9;
    p *= 1.6;
    result += tri(p.z + tri(0.6 * p.x + 0.1 * tri(p.y))) / z;
  }
  {
    vec3 displacement = tri3(base * 0.01);
    p += displacement + timeShift;
    base *= 4.0;
    z *= 0.9;
    p *= 1.6;
    result += tri(p.z + tri(0.6 * p.x + 0.1 * tri(p.y))) / z;
  }
  {
    vec3 displacement = tri3(base * 0.01);
    p += displacement + timeShift;
    base *= 4.0;
    z *= 0.9;
    p *= 1.6;
    result += tri(p.z + tri(0.6 * p.x + 0.1 * tri(p.y))) / z;
  }
  {
    vec3 displacement = tri3(base * 0.01);
    p += displacement + timeShift;
    base *= 4.0;
    z *= 0.9;
    p *= 1.6;
    result += tri(p.z + tri(0.6 * p.x + 0.1 * tri(p.y))) / z;
  }
  return smoothstep(0.0, 8.0, result + sin(result + sin(z) * 2.8) * 2.2);
}

float getRawSpark(float angleIndex) {
  float angle = angleIndex * TWO_EFFECT_PI;
  float shiftedAngle = angle + EFFECT_PI;
  if (shiftedAngle > MATH_PI) {
    shiftedAngle -= TWO_MATH_PI;
  }

  float shiftedIndex = shiftedAngle * INV_TWO_EFFECT_PI;
  float seamAngle = (shiftedAngle + EFFECT_PI) * 0.5;
  float seamWeight = smoothstep(0.9, 1.0, sin(seamAngle));
  float spark = triNoise3D(vec3(angleIndex, 0.0, 0.0));

  if (seamWeight > 0.0) {
    float seamSpark = triNoise3D(vec3(shiftedIndex, 0.0, shiftedIndex));
    spark = mix(spark, seamSpark, seamWeight);
  }
  return spark;
}

void main() {
  float angleIndex = textureUv.x - 0.5;
  gl_FragColor = vec4(getRawSpark(angleIndex), 0.0, 0.0, 1.0);
}
"""

private const val COMPOSITE_FRAGMENT = """
precision highp float;

varying highp vec2 textureUv;

uniform vec2 vScreenSize;
uniform float vScale;
uniform vec3 vColorBackground;
uniform vec3 vColor[6];
uniform vec4 vBlobParams[3];
uniform float vAudio[3];
uniform float vReact[3];
uniform sampler2D vNoiseCache;
uniform sampler2D vSparkLut;

#define INV_TWO_EFFECT_PI 0.15915963712
#define CIRCLE_WIDTH_BASE 0.8
#define CIRCLE_WIDTH_STEP 0.2
#define SPARK_STRENGTH_BASE 1.0
#define SPARK_STRENGTH_STEP 0.3
#define CIRCLE_RADIUS_BASE 0.95
#define CIRCLE_RADIUS_STEP 0.15

float shapeSpark(float rawSpark) {
  float spark2 = rawSpark * rawSpark;
  float spark4 = spark2 * spark2;
  float spark8 = spark4 * spark4;
  float spark = rawSpark * 0.2 + spark8 * spark2;
  float gateInput = clamp(0.3 / max(spark, 0.00001), 0.0, 1.0);
  float gate = gateInput * gateInput * (3.0 - 2.0 * gateInput);
  return spark * gate;
}

vec2 getEffectUv() {
  vec2 invScreenScale = 1.0 / (vScreenSize * vScale);
  return (textureUv * 2.0 - 1.0) * vScreenSize * invScreenScale;
}

vec4 makeBlobFromCachedNoise(
  vec2 uv,
  float baseLen,
  float layerNoise,
  float blob,
  vec3 color1,
  vec3 color2,
  float width,
  float baseReaction,
  float likeReaction,
  float audioStrength,
  vec4 blobParams
) {
  float outerRadius = blob + width * 0.5
    + baseReaction * (1.0 + max(likeReaction, audioStrength * 0.6) * 50.0 * baseReaction);

  if (baseLen >= outerRadius) {
    return vec4(0.0);
  }

  vec2 localUv = uv * (1.0 - likeReaction * 0.5) + blobParams.xy;
  float localLen = length(localUv);
  float distanceToNoise = abs(localLen - layerNoise);

  float innerEdge = layerNoise + 0.1 + blobParams.z;
  float alpha = 1.0 - smoothstep(layerNoise, innerEdge, localLen);
  float outerMask = 1.0 - smoothstep(0.5, outerRadius, baseLen);
  alpha *= outerMask;

  float strength = max(likeReaction, audioStrength);
  float intensity = 0.15 * (1.0 + 1.5 * blobParams.w) + 0.3 * strength;
  float glow = intensity / (1.0 + 11.0 * distanceToNoise);

  vec3 color = clamp(mix(color1, color2, localUv.y * 2.0) + glow, 0.0, 1.0);
  color += 0.6 * likeReaction * (1.0 - smoothstep(0.2, outerRadius * 0.8, baseLen));
  return vec4(color, alpha);
}

void main() {
  vec2 uv = getEffectUv();
  float baseLen = length(uv);
  float angleIndex = atan(uv.y, uv.x) * INV_TWO_EFFECT_PI;
  float sparkTextureX = fract(angleIndex + 0.5);

  vec4 cachedNoise = texture2D(vNoiseCache, textureUv);
  float sharedNoise = cachedNoise.r * 2.0 - 1.0;
  float spark = shapeSpark(texture2D(vSparkLut, vec2(sparkTextureX, 0.5)).r);

  vec4 color = vec4(vColorBackground, 1.0);
  vec4 blobColor;
  blobColor = makeBlobFromCachedNoise(
    uv,
    baseLen,
    cachedNoise.g,
    CIRCLE_RADIUS_BASE - CIRCLE_RADIUS_STEP * 0.0 + 0.3 * sharedNoise,
    vColor[0],
    vColor[3],
    CIRCLE_WIDTH_BASE - CIRCLE_WIDTH_STEP * 0.0,
    (SPARK_STRENGTH_BASE - SPARK_STRENGTH_STEP * 0.0) * spark,
    vReact[0],
    vAudio[0],
    vBlobParams[0]
  );
  color.rgb = mix(color.rgb, blobColor.rgb, blobColor.a);
  blobColor = makeBlobFromCachedNoise(
    uv,
    baseLen,
    cachedNoise.b,
    CIRCLE_RADIUS_BASE - CIRCLE_RADIUS_STEP * 1.0 + 0.3 * sharedNoise,
    vColor[1],
    vColor[4],
    CIRCLE_WIDTH_BASE - CIRCLE_WIDTH_STEP * 1.0,
    (SPARK_STRENGTH_BASE - SPARK_STRENGTH_STEP * 1.0) * spark,
    vReact[1],
    vAudio[1],
    vBlobParams[1]
  );
  color.rgb = mix(color.rgb, blobColor.rgb, blobColor.a);
  blobColor = makeBlobFromCachedNoise(
    uv,
    baseLen,
    cachedNoise.a,
    CIRCLE_RADIUS_BASE - CIRCLE_RADIUS_STEP * 2.0 + 0.3 * sharedNoise,
    vColor[2],
    vColor[5],
    CIRCLE_WIDTH_BASE - CIRCLE_WIDTH_STEP * 2.0,
    (SPARK_STRENGTH_BASE - SPARK_STRENGTH_STEP * 2.0) * spark,
    vReact[2],
    vAudio[2],
    vBlobParams[2]
  );
  color.rgb = mix(color.rgb, blobColor.rgb, blobColor.a);
  gl_FragColor = color;
}
"""
