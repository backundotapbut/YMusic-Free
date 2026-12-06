package com.ymusicfree.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.ymusicfree.data.YandexApi
import com.ymusicfree.data.model.Track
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
import kotlin.math.sqrt

object CoverColors {
    /** Запасные цвета: тёплый жёлтый + фиолетовый Яндекс.Музыки. */
    val fallback = listOf(Color(0xFFFFDB4D), Color(0xFFFF6B81))

    private val _palettes = MutableStateFlow<Map<String, List<Color>>>(emptyMap())
    val palettes: StateFlow<Map<String, List<Color>>> = _palettes.asStateFlow()

    // Одну и ту же обложку не качаем дважды (главная + мини-плеер).
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val failed = ConcurrentHashMap.newKeySet<String>()

    fun cached(url: String?): List<Color> = url?.let { _palettes.value[it] } ?: fallback

    fun known(url: String?): Boolean = url != null && _palettes.value.containsKey(url)

    fun put(url: String, colors: List<Color>) {
        if (_palettes.value[url] == colors) return
        _palettes.value = _palettes.value + (url to colors)
    }

    /**
     * Гарантирует палитру для URL: скачивает обложку и считает 6 стопов
     * по алгоритму VibeColorizer. Возвращает null, если цветов нет.
     */
    suspend fun ensure(url: String, context: android.content.Context): List<Color>? {
        _palettes.value[url]?.let { return it }
        if (url in failed || !inFlight.add(url)) return null
        return try {
            val colors = withContext(Dispatchers.IO) { downloadAndExtract(url, context) }
            if (colors.isNullOrEmpty()) {
                failed.add(url)
                null
            } else {
                put(url, colors)
                colors
            }
        } finally {
            inFlight.remove(url)
        }
    }

    private fun downloadAndExtract(url: String, context: android.content.Context): List<Color>? = runCatching {
        // Локальная подмена обложки: читаем файл напрямую, HttpURLConnection
        // не умеет file://.
        if (url.startsWith("file:")) {
            val path = Uri.parse(url).path ?: return@runCatching null
            val bitmap = BitmapFactory.decodeFile(File(path).absolutePath) ?: return@runCatching null
            return@runCatching extractVibeColors(bitmap)
        }
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 15_000
        }
        connection.inputStream.use { input ->
            val bitmap = BitmapFactory.decodeStream(input) ?: return@runCatching null
            extractVibeColors(bitmap)
        }
    }.getOrNull()
}

/**
 * Палитра обложки конкретного URL.
 *
 * Мгновенно отдаёт запасные цвета, а после генерации — настоящие 6 стопов,
 * поэтому волна и фон плеера «оживают» сразу.
 */
@Composable
fun rememberCoverPalette(url: String?, context: android.content.Context): List<Color> {
    val palettes by CoverColors.palettes.collectAsStateWithLifecycle()
    LaunchedEffect(url) {
        if (url != null && !CoverColors.known(url)) CoverColors.ensure(url, context)
    }
    return url?.let { palettes[it] } ?: CoverColors.fallback
}

