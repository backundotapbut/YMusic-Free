package com.ymusicfree.lyrics

import com.ymusicfree.data.Http
import com.ymusicfree.data.YandexApi
import com.ymusicfree.data.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import kotlin.math.abs

/** Строка синхронизированного текста. */
data class LyricLine(val timeMs: Long, val text: String)

/** Текст песни с возможностью синхронизации. */
data class Lyrics(
    val trackId: String,
    val source: String,
    val plain: String,
    val synced: Boolean,
    val lines: List<LyricLine> = emptyList(),
) {
    /** Активная строка для позиции воспроизведения. */
    fun activeLine(positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        // Бинарный поиск последней строки, время которой <= positionMs.
        // Строки отсортированы по времени при разборе LRC.
        var lo = 0
        var hi = lines.size - 1
        var result = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].timeMs <= positionMs) {
                result = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return result
    }

    companion object {
        /**
         * Разбор LRC: метки времени вида `[mm:ss]`, `[mm:ss.xx]`, `[mm:ss.xxx]`,
         * `[mm:ss:xx]`. В одной строке может быть несколько меток — тогда строка
         * повторяется для каждого времени. Всё остальное (теги `[ar:...]` и т.п.)
         * игнорируется.
         */
        fun parseLrc(text: String, trackId: String = "", source: String = "lrc"): Lyrics {
            val sourceText = text.trim()
            if (sourceText.isEmpty() || sourceText.equals("null", ignoreCase = true)) {
                return Lyrics(trackId, source, "", synced = false)
            }
            val lines = mutableListOf<LyricLine>()
            for (raw in text.lineSequence()) {
                val tags = LRC_TIME_TAG.findAll(raw).toList()
                if (tags.isEmpty()) continue
                // В enhanced-LRC внутри строки бывают словесные метки <mm:ss.xx> —
                // они не часть текста песни.
                val content = raw.substring(tags.last().range.last + 1)
                    .replace(LRC_WORD_TAG, "")
                    .trim()
                for (tag in tags) {
                    val time = parseLrcTime(tag)
                    if (content.isNotEmpty() || lines.isNotEmpty()) {
                        lines.add(LyricLine(time, content))
                    }
                }
            }
            val sorted = lines.sortedBy { it.timeMs }
            return if (sorted.isEmpty()) {
                Lyrics(trackId, source, text.trim(), synced = false)
            } else {
                Lyrics(
                    trackId = trackId,
                    source = source,
                    plain = sorted.joinToString("\n") { it.text },
                    synced = true,
                    lines = sorted,
                )
            }
        }

        private fun parseLrcTime(match: MatchResult): Long {
            val minutes = match.groupValues[1].toLongOrNull() ?: 0L
            val seconds = match.groupValues[2].toLongOrNull() ?: 0L
            val fraction = match.groupValues[3]
            val millis = when (fraction.length) {
                0 -> 0L
                1 -> (fraction.toLongOrNull() ?: 0L) * 100L
                2 -> (fraction.toLongOrNull() ?: 0L) * 10L
                else -> fraction.take(3).toLongOrNull() ?: 0L
            }
            return (minutes * 60L + seconds) * 1000L + millis
        }
    }
}

private val LRC_TIME_TAG = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
private val LRC_WORD_TAG = Regex("<\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?>")

/** Человекочитаемое название сервиса-источника текста. */
fun lyricsSourceLabel(source: String): String = when (source.lowercase()) {
    "yandex" -> "Яндекс Музыка"
    "lrclib" -> "LRCLIB"
    "genius" -> "Genius"
    "musixmatch" -> "Musixmatch"
    else -> source.replaceFirstChar { it.uppercase() }
}

/**
 * Тексты песен из нескольких источников.
 *
 * Порядок по умолчанию: LRCLIB (название+автор) → Яндекс.Музыка (LRC, синхронизированный) → Genius.
 * Порядок настраивается в настройках.
 *
 * Синхронизированный текст всегда приоритетнее обычного: если первый источник
 * вернул только plain-текст, продолжаем искать synced в остальных, а plain
 * держим как запасной вариант.
 */
