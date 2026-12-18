package com.ymusicfree.lyrics

import com.ymusicfree.data.Http
import com.ymusicfree.data.YandexApi
import com.ymusicfree.data.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException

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
        var index = -1
        for (i in lines.indices) {
            if (lines[i].timeMs <= positionMs) index = i else break
        }
        return index
    }

    companion object {
        /** Разбор LRC: [mm:ss.xx] текст. */
        fun parseLrc(text: String, trackId: String = "", source: String = "lrc"): Lyrics {
            val sourceText = text.trim()
            if (sourceText.isEmpty() || sourceText.equals("null", ignoreCase = true)) {
                return Lyrics(trackId, source, "", synced = false)
            }
            val lines = mutableListOf<LyricLine>()
            for (raw in text.lineSequence()) {
                val match = LRC_PATTERN.find(raw) ?: continue
                val minutes = match.groupValues[1].toLong()
                val seconds = match.groupValues[2].toDouble()
                val time = ((minutes * 60 + seconds) * 1000).toLong()
                val content = raw.substring(match.range.last + 1).trim()
                if (content.isNotEmpty() || lines.isNotEmpty()) {
                    lines.add(LyricLine(time, content))
                }
            }
            val sorted = lines.sortedBy { it.timeMs }
            return if (sorted.isEmpty()) {
                Lyrics(trackId, source, text.trim(), synced = false)
            } else {
                Lyrics(trackId, source, sorted.joinToString("\n") { it.text }, synced = true, lines = sorted)
            }
        }
    }
}

private val LRC_PATTERN = Regex("\\[(\\d+):(\\d+.\\d+)]")

/**
 * Тексты песен из нескольких источников.
 *
 * Порядок по умолчанию: LRCLIB (название+автор) → Яндекс.Музыка (LRC, синхронизированный) → Genius.
 * Порядок настраивается в настройках.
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
        for (source in order) {
            when (source) {
                "yandex" -> {
                    val fromYandex = fromYandex(track)
                    if (fromYandex != null) return Result.Found(fromYandex)
                }

                "lrclib" -> {
                    val fromLrclib = fromLrclib(track)
                    if (fromLrclib != null) return Result.Found(fromLrclib)
                }

                "genius" -> {
                    val fromGenius = fromGenius(track)
                    if (fromGenius != null) return Result.Found(fromGenius)
                }
            }
        }
        return Result.NotFound
    }

    private suspend fun fromYandex(track: Track): Lyrics? = withContext(Dispatchers.IO) {
        val info = runCatching { api.lyricsInfo(track.id) }.getOrNull() ?: return@withContext null
        // Ссылка уже подписана; скачиваем текст.
        val raw = runCatching { api.lyricsText(info.download_url) }.getOrNull() ?: return@withContext null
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
            val synced = json.optString("syncedLyrics").ifBlank { null }?.sanitized()
            val plain = json.optString("plainLyrics").ifBlank { synced }?.sanitized()
            if (plain.isNullOrBlank()) continue
            return@withContext if (synced != null) {
                Lyrics.parseLrc(synced, track.id, source = "lrclib")
            } else {
                Lyrics(track.id, "lrclib", plain, synced = false)
            }
        }
        return@withContext null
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