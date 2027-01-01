package com.ymusicfree.ui.components

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import android.view.TextureView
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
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
    /** Лайкнут ли текущий трек: переключение false→true запускает импульс-реакцию слоёв. */
    liked: Boolean = false,
    /** Работает ли реальный Visualizer: при тишине это ноль, а не повод включать псевдо-ритм. */
    realAudio: Boolean = false,
    /** Множитель скорости движения волны (0.3..3; 1 — штатная скорость). */
    motionSpeed: Float = 1f,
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
            liked = liked,
            realAudio = realAudio,
            motionSpeed = motionSpeed,
        )
    }

    // Волна рисуется через TextureView в обычном View-дереве (не SurfaceView
    // с ZOrderOnTop): так она находится на правильной глубине — интерфейс
    // поверх неё перекрывает волну, размытие фона (RenderEffect) и
    // слайд-анимации вкладок применяются к ней как к остальному содержимому.
    // TextureView не поддерживает background drawable (setBackgroundColor
    // бросает UnsupportedOperationException) — фон задаёт сам GL-рендерер
    // через glClearColor в update()/background.
    val glView = remember(context, safeResolution) { VibeTextureView(context) }
    // Рендерер один на композицию: переживает пересоздание TextureView и
    // хранит накопленное состояние волны (время, сглаживание спектра).
    SideEffect {
        if (glView.renderer !== renderer) glView.renderer = renderer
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
        // Пока волна неактивна (вход в аккаунт, детали, оценка трека), скрываем
        // её и останавливаем рендер — не тратим кадры и батарею. Под меню и
        // полноэкранным плеером волна остаётся активной, чтобы не пропадать
        // во время анимаций открытия/свайпа/закрытия.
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

/**
 * GL-поверхность волны внутри обычного View-дерева: TextureView + собственный
 * EGL-контекст на отдельном рендер-потоке.
 *
 * Раньше здесь был GLSurfaceView с `setZOrderOnTop(true)`: отдельный слой окна
 * рисовался поверх всего Compose-интерфейса, не обрезался и не двигался вместе
 * со слайд-анимацией вкладок (волна «застревала» и исчезала рывком), не
 * размывался под меню, а в горизонтальной ориентации перекрывал полэкрана.
 * TextureView рисуется в обычном порядке глубины: элементы интерфейса поверх
 * волны перекрывают её, а размытие фона (RenderEffect) и анимации применяются
 * к ней так же, как к остальному содержимому.
 */
private class VibeTextureView(context: Context) :
    TextureView(context), TextureView.SurfaceTextureListener {

    /** Рендерер задаётся из композиции; все GL-вызовы идут на рендер-потоке. */
    @Volatile
    var renderer: VibeRenderer? = null
        set(value) {
            if (field === value) return
            field = value
            // Поверхность и onResume могли появиться раньше, чем композиция
            // передала рендерер, — пробуем поднять GL ещё раз.
            if (value != null && resumed && surfaceTexture != null) {
                handler?.post { setupGl() }
            }
        }

    @Volatile private var surfaceTexture: SurfaceTexture? = null
    @Volatile private var surfaceWidth = 0
    @Volatile private var surfaceHeight = 0
    @Volatile private var resumed = false
    @Volatile private var eglReady = false
    @Volatile private var pendingFrame = false

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    init {
        surfaceTextureListener = this
    }

    // ── Жизненный цикл (аналог GLSurfaceView.onResume/onPause) ──────────

    fun onResume() {
        if (resumed) return
        resumed = true
        if (surfaceTexture == null) return
        startThreadIfNeeded()
        handler?.post { setupGl() }
    }

    fun onPause() {
        if (!resumed) return
        resumed = false
        handler?.post { releaseGl() }
    }

    /** Просит нарисовать кадр; лишние запросы между кадрами схлопываются. */
    fun requestRender() {
        if (!resumed) return
        val h = handler ?: return
        if (pendingFrame) return
        pendingFrame = true
        if (!h.post(frameRunnable)) pendingFrame = false
    }

    private val frameRunnable = Runnable {
        pendingFrame = false
        drawFrame()
    }

    // ── TextureView.SurfaceTextureListener ─────────────────────────────

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        surfaceTexture = st
        surfaceWidth = width
        surfaceHeight = height
        startThreadIfNeeded()
        if (resumed) handler?.post { setupGl() }
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
        surfaceWidth = width
        surfaceHeight = height
        handler?.post {
            if (eglReady) {
                renderer?.onSurfaceChanged(width.coerceAtLeast(1), height.coerceAtLeast(1))
            }
        }
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        // Сначала дожидаемся освобождения EGL на рендер-потоке и только потом
        // отдаём SurfaceTexture системе: иначе рендер может успеть нарисовать
        // кадр в уже освобождённую текстуру.
        surfaceTexture = null
        val h = handler
        if (h != null) {
            val latch = CountDownLatch(1)
            val posted = h.post {
                releaseGl()
                latch.countDown()
            }
            if (posted) runCatching { latch.await(500, TimeUnit.MILLISECONDS) }
        }
        stopThread()
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit

    // ── EGL и рендер-поток ─────────────────────────────────────────────

    private fun startThreadIfNeeded() {
        if (thread != null) return
        val ht = HandlerThread("VibeWaveGL")
        ht.start()
        thread = ht
        handler = Handler(ht.looper)
    }

    private fun stopThread() {
        handler = null
        thread?.quitSafely()
        thread = null
    }

    /** Вызывается на рендер-потоке. */
    private fun setupGl() {
        if (eglReady || !resumed) return
        val st = surfaceTexture ?: return
        val target = renderer ?: return
        var nativeWindow: Surface? = null
        try {
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (eglDisplay == EGL14.EGL_NO_DISPLAY) return
            val version = IntArray(2)
            if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
                eglDisplay = EGL14.EGL_NO_DISPLAY
                return
            }
            val configAttribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, 0,
                EGL14.EGL_STENCIL_SIZE, 0,
                // EGL_OPENGL_ES2_BIT (0x0004) — в EGL14 нет именованной константы.
                EGL14.EGL_RENDERABLE_TYPE, 0x0004,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            val configOk = EGL14.eglChooseConfig(
                eglDisplay, configAttribs, 0, configs, 0, 1, numConfigs, 0,
            )
            val config = configs[0]
            if (!configOk || numConfigs[0] <= 0 || config == null) {
                releaseGl()
                return
            }
            val contextAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            eglContext = EGL14.eglCreateContext(
                eglDisplay, config, EGL14.EGL_NO_CONTEXT, contextAttribs, 0,
            )
            if (eglContext == EGL14.EGL_NO_CONTEXT) {
                releaseGl()
                return
            }
            nativeWindow = Surface(st)
            eglSurface = EGL14.eglCreateWindowSurface(
                eglDisplay, config, nativeWindow, intArrayOf(EGL14.EGL_NONE), 0,
            )
            if (eglSurface == EGL14.EGL_NO_SURFACE) {
                releaseGl()
                return
            }
            if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
                releaseGl()
                return
            }
            eglReady = true
            target.onSurfaceCreated(config)
            target.onSurfaceChanged(
                surfaceWidth.coerceAtLeast(1),
                surfaceHeight.coerceAtLeast(1),
            )
        } catch (_: Throwable) {
            releaseGl()
        } finally {
            runCatching { nativeWindow?.release() }
        }
    }

    /** Вызывается на рендер-потоке. */
    private fun drawFrame() {
        if (!eglReady || !resumed) return
        val target = renderer ?: return
        try {
            if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) return
            target.onDrawFrame()
            EGL14.eglSwapBuffers(eglDisplay, eglSurface)
        } catch (_: Throwable) {
            // Кадр пропущен; следующая попытка — по таймеру.
        }
    }

    /** Вызывается на рендер-потоке (или синхронно при разрушении поверхности). */
    private fun releaseGl() {
        eglReady = false
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(
                eglDisplay,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_CONTEXT,
            )
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, eglSurface)
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(eglDisplay, eglContext)
            }
            EGL14.eglReleaseThread()
            EGL14.eglTerminate(eglDisplay)
        }
        eglSurface = EGL14.EGL_NO_SURFACE
        eglContext = EGL14.EGL_NO_CONTEXT
        eglDisplay = EGL14.EGL_NO_DISPLAY
    }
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