class LyricsRepository(
    private val api: YandexApi,
    private val geniusToken: String? = null,
) {
    sealed interface Result {
        data class Found(val lyrics: Lyrics) : Result
        data object NotFound : Result
        data class Failed(val message: String) : Result
    }

    suspend fun lyrics(
        track: Track,
        preferredSource: String = "auto",
    ): Result {
        val order = when (preferredSource) {
            "yandex" -> listOf("yandex", "lrclib", "genius")
            "lrclib" -> listOf("lrclib", "yandex", "genius")
            "genius" -> listOf("genius", "yandex", "lrclib")
            else -> listOf("lrclib", "yandex", "genius")
        }
        var plainFallback: Lyrics? = null
        for (source in order) {
            val candidate = when (source) {
                "yandex" -> fromYandex(track)
                "lrclib" -> fromLrclib(track)
                "genius" -> fromGenius(track)
                else -> null
            } ?: continue
            if (!isUsable(candidate)) continue
            if (candidate.synced && candidate.lines.isNotEmpty()) {
                return Result.Found(candidate)
            }
            if (plainFallback == null) plainFallback = candidate
        }
        return plainFallback?.let { Result.Found(it) } ?: Result.NotFound
    }

    private fun isUsable(lyrics: Lyrics): Boolean {
        val plain = lyrics.plain.trim()
        return plain.isNotEmpty() && !plain.equals("null", ignoreCase = true)
    }

    private suspend fun fromYandex(track: Track): Lyrics? = withContext(Dispatchers.IO) {
        val info = runCatching { api.lyricsInfo(track.id) }.getOrNull() ?: return@withContext null
        if (info.downloadUrl.isBlank()) return@withContext null
        // Ссылка уже подписана; скачиваем текст.
        val raw = runCatching { api.lyricsText(info.downloadUrl) }.getOrNull() ?: return@withContext null
        val text = raw.sanitized() ?: return@withContext null
        // Яндекс отдаёт LRC при format=LRC; если меток нет — обычный текст.
        Lyrics.parseLrc(text, track.id, source = "yandex")
    }

    /** Иногда сервер отдаёт строку "null" или пустые обёртки — это не текст песни. */
    private fun String.sanitized(): String? {
        val value = trim()
        if (value.isEmpty()) return null
        if (value.equals("null", ignoreCase = true)) return null
        if (value == "\"null\"") return null
        if (value.startsWith("<") && value.endsWith(">") && value.length < 16) return null
        return value
    }

    private suspend fun fromLrclib(track: Track): Lyrics? = withContext(Dispatchers.IO) {
        val artist = track.artists.firstOrNull()?.name ?: return@withContext null
        val title = track.title
        val duration = track.durationSec

        // Пробуем разные варианты исполнителя: полный список, каждого по отдельности,
        // и перестановку — у разных источников разный порядок артистов.
        val artistVariants = mutableListOf<String>()
        artistVariants.add(track.artists.map { it.name }.joinToString(", "))
        track.artists.forEach { a -> artistVariants.add(a.name) }
        if (track.artists.size > 1) {
            artistVariants.add(track.artists.reversed().map { it.name }.joinToString(", "))
        }

        var plainFallback: Lyrics? = null
        for (a in artistVariants.distinct()) {
            val url = buildString {
                append("https://lrclib.net/api/get?")
                append("artist_name=").append(a.encode())
                append("&track_name=").append(title.encode())
                if (duration > 0) {
                    append("&duration=").append(duration)
                }
            }
            val text = get(url) ?: continue
            val json = runCatching { JSONObject(text) }.getOrNull() ?: continue
            val candidate = parseLrclibEntry(json, track) ?: continue
            if (candidate.synced && candidate.lines.isNotEmpty()) return@withContext candidate
            if (plainFallback == null) plainFallback = candidate
        }

        // Точный запрос не нашёл synced (или вовсе ничего) — пробуем поиск
        // LRCLIB и выбираем наиболее близкий по длительности вариант.
        val fromSearch = searchLrclib(track)
        if (fromSearch != null) {
            if (fromSearch.synced && fromSearch.lines.isNotEmpty()) return@withContext fromSearch
            if (plainFallback == null) plainFallback = fromSearch
        }
        return@withContext plainFallback
    }

    private fun parseLrclibEntry(json: JSONObject, track: Track): Lyrics? {
        val synced = json.optString("syncedLyrics").ifBlank { null }?.sanitized()
        val plain = json.optString("plainLyrics").ifBlank { synced }?.sanitized()
        if (synced.isNullOrBlank() && plain.isNullOrBlank()) return null
        return if (!synced.isNullOrBlank()) {
            Lyrics.parseLrc(synced, track.id, source = "lrclib")
        } else if (!plain.isNullOrBlank()) {
            Lyrics(track.id, "lrclib", plain, synced = false)
        } else {
            null
        }
    }

    private suspend fun searchLrclib(track: Track): Lyrics? = withContext(Dispatchers.IO) {
        val artist = track.artists.firstOrNull()?.name ?: return@withContext null
        val url = buildString {
            append("https://lrclib.net/api/search?")
            append("track_name=").append(track.title.encode())
            append("&artist_name=").append(artist.encode())
        }
        val body = get(url) ?: return@withContext null
        val array = runCatching { JSONArray(body) }.getOrNull() ?: return@withContext null

        data class Candidate(val json: JSONObject, val hasSynced: Boolean, val diffMs: Long)

        val candidates = mutableListOf<Candidate>()
        for (i in 0 until array.length()) {
            val json = array.optJSONObject(i) ?: continue
            val synced = json.optString("syncedLyrics").ifBlank { null }?.sanitized()
            val plain = json.optString("plainLyrics").ifBlank { synced }?.sanitized()
            if (synced.isNullOrBlank() && plain.isNullOrBlank()) continue
            val durationSec = json.optLong("duration", 0L)
            val diff = if (track.durationMs > 0 && durationSec > 0) {
                abs(durationSec * 1000L - track.durationMs)
            } else {
                Long.MAX_VALUE
            }
            candidates += Candidate(json, !synced.isNullOrBlank(), diff)
        }
        if (candidates.isEmpty()) return@withContext null

        // Синхронизированный вариант берём только при приемлемом совпадении
        // длительности (±10 с), иначе легко получить текст другой версии.
        val withinDuration = candidates.filter { it.diffMs == Long.MAX_VALUE || it.diffMs <= 10_000L }
        val bestSynced = withinDuration.filter { it.hasSynced }.minByOrNull { it.diffMs }
        val bestAny = bestSynced
            ?: withinDuration.minByOrNull { it.diffMs }
            ?: candidates.minByOrNull { it.diffMs }
        parseLrclibEntry(bestAny?.json ?: return@withContext null, track)
    }

    private suspend fun fromGenius(track: Track): Lyrics? = withContext(Dispatchers.IO) {
        val token = geniusToken ?: return@withContext null
        val query = "${track.artists.firstOrNull()?.name ?: ""} ${track.title}".trim()
        val searchUrl = "https://api.genius.com/search?q=${query.encode()}"
        val searchBody = get(searchUrl, mapOf("Authorization" to "Bearer $token")) ?: return@withContext null
        val searchJson = runCatching { JSONObject(searchBody) }.getOrNull() ?: return@withContext null
        val hits = searchJson.optJSONObject("response")?.optJSONArray("hits") ?: return@withContext null
        if (hits.length() == 0) return@withContext null
        val apiPath = hits.getJSONObject(0).optJSONObject("result")?.optString("api_path") ?: return@withContext null
        val songBody = get("https://api.genius.com$apiPath", mapOf("Authorization" to "Bearer $token")) ?: return@withContext null
        val songJson = runCatching { JSONObject(songBody) }.getOrNull() ?: return@withContext null
        val song = songJson.optJSONObject("response")?.optJSONObject("song") ?: return@withContext null
        // Genius не отдаёт синхронизированные метки: только текст.
        val html = song.optJSONObject("description")?.optString("html") ?: return@withContext null
        val plain = html.replace(Regex("<[^>]*>"), "").trim().sanitized() ?: return@withContext null
        if (plain.isBlank()) return@withContext null
        Lyrics(track.id, "genius", plain, synced = false)
    }

    private fun get(url: String, headers: Map<String, String> = emptyMap()): String? = try {
        val builder = Request.Builder().url(url).header("User-Agent", "YMusicFree/0.1.0 (Android)")
        headers.forEach { (key, value) -> builder.header(key, value) }
        Http.client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) null else response.body?.string()
        }
    } catch (error: IOException) {
        null
    }

    private fun String.encode(): String =
        java.net.URLEncoder.encode(this, "UTF-8")
}
