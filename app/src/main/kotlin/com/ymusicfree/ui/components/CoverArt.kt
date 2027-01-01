package com.ymusicfree.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.ymusicfree.data.AppSettings
import com.ymusicfree.data.YandexApi
import com.ymusicfree.data.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Настройки окрашивания волны в духе Colorize 2: режим (палитра обложки,
 * один доминирующий цвет, радуга), яркость/контраст/насыщенность/сдвиг тона,
 * пороги отбора цветов обложки и ограничение светлоты результата.
 *
 * Значения по умолчанию совпадают с прежним поведением (палитра из 6 стопов
 * обложки без дополнительной коррекции).
 */
data class WaveColorOptions(
    val mode: String = "multi",
    val brightness: Float = 1f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val hueShift: Float = 0f,
    val minSaturation: Float = 0.05f,
    val minLightness: Float = 0.03f,
    val maxLightness: Float = 0.98f,
    val outputLightnessMin: Float = 0f,
    val outputLightnessMax: Float = 1f,
) {
    /** Ключ кэша: меняется при любом изменении параметров окрашивания. */
    val key: String
        get() = "m=$mode;b=${(brightness * 100).roundToInt()};c=${(contrast * 100).roundToInt()};" +
            "s=${(saturation * 100).roundToInt()};h=${hueShift.roundToInt()};" +
            "ms=${(minSaturation * 100).roundToInt()};" +
            "mn=${(minLightness * 100).roundToInt()};mx=${(maxLightness * 100).roundToInt()};" +
            "lo=${(outputLightnessMin * 100).roundToInt()};hi=${(outputLightnessMax * 100).roundToInt()}"
}

/** Настройки окрашивания волны из общих настроек приложения. */
fun AppSettings.toWaveColorOptions(): WaveColorOptions = WaveColorOptions(
    mode = waveColorMode,
    brightness = waveColorBrightness / 100f,
    contrast = waveColorContrast / 100f,
    saturation = waveColorSaturation / 100f,
    hueShift = waveColorHueShift.toFloat(),
    minSaturation = waveColorMinSaturation / 100f,
    minLightness = waveColorMinLightness / 100f,
    maxLightness = waveColorMaxLightness / 100f,
    outputLightnessMin = waveColorLightnessMin / 100f,
    outputLightnessMax = waveColorLightnessMax / 100f,
)

/**
 * Источник обложки трека: модель `Track.cover` (включая локальные подмены
 * file:/content:) или локально сохранённая обложка из `cacheDir/import`.
 * Тот же приоритет, что у `MusicRepository.mediaItem`, чтобы фон плеера,
 * мини-обложка и уведомление показывали одну и ту же картинку.
 */
fun trackCoverModel(track: Track?, context: Context? = null, size: Int = 400): String? {
    if (track == null) return null
    val cover = track.cover
    if (!cover.isNullOrBlank()) return YandexApi.coverUrl(cover, size)
    if (context != null) {
        val localFile = File(context.cacheDir, "import/cover_${track.id}.jpg")
        if (localFile.exists()) return Uri.fromFile(localFile).toString()
    }
    return null
}

object CoverColors {
    /** Запасные цвета: тёплый жёлтый + фиолетовый Яндекс.Музыки. */
    val fallback = listOf(Color(0xFFFFDB4D), Color(0xFFFF6B81))

    private val _palettes = MutableStateFlow<Map<String, List<Color>>>(emptyMap())
    val palettes: StateFlow<Map<String, List<Color>>> = _palettes.asStateFlow()

    // Одну и ту же обложку не качаем дважды (главная + мини-плеер).
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val failed = ConcurrentHashMap.newKeySet<String>()

    // Готовые размытые фоны полноэкранного плеера (маленькая битмапа).
    private val blurredCache = ConcurrentHashMap<String, ImageBitmap>()

    fun cacheKey(url: String, options: WaveColorOptions = WaveColorOptions()): String =
        "$url|${options.key}"

    fun cached(url: String?, options: WaveColorOptions = WaveColorOptions()): List<Color> =
        url?.let { _palettes.value[cacheKey(it, options)] } ?: fallback

    fun known(url: String?, options: WaveColorOptions = WaveColorOptions()): Boolean {
        val key = url?.let { cacheKey(it, options) } ?: return false
        return _palettes.value.containsKey(key) || key in failed
    }

    fun put(url: String, colors: List<Color>, options: WaveColorOptions = WaveColorOptions()) {
        val key = cacheKey(url, options)
        if (_palettes.value[key] == colors) return
        _palettes.value = _palettes.value + (key to colors)
    }