/** Палитра обложки трека (URL берётся из модели). */
@Composable
fun rememberCoverPaletteForTrack(track: Track?, context: android.content.Context): List<Color> {
    val url = track?.cover?.let { YandexApi.coverUrl(it) }
    return rememberCoverPalette(url, context)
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
) {
    val context = LocalContext.current
    val coverUrl = track?.cover?.let { YandexApi.coverUrl(it) }

    Box(modifier = modifier.size(boxSize)) {
        if (coverUrl != null) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(coverUrl)
                    .crossfade(true)
                    .build(),
                contentDescription = track.title,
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
                painter = ColorPainter(Color(0xFF2A2A33)),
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
    context: android.content.Context,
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
// по насыщенности/светлоте, hue-priority скоринг, кластеризация и
// раскладка цветов в порядок стопов шейдера волны.

private const val BLACK_LIGHTNESS_MAX = 0.05f
private const val NEUTRAL_SAT_THRESHOLD = 0.12f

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

private fun inHueRange(h: Float, start: Float, end: Float): Boolean {
    val nh = normalizeHue(h)
    return if (start <= end) nh in start..end else nh >= start || nh <= end
}

/** Тот же hue-priority, что в VibeColorizer: тёплые → зелёные → остальные. */
private fun huePriorityScore(h: Float, s: Float, l: Float, frequency: Float): Float {
    if (l <= BLACK_LIGHTNESS_MAX) return -Float.MAX_VALUE
    val hueBoost = when {
        inHueRange(h, 15f, 60f) -> 2.5f
        inHueRange(h, 60f, 180f) -> 1.2f
        else -> 0.5f
    }
    val satWeight = if (s > NEUTRAL_SAT_THRESHOLD) 1f + s * 1.5f else 0.6f
    val freqWeight = sqrt(frequency) * 0.8f
    return (0.5f + hueBoost) * satWeight * (1f + freqWeight)
}

private fun quantizeChannel(v: Int, step: Float): Int =
    min(255, (floor(v / step) * step + step / 2f).toInt())

private fun extractVibeColors(bitmap: Bitmap): List<Color> {
    val size = 160
    val scaled = Bitmap.createScaledBitmap(bitmap, size, size, true)
    val pixels = IntArray(size * size)
    scaled.getPixels(pixels, 0, size, 0, 0, size, size)
    if (scaled !== bitmap) scaled.recycle()

    val level = 8
    val step = 256f / level
    val histogram = HashMap<Int, Bucket>()
    var accepted = 0

    for (pixel in pixels) {
        val alpha = (pixel ushr 24) and 0xFF
        if (alpha < 125) continue
        val r = (pixel shr 16) and 0xFF
        val g = (pixel shr 8) and 0xFF
        val b = pixel and 0xFF
        val hsl = rgbToHsl(r, g, b)
        if (hsl.s < 0.05f) continue
        if (hsl.l < 0.03f || hsl.l > 0.98f) continue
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
        // Серо-чёрная обложка: волна всё равно должна быть цветной,
        // поэтому берём средний цвет и раскладываем его во все стопы.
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
        val avg = Color((r / count).toInt(), (g / count).toInt(), (b / count).toInt())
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
            weight = huePriorityScore(hsl.h, hsl.s, hsl.l, frequency),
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
            cluster.weight = huePriorityScore(
                cluster.h,
                cluster.s,
                cluster.l,
                cluster.frequency,
            )
        }
    }

    val top = clusters.sortedByDescending { it.weight }.take(6)
    if (top.isEmpty()) return emptyList()

    // prepareColor: saturationBoost = 1.1, hueRotation = 0, lightnessBoost = 1.
    val prepared = top.map { entry ->
        val rgb = hslToRgb(
            normalizeHue(entry.h),
            (entry.s * 1.1f).coerceIn(0f, 1f),
            entry.l.coerceIn(0f, 1f),
        )
        Color(rgb.r, rgb.g, rgb.b)
    }

    // STOP_PRIORITY: topStart, middleStart, bottomStart, topEnd, middleEnd, bottomEnd.
    return when (prepared.size) {
        1 -> List(6) { prepared[0] }
        2 -> listOf(prepared[0], prepared[1], prepared[0], prepared[0], prepared[1], prepared[0])
        3 -> listOf(prepared[0], prepared[1], prepared[2], prepared[0], prepared[1], prepared[2])
        else -> List(6) { prepared[it.coerceAtMost(prepared.lastIndex)] }
    }
}

/** Полноразмерная обложка с размытием и палитрой — фон полноэкранного плеера. */
@Composable
fun BlurredCoverBackground(
    track: Track?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val coverUrl = track?.cover?.let { YandexApi.coverUrl(it, 600) }
    val palette = rememberCoverPaletteForTrack(track, context)

    Box(
        modifier = modifier
            .background(Color(0xFF0B0B0F))
            .background(
                Brush.verticalGradient(
                    listOf(
                        palette.first().copy(alpha = 0.55f),
                        Color(0xFF0B0B0F),
                    ),
                ),
            ),
    ) {
        if (coverUrl != null) {
            val blurModifier = if (Build.VERSION.SDK_INT >= 31) {
                Modifier.blur(80.dp).scale(1.6f)
            } else {
                Modifier
            }
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(coverUrl)
                    .crossfade(true)
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = blurModifier.fillMaxSize(),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f)),
        )
    }
}