private class VibeRenderer {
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
    @Volatile private var motionSpeed = 1f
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
    private val reactTarget = FloatArray(3)
    private val attackMs = floatArrayOf(28f, 60f, 190f)
    private val releaseMs = floatArrayOf(350f, 500f, 360f)
    @Volatile private var liked = false
    @Volatile private var realAudio = false
    private var lastLiked = false
    private var likeInitialized = false
    @Volatile private var likeStartNanos = -1L
    private var motionDrive = 0f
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
        liked: Boolean = false,
        realAudio: Boolean = false,
        motionSpeed: Float = 1f,
    ) {
        this.playing = playing
        this.realAudio = realAudio
        this.motionSpeed = motionSpeed.coerceIn(0.25f, 3.5f)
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
        this.sizeMultiplier = size.coerceIn(0.3f, 3f)
        this.trackId = trackId
        this.trackRngValue = trackRng(trackId)
        this.intensity = intensity.coerceIn(0f, 2.5f)
        this.dynamicEnergy = dynamicEnergy
        this.smoothDynamics = smoothDynamics
        this.smoothing = smoothing.coerceIn(0f, 0.9f)
        // Импульс только на само действие «лайк» (false→true), а не на каждом
        // обновлении состояния; предзаполненный лайк при старте не триггерит.
        if (!likeInitialized) {
            likeInitialized = true
            lastLiked = liked
        } else if (liked && !lastLiked) {
            likeStartNanos = System.nanoTime()
            lastLiked = true
        } else if (!liked) {
            lastLiked = false
        }
    }

    fun setBackgroundColor(color: Color) {
        bgR = color.red
        bgG = color.green
        bgB = color.blue
    }

    fun setHostScale(scale: Float) {
        hostScale = scale.coerceIn(0.35f, 1f)
    }

    fun onSurfaceCreated(config: EGLConfig?) {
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

    fun onSurfaceChanged(width: Int, height: Int) {
        surfaceWidth = width.coerceAtLeast(1)
        surfaceHeight = height.coerceAtLeast(1)
        // Шейдер сам вписывает волну по меньшей стороне вьюхи, поэтому
        // hostScale (соотношение сторон) здесь больше не нужен.
        vScale = (0.72f * sizeMultiplier).coerceIn(0.18f, 2.2f)
        GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
    }

    fun onDrawFrame() {
        val now = System.nanoTime()
        if (lastNanos == 0L) lastNanos = now
        val dtMs = ((now - lastNanos) / 1_000_000.0).toFloat()
        lastNanos = now
        val step = dtMs.coerceIn(16f, 100f)
        advance(step)

        if (noiseProgram == 0 || sparkProgram == 0 || compositeProgram == 0) return
        val quadBuffer = quad ?: return

        vScale = (0.72f * sizeMultiplier).coerceIn(0.18f, 2.2f)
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
        if (reduceMotion) {
            // «Снижение движения»: волна замирает — время и реакция на звук
            // не меняются, параметры формы остаются на текущем кадре.
            audioRaw.fill(0f)
            audio.fill(0f)
            react.fill(0f)
            reactTarget.fill(0f)
            likeStartNanos = -1L
            energy = 0.2f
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
            val k = min(1f, dtMs / 300f)
            for (i in 0 until 18) colorCurrent[i] += (colorTarget[i] - colorCurrent[i]) * k
            return
        }
        val dt = dtMs / 1000f
        val targets = audioTargetsBuf
        fillAudioTargets(targets)

        // Скорость движения зависит от реального звука: в спокойных местах
        // волна «дышит» медленно, на басах и киках ускоряется. В паузе она
        // продолжает заметно двигаться (базовая скорость 0.21, с учётом
        // «Скорость движения»), но без буста от энергии трека.
        // Скорость движения зависит только от баса и середины (кики, бас-лайн):
        // высокие (хэты, тарелки) скорость не разгоняют, они отвечают за лучи.
        val driveTarget = if (playing) {
            (targets[0] * 0.75f + targets[1] * 0.25f).coerceIn(0f, 1f)
        } else {
            0f
        }
        motionDrive += (driveTarget - motionDrive) * min(1f, dtMs / 450f)
        val motion = if (reduceMotion) 0.35f else 1f
        // Энергия трека лишь слегка ускоряет движение и только при игре.
        val trackBoost = if (playing) externalEnergy * energyStrength * 0.10f else 0f
        val baseEnergy = if (playing) 0.12f + 0.78f * motionDrive else 0.21f
        val targetEnergy = baseEnergy * motion + trackBoost
        energy += (targetEnergy - energy) * min(1f, dtMs / 320f)
        // motionSpeed — пользовательское усиление скорости движения (настройка
        // «Скорость движения»); не влияет на громкость/реакцию слоёв.
        time = (time + energy * dt * motionSpeed) % 86400f

        val target = colorTarget
        val colorK = min(1f, dtMs / 300f)
        for (i in 0 until 18) {
            colorCurrent[i] += (target[i] - colorCurrent[i]) * colorK
        }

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
                    // Плавная атака, особенно для ВЧ (хэты/тарелки): резкие
                    // скачки high заставляли лучи-искры дёргаться каждый кадр.
                    audioRaw[i] + (next - audioRaw[i]) * (1f - exp(-dtMs / attackMs[i]))
                } else {
                    max(next, audioRaw[i] - dtMs / releaseMs[i])
                }
            }
        }
        val ratioTarget = if (playing) 1f else 0f
        audioRatio += (ratioTarget - audioRatio) * min(1f, dtMs / 300f)
        // В композитном шейдере лучи-искры — это внешний слой (vAudio[0]),
        // поэтому туда идёт high, в средний слой — mid, во внутренний — low.
        // Раньше low/mid попадали в слой лучей и заставляли их дрожать на басе.
        audio[0] = audioRaw[2] * audioRatio
        audio[1] = audioRaw[1] * audioRatio
        audio[2] = audioRaw[0] * audioRatio

        // Реакция на лайк, как в оригинальном likeAnimation(): слои по очереди
        // вспыхивают через 0/100/150 мс и гаснут через 850/950/1050 мс.
        val likeNanos = likeStartNanos
        if (likeNanos >= 0L) {
            val elapsedMs = (System.nanoTime() - likeNanos) / 1_000_000f
            reactTarget[0] = if (elapsedMs < 850f) 0.7f else 0f
            reactTarget[1] = if (elapsedMs >= 100f && elapsedMs < 950f) 0.7f else 0f
            reactTarget[2] = if (elapsedMs >= 150f && elapsedMs < 1050f) 0.7f else 0f
            if (elapsedMs >= 1100f) {
                likeStartNanos = -1L
                reactTarget.fill(0f)
            }
        }
        val reactK = 1f - exp(-dtMs / 170f)
        for (i in 0..2) react[i] += (reactTarget[i] - react[i]) * reactK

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

        // Если реальный Visualizer работает, нулевые/почти нулевые значения —
        // это настоящая тишина (конец трека, пауза в звуке). Псевдо-ритм в этом
        // случае включать нельзя, иначе волна «бодро» живёт на почти тишине.
        if (realAudio) {
            out[0] = 0f
            out[1] = 0f
            out[2] = 0f
            return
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
  // Масштаб считаем по меньшей стороне: волна остаётся круглой и не
  // растягивается, если вьюха шире или выше квадрата; фон заполняет всё.
  float minDim = min(vScreenSize.x, vScreenSize.y);
  float invScreenScale = 1.0 / (minDim * vScale);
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
  // Как и в noise-шейдере: пропорции по меньшей стороне, без растяжения.
  float minDim = min(vScreenSize.x, vScreenSize.y);
  float invScreenScale = 1.0 / (minDim * vScale);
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