    /**
     * Гарантирует палитру для URL: скачивает обложку и считает 6 стопов
     * по алгоритму VibeColorizer с учётом [options]. Возвращает null, если
     * цветов нет.
     */
    suspend fun ensure(
        url: String,
        context: Context,
        options: WaveColorOptions = WaveColorOptions(),
    ): List<Color>? {
        val key = cacheKey(url, options)
        _palettes.value[key]?.let { return it }
        if (key in failed || !inFlight.add(key)) return null
        return try {
            var networkError = false
            val colors = withContext(Dispatchers.IO) {
                try {
                    if (options.mode == "rainbow") {
                        rainbowPalette(options)
                    } else {
                        loadBitmap(url, context)?.let { extractVibeColors(it, options) }
                    }
                } catch (cancelled: CancellationException) {
                    // Отмена корутины (уход с экрана) — не ошибка загрузки.
                    throw cancelled
                } catch (error: Throwable) {
                    // Нет сети / таймаут / обрыв соединения (например, в лифте):
                    // палитра не критична, поэтому тихо откатываемся на запасные
                    // цвета, иначе исключение в LaunchedEffect роняет приложение.
                    networkError = true
                    null
                }
            }
            if (colors.isNullOrEmpty()) {
                // Неудачную загрузку из-за сети не запоминаем навсегда:
                // при следующем появлении обложки попробуем снова.
                if (!networkError) failed.add(key)
                null
            } else {
                put(url, colors, options)
                colors
            }
        } finally {
            inFlight.remove(key)
        }
    }

    /** Размытый фон для полноэкранного плеера (кэшируется по URL). */
    suspend fun blurred(url: String, context: Context): ImageBitmap? {
        blurredCache[url]?.let { return it }
        val bitmap = withContext(Dispatchers.IO) {
            runCatching {
                val source = loadBitmap(url, context) ?: return@runCatching null
                // Двухступенчатое уменьшение с билинейной фильтрацией даёт
                // мягкое размытие без RenderEffect: работает на всех API и
                // не зависит от багов аппаратного blur на части устройств.
                val tiny = Bitmap.createScaledBitmap(source, 24, 24, true)
                val smooth = Bitmap.createScaledBitmap(tiny, 128, 128, true)
                if (tiny !== source) tiny.recycle()
                if (source !== tiny) source.recycle()
                smooth.asImageBitmap()
            }.getOrNull()
        }
        if (bitmap != null) {
            if (blurredCache.size > 16) blurredCache.clear()
            blurredCache[url] = bitmap
        }
        return bitmap
    }

    private fun loadBitmap(url: String, context: Context): Bitmap? {
        return when {
            url.startsWith("file:") -> {
                val path = Uri.parse(url).path ?: return null
                BitmapFactory.decodeFile(File(path).absolutePath)
            }
            url.startsWith("content:") -> {
                context.contentResolver.openInputStream(Uri.parse(url))?.use { input ->
                    BitmapFactory.decodeStream(input)
                }
            }
            else -> {
                val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 15_000
                }
                try {
                    if (connection.responseCode !in 200..299) return null
                    connection.inputStream.use { input ->
                        BitmapFactory.decodeStream(input)
                    }
                } finally {
                    connection.disconnect()
                }
            }
        }
    }
}

/**
 * Палитра обложки конкретного URL с учётом настроек окрашивания.
 *
 * Мгновенно отдаёт запасные цвета, а после генерации — настоящие 6 стопов,
 * поэтому волна и фон плеера «оживают» сразу.
 */
@Composable
fun rememberCoverPalette(
    url: String?,
    context: Context,
    options: WaveColorOptions = WaveColorOptions(),
): List<Color> {
    val palettes by CoverColors.palettes.collectAsStateWithLifecycle()
    val key = url?.let { CoverColors.cacheKey(it, options) }
    LaunchedEffect(key) {
        if (url != null && key != null && !CoverColors.known(url, options)) {
            CoverColors.ensure(url, context, options)
        }
    }
    return key?.let { palettes[it] } ?: CoverColors.fallback
}

/** Палитра обложки трека (URL берётся из модели/локальной подмены). */
@Composable
fun rememberCoverPaletteForTrack(
    track: Track?,
    context: Context,
    options: WaveColorOptions = WaveColorOptions(),
): List<Color> {
    val url = trackCoverModel(track, context)
    return rememberCoverPalette(url, context, options)
}

/**
 * Обложка трека.
 *
 * Параллельно с загрузкой картинки вытаскивает палитру через Palette —
 * тот же принцип, что в аддоне VibeColorizer.
 */
@Composable
fun CoverArt(
    track: Track?,
    modifier: Modifier = Modifier,
    corner: Dp = 12.dp,
    boxSize: Dp = 56.dp,
    onPalette: (List<Color>) -> Unit = {},
    withPalette: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val coverUrl = trackCoverModel(track, context)

    Box(
        modifier = modifier
            .size(boxSize)
            .then(
                if (onClick != null) {
                    Modifier.clip(RoundedCornerShape(corner)).clickable(onClick = onClick)
                } else {
                    Modifier
                },
            ),
    ) {
        if (coverUrl != null) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(coverUrl)
                    .crossfade(true)
                    .build(),
                contentDescription = track?.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(boxSize)
                    .clip(RoundedCornerShape(corner)),
            )
            if (withPalette || CoverColors.cached(coverUrl) === CoverColors.fallback) {
                PaletteProbe(coverUrl, context, onPalette)
            }
        } else {
            Image(
                painter = ColorPainter(MaterialTheme.colorScheme.surfaceVariant),
                contentDescription = null,
                modifier = Modifier
                    .size(boxSize)
                    .clip(RoundedCornerShape(corner)),
            )
        }
    }
}

/** Загружает обложку как Bitmap и извлекает 6 доминирующих цветов. */
@Composable
private fun PaletteProbe(
    url: String,
    context: Context,
    onPalette: (List<Color>) -> Unit,
) {
    LaunchedEffect(url) {
        if (CoverColors.known(url)) return@LaunchedEffect
        val colors = CoverColors.ensure(url, context) ?: return@LaunchedEffect
        onPalette(colors)
    }
}

// ─── VibeColorizer: извлечение 6 стопов ────────────────────────────────
//
// Порт ключевой части аддона: выборка 160×160, квантование RGB, фильтр
// по насыщенности/светлоте, взвешенный скоринг (частота × насыщенность),
// кластеризация и раскладка цветов в порядок стопов шейдера волны.
// Дополнительно — параметры окрашивания в духе Colorize 2.

private const val BLACK_LIGHTNESS_MAX = 0.05f

private data class Hsl(val h: Float, val s: Float, val l: Float)
private data class Rgb(val r: Int, val g: Int, val b: Int)
private data class Bucket(var count: Int = 0, var sumR: Int = 0, var sumG: Int = 0, var sumB: Int = 0)
private data class ColorEntry(
    var h: Float,
    var s: Float,
    var l: Float,
    var frequency: Float,
    var count: Int,
    var weight: Float,
)

private fun rgbToHsl(r: Int, g: Int, b: Int): Hsl {
    val rf = r / 255f
    val gf = g / 255f
    val bf = b / 255f
    val max = max(rf, max(gf, bf))
    val min = min(rf, min(gf, bf))
    val l = (max + min) / 2f
    var h = 0f
    var s = 0f
    if (max != min) {
        val d = max - min
        s = if (l > 0.5f) d / (2f - max - min) else d / (max + min)
        h = when (max) {
            rf -> (gf - bf) / d + if (gf < bf) 6f else 0f
            gf -> (bf - rf) / d + 2f
            else -> (rf - gf) / d + 4f
        }
        h /= 6f
    }
    return Hsl(h * 360f, s, l)
}

private fun hslToRgb(h: Float, s: Float, l: Float): Rgb {
    val hue = ((h % 360f) + 360f) % 360f
    val sat = s.coerceIn(0f, 1f)
    val light = l.coerceIn(0f, 1f)
    val c = (1f - abs(2f * light - 1f)) * sat
    val x = c * (1f - abs((hue / 60f) % 2f - 1f))
    val m = light - c / 2f
    val (r, g, b) = when {
        hue < 60f -> Triple(c, x, 0f)
        hue < 120f -> Triple(x, c, 0f)
        hue < 180f -> Triple(0f, c, x)
        hue < 240f -> Triple(0f, x, c)
        hue < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Rgb(
        ((r + m) * 255f).toInt().coerceIn(0, 255),
        ((g + m) * 255f).toInt().coerceIn(0, 255),
        ((b + m) * 255f).toInt().coerceIn(0, 255),
    )
}

private fun normalizeHue(h: Float): Float {
    val v = h % 360f
    return if (v < 0f) v + 360f else v
}

private fun clampLightness(l: Float, options: WaveColorOptions): Float {
    val lo = min(options.outputLightnessMin, options.outputLightnessMax).coerceIn(0f, 1f)
    val hi = max(options.outputLightnessMin, options.outputLightnessMax).coerceIn(0f, 1f)
    return l.coerceIn(lo, hi)
}

/** Применяет к цвету яркость, контраст, насыщенность, сдвиг тона и ограничение светлоты. */
private fun adjustColor(h: Float, s: Float, l: Float, options: WaveColorOptions): Color {
    val hue = normalizeHue(h + options.hueShift)
    val sat = (s * options.saturation).coerceIn(0f, 1f)
    var light = l * options.brightness
    light = (light - 0.5f) * options.contrast + 0.5f
    light = clampLightness(light, options)
    val rgb = hslToRgb(hue, sat, light)
    return Color(rgb.r, rgb.g, rgb.b)
}

/** Радужная палитра из 6 стопов (режим «Радуга»). */
private fun rainbowPalette(options: WaveColorOptions): List<Color> {
    val baseHue = normalizeHue(options.hueShift)
    val baseLight = clampLightness(0.55f, options)
    return List(6) { index ->
        adjustColor(
            h = baseHue + index * 60f,
            s = (0.8f * options.saturation).coerceIn(0.25f, 1f),
            l = baseLight,
            options = options.copy(hueShift = 0f, saturation = 1f, brightness = 1f, contrast = 1f),
        )
    }
}

/**
 * Взвешенный алгоритм VibeColorizer (`colorAlgorithm: "weight"`):
 * частота × (0.5 + насыщенность × 0.5).
 *
 * Частые насыщенные цвета получают больший вес, но, в отличие от
 * hue-priority, никакой оттенок не имеет врождённого преимущества.
 * Чёрный (l <= 0.05) исключён.
 */
private fun weightedScore(s: Float, l: Float, frequency: Float): Float {
    if (l <= BLACK_LIGHTNESS_MAX) return -Float.MAX_VALUE
    return frequency * (0.5f + s * 0.5f)
}

private fun quantizeChannel(v: Int, step: Float): Int =
    min(255, (floor(v / step) * step + step / 2f).toInt())

private fun extractVibeColors(
    bitmap: Bitmap,
    options: WaveColorOptions = WaveColorOptions(),
): List<Color> {
    if (options.mode == "rainbow") return rainbowPalette(options)

    val size = 160
    val scaled = Bitmap.createScaledBitmap(bitmap, size, size, true)
    val pixels = IntArray(size * size)
    scaled.getPixels(pixels, 0, size, 0, 0, size, size)
    if (scaled !== bitmap) scaled.recycle()

    val level = 8
    val step = 256f / level
    val histogram = HashMap<Int, Bucket>()
    var accepted = 0
    val minSat = options.minSaturation.coerceIn(0f, 1f)
    val minLight = options.minLightness.coerceIn(0f, 1f)
    val maxLight = options.maxLightness.coerceIn(0f, 1f)

    for (pixel in pixels) {
        val alpha = (pixel ushr 24) and 0xFF
        if (alpha < 125) continue
        val r = (pixel shr 16) and 0xFF
        val g = (pixel shr 8) and 0xFF
        val b = pixel and 0xFF
        val hsl = rgbToHsl(r, g, b)
        if (hsl.s < minSat) continue
        if (hsl.l < minLight || hsl.l > maxLight) continue
        if (hsl.s < 0.01f) continue
        if (hsl.l <= BLACK_LIGHTNESS_MAX) continue

        val key = (quantizeChannel(r, step) shl 16) or
            (quantizeChannel(g, step) shl 8) or
            quantizeChannel(b, step)
        val bucket = histogram.getOrPut(key) { Bucket() }
        bucket.count++
        bucket.sumR += r
        bucket.sumG += g
        bucket.sumB += b
        accepted++
    }

    if (accepted == 0) {
        // Серо-чёрная обложка или слишком строгие пороги: волна всё равно
        // должна быть цветной, поэтому берём средний цвет и раскладываем его.
        var r = 0L
        var g = 0L
        var b = 0L
        var count = 0
        for (pixel in pixels) {
            if (((pixel ushr 24) and 0xFF) < 125) continue
            r += (pixel shr 16) and 0xFF
            g += (pixel shr 8) and 0xFF
            b += pixel and 0xFF
            count++
        }
        if (count == 0) return emptyList()
        val hsl = rgbToHsl((r / count).toInt(), (g / count).toInt(), (b / count).toInt())
        val avg = adjustColor(hsl.h, hsl.s, hsl.l, options)
        return List(6) { avg }
    }

    val entries = histogram.values.map { bucket ->
        val r = bucket.sumR / bucket.count
        val g = bucket.sumG / bucket.count
        val b = bucket.sumB / bucket.count
        val hsl = rgbToHsl(r, g, b)
        val frequency = bucket.count.toFloat() / accepted
        ColorEntry(
            h = hsl.h,
            s = hsl.s,
            l = hsl.l,
            frequency = frequency,
            count = bucket.count,
            weight = weightedScore(hsl.s, hsl.l, frequency),
        )
    }.sortedByDescending { it.weight }

    val clusters = mutableListOf<ColorEntry>()
    for (entry in entries) {
        val cluster = clusters.firstOrNull { c ->
            val dh = min(abs(entry.h - c.h), 360f - abs(entry.h - c.h))
            dh <= 30f && abs(entry.s - c.s) <= 0.25f && abs(entry.l - c.l) <= 0.25f
        }
        if (cluster == null) {
            clusters += entry.copy()
        } else {
            val total = cluster.count + entry.count
            cluster.h = (cluster.h * cluster.count + entry.h * entry.count) / total
            cluster.s = (cluster.s * cluster.count + entry.s * entry.count) / total
            cluster.l = (cluster.l * cluster.count + entry.l * entry.count) / total
            cluster.count = total
            cluster.frequency = total.toFloat() / accepted
            cluster.weight = weightedScore(
                cluster.s,
                cluster.l,
                cluster.frequency,
            )
        }
    }

    val top = clusters.sortedByDescending { it.weight }.take(6)
    if (top.isEmpty()) return emptyList()

    // prepareColor: saturationBoost = 1.1, затем коррекция Colorize-параметрами.
    val prepared = top.map { entry ->
        adjustColor(
            h = entry.h,
            s = (entry.s * 1.1f).coerceIn(0f, 1f),
            l = entry.l,
            options = options,
        )
    }

    // Режим «один цвет»: доминирующий цвет обложки во все шесть стопов.
    if (options.mode == "single") {
        return List(6) { prepared[0] }
    }

    // STOP_PRIORITY: topStart, middleStart, bottomStart, topEnd, middleEnd, bottomEnd.
    return when (prepared.size) {
        1 -> List(6) { prepared[0] }
        2 -> listOf(prepared[0], prepared[1], prepared[0], prepared[0], prepared[1], prepared[0])
        3 -> listOf(prepared[0], prepared[1], prepared[2], prepared[0], prepared[1], prepared[2])
        else -> List(6) { prepared[it.coerceAtMost(prepared.lastIndex)] }
    }
}

/**
 * Полноразмерная обложка с размытием и палитрой — фон полноэкранного плеера.
 *
 * Размытие делается программно (уменьшение битмапы с билинейной фильтрацией),
 * а не через `Modifier.blur`: RenderEffect на части устройств/API не рисовал
 * слой с AsyncImage, и фон выглядел сплошным тёмным. Здесь же используется
 * тот же источник обложки, что у мини-обложки и медиа-уведомления, поэтому
 * локальные подмены обложки тоже видны на фоне.
 */
@Composable
fun BlurredCoverBackground(
    track: Track?,
    modifier: Modifier = Modifier,
    /** "color" — фолбэк только цветом; "cover" — цвет + низкокачественная размытая обложка, если доступна. */
    fallback: String = "color",
) {
    val context = LocalContext.current
    // Полноразмерная обложка (до 1000 px) для аппаратного размытия: в отличие
    // от программного уменьшения до 128 px, она остаётся детализированной
    // и не выглядит «мылом».
    val coverUrl = trackCoverModel(track, context, 1000)
    val palette = rememberCoverPaletteForTrack(track, context)

    Box(
        modifier = modifier
            .background(Color(0xFF0A0A0A))
            .background(
                Brush.verticalGradient(
                    listOf(
                        palette.first().copy(alpha = 0.55f),
                        Color(0xFF0A0A0A),
                    ),
                ),
            ),
    ) {
        if (coverUrl != null) {
            if (Build.VERSION.SDK_INT >= 31) {
                // Прежнее поведение: полноразмерная обложка под RenderEffect-размытием.
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(coverUrl)
                        .crossfade(true)
                        .build(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .blur(80.dp)
                        .scale(1.6f)
                        .fillMaxSize(),
                )
            } else if (fallback == "cover") {
                // На API < 31 аппаратного размытия нет: показываем заранее
                // размытую обложку низкого разрешения, если она доступна.
                var blurred by remember(coverUrl) { mutableStateOf<ImageBitmap?>(null) }
                LaunchedEffect(coverUrl) {
                    blurred = CoverColors.blurred(coverUrl, context)
                }
                blurred?.let { bitmap ->
                    Image(
                        bitmap = bitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        // Затемняющая вуаль: текст и элементы управления остаются читаемыми.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f)),
        )
    }
}
