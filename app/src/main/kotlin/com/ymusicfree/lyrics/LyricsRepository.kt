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

/** Одно слово (или пробельный фрагмент) с меткой времени для пословной синхронизации. */
data class LyricWord(
    val text: String,
    val startMs: Long,
    val endMs: Long? = null,
)

/** Строка синхронизированного текста. */
data class LyricLine(
    val timeMs: Long,
    val text: String,
    val endMs: Long? = null,
    /** Слова строки с метками времени; пусто, если пословной синхронизации нет. */
    val words: List<LyricWord> = emptyList(),
)

/** Текст песни с возможностью синхронизации (по строкам и, если есть, по словам). */
data class Lyrics(
    val trackId: String,
    val source: String,
    val plain: String,
    val synced: Boolean,
    val lines: List<LyricLine> = emptyList(),
) {
    /** Есть ли пословная синхронизация (сейчас приходит только из LRCLIB). */
    val wordSynced: Boolean get() = lines.any { it.words.isNotEmpty() }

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

    /**
     * Индекс последнего слова, которое уже началось к [positionMs], внутри строки
     * [lineIndex]; -1, если слов нет или ни одно ещё не началось.
     */
    fun activeWord(lineIndex: Int, positionMs: Long): Int {
        val line = lines.getOrNull(lineIndex) ?: return -1
        if (line.words.isEmpty()) return -1
        var result = -1
        for (i in line.words.indices) {
            if (line.words[i].startMs <= positionMs) result = i else break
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

        /**
         * Разбор пословно-синхронизированного файла LRCLIB (поле `lyricsfile`, формат YAML):
         *
         * ```
         * lines:
         * - text: Давалке МСК стреляю сиги — ковбой
         *   start_ms: 4030
         *   end_ms: 6910
         *   words:
         *   - text: 'Давалке '
         *     start_ms: 4030
         *   ...
         * ```
         *
         * Строки с `words` получают пословные метки; строки без них — обычную
         * построчную синхронизацию по `start_ms`/`end_ms`. Блок `plain: |-` в конце
         * файла (и прочие ключи верхнего уровня) игнорируется. Если строк нет —
         * возвращается null, и вызывающий код использует `syncedLyrics` (LRC).
         */
        fun parseLyricsFile(
            text: String,
            trackId: String = "",
            source: String = "lrclib",
        ): Lyrics? {
            val lines = ArrayList<LyricLine>()
            var inLines = false
            var lineText: String? = null
            var lineStart: Long? = null
            var lineEnd: Long? = null
            val lineWords = ArrayList<LyricWord>()
            var wordText: String? = null
            var wordStart: Long? = null

            fun flushWord() {
                val wt = wordText ?: return
                val ws = wordStart
                if (ws != null && wt.isNotEmpty()) lineWords += LyricWord(wt, ws)
                wordText = null
                wordStart = null
            }

            fun flushLine() {
                flushWord()
                val textValue = lineText
                val start = lineStart
                if (textValue != null && start != null) {
                    lines += LyricLine(
                        timeMs = start,
                        text = textValue,
                        endMs = lineEnd,
                        words = lineWords.toList(),
                    )
                }
                lineText = null
                lineStart = null
                lineEnd = null
                lineWords.clear()
            }

            for (raw in text.lineSequence()) {
                val row = raw.trimEnd('\r')
                if (!inLines) {
                    if (row.trim() == "lines:") inLines = true
                    continue
                }
                if (row.isBlank()) continue
                // Новый ключ верхнего уровня (`plain: |-` и т. п.) — список строк закончился.
                if (!row[0].isWhitespace() && !row.startsWith("-")) break
                val trimmed = row.trimStart()
                val indent = row.length - trimmed.length
                when {
                    trimmed.startsWith("- text:") -> {
                        val value = yamlScalar(trimmed.removePrefix("- text:").trim())
                        if (indent >= 2) {
                            // Слово внутри строки.
                            flushWord()
                            wordText = value
                        } else {
                            flushLine()
                            lineText = value
                        }
                    }
                    trimmed.startsWith("start_ms:") -> {
                        val ms = trimmed.removePrefix("start_ms:").trim().toLongOrNull() ?: continue
                        if (wordText != null) wordStart = ms else if (indent <= 2) lineStart = ms
                    }
                    trimmed.startsWith("end_ms:") -> {
                        val ms = trimmed.removePrefix("end_ms:").trim().toLongOrNull() ?: continue
                        if (wordText != null) {
                            val wt = wordText
                            val ws = wordStart
                            if (wt != null && ws != null) lineWords += LyricWord(wt, ws, ms)
                            wordText = null
                            wordStart = null
                        } else if (indent <= 2) {
                            lineEnd = ms
                        }
                    }
                }
            }
            flushLine()
            if (lines.isEmpty()) return null
            val sorted = lines.sortedBy { it.timeMs }
            return Lyrics(
                trackId = trackId,
                source = source,
                plain = sorted.joinToString("\n") { it.text },
                synced = true,
                lines = sorted,
            )
        }

        /** Скаляр YAML: `'...'` (с `''` внутри), `"..."` или обычный текст. */
        private fun yamlScalar(raw: String): String {
            val value = raw.trim()
            if (value.length >= 2 && value.startsWith("'") && value.endsWith("'")) {
                return value.substring(1, value.length - 1).replace("''", "'")
            }
            if (value.length >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                return value.substring(1, value.length - 1)
                    .replace("\\\"", "\"")
                    .replace("\\n", "\n")
                    .replace("\\\\", "\\")
            }
            return value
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
    "zvonko" -> "Zvonko Digital"
    else -> source.replaceFirstChar { it.uppercase() }
}

/**
 * Тексты песен из нескольких источников.
 *
 * Порядок по умолчанию: LRCLIB (название+автор) → Musixmatch (через Яндекс.Музыку) →
 * Яндекс.Музыка (LRC, синхронизированный) → Genius. Порядок настраивается в настройках.
 *
 * Синхронизированный текст всегда приоритетнее обычного, а пословная синхронизация
 * (LRCLIB) приоритетнее построчной: если источник вернул только plain-текст или
 * построчный LRC, продолжаем искать слова в остальных источниках, а найденное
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
            "yandex" -> listOf("yandex", "lrclib", "musixmatch", "genius")
            "musixmatch" -> listOf("musixmatch", "lrclib", "zvonko", "yandex", "genius")
            "zvonko" -> listOf("zvonko", "lrclib", "musixmatch", "yandex", "genius")
            "lrclib" -> listOf("lrclib", "musixmatch", "zvonko", "yandex", "genius")
            "genius" -> listOf("genius", "lrclib", "musixmatch", "zvonko", "yandex")
            else -> listOf("lrclib", "musixmatch", "zvonko", "yandex", "genius")
        }
        var plainFallback: Lyrics? = null
        var syncedFallback: Lyrics? = null
        // Яндекс отдаёт текст один раз вместе с правообладателем (major):
        // Musixmatch, Zvonko Digital или сам Яндекс. Поэтому запрос к Яндексу
        // делаем один раз, а источники musixmatch/zvonko/yandex — это фильтры
        // по полю major одного и того же ответа.
        var yandexFetched = false
        var yandexValue: Lyrics? = null
        suspend fun yandexOnce(): Lyrics? {
            if (!yandexFetched) {
                yandexFetched = true
                yandexValue = fromYandex(track)
            }
            return yandexValue
        }
        val loaded = HashMap<String, Lyrics?>()
        suspend fun load(source: String): Lyrics? {
            if (loaded.containsKey(source)) return loaded[source]
            val value = when (source) {
                "yandex" -> yandexOnce()
                "musixmatch" -> yandexOnce()?.takeIf { it.source == "musixmatch" }
                "zvonko" -> yandexOnce()?.takeIf { it.source == "zvonko" }
                "lrclib" -> fromLrclib(track)
                "genius" -> fromGenius(track)
                else -> null
            }
            loaded[source] = value
            return value
        }

        for ((index, source) in order.withIndex()) {
            val candidate = load(source) ?: continue
            if (!isUsable(candidate)) continue
            if (candidate.synced && candidate.lines.isNotEmpty()) {
                // Пословная синхронизация — лучший вариант, возвращаем сразу.
                if (candidate.wordSynced) return Result.Found(candidate)
                if (syncedFallback == null) syncedFallback = candidate
                // Если дальше по порядку ещё встретится LRCLIB (единственный
                // источник пословной синхронизации) — ищем дальше, вдруг там есть слова.
                val lrclibAhead = order.drop(index + 1).any { it == "lrclib" }
                if (!lrclibAhead) return Result.Found(candidate)
                continue
            }
            if (plainFallback == null) plainFallback = candidate
        }
        return (syncedFallback ?: plainFallback)?.let { Result.Found(it) } ?: Result.NotFound
    }

    private fun isUsable(lyrics: Lyrics): Boolean {
        val plain = lyrics.plain.trim()
        return plain.isNotEmpty() && !plain.equals("null", ignoreCase = true)
    }

    /**
     * Текст из Яндекс.Музыки. Яндекс отдаёт LRC вместе с правообладателем (`major`):
     * Musixmatch, Zvonko Digital или Яндекс Музыка. По нему и выставляем источник
     * (как это делает мод PulseSync при выборе текста).
     */
    private suspend fun fromYandex(track: Track): Lyrics? =
        withContext(Dispatchers.IO) {
            val info = runCatching { api.lyricsInfo(track.id) }.getOrNull() ?: return@withContext null
            val source = yandexSourceForMajor(info.major)
            if (info.downloadUrl.isBlank()) return@withContext null
            // Ссылка уже подписана; скачиваем текст.
            val raw = runCatching { api.lyricsText(info.downloadUrl) }.getOrNull() ?: return@withContext null
            val text = raw.sanitized() ?: return@withContext null
            // Яндекс отдаёт LRC при format=LRC; если меток нет — обычный текст.
            Lyrics.parseLrc(text, track.id, source = source)
        }

    /** Источник по правообладателю текста из поля `major` ответа Яндекса. */
    private fun yandexSourceForMajor(major: String?): String = when {
        major.isNullOrBlank() -> "yandex"
        major.contains("musixmatch", ignoreCase = true) -> "musixmatch"
        major.contains("zvonko", ignoreCase = true) -> "zvonko"
        else -> "yandex"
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
        val duration = track.durationSec
        val titles = listOfNotNull(
            track.title.trim().takeIf { it.isNotEmpty() },
            track.sourceTitle?.trim()?.takeIf { it.isNotEmpty() },
        ).distinct()
        if (titles.isEmpty()) return@withContext null

        // Пробуем разные варианты исполнителя: полный список, каждого по отдельности,
        // и перестановку — у разных источников разный порядок артистов. Исходные
        // (до подмены) название и исполнители тоже учитываются.
        val artistVariants = mutableListOf<String>()
        artistVariants.add(track.artists.map { it.name }.joinToString(", "))
        track.artists.forEach { a -> artistVariants.add(a.name) }
        track.sourceArtistNames?.split(",")?.forEach { name ->
            val trimmed = name.trim()
            if (trimmed.isNotEmpty()) artistVariants.add(trimmed)
        }
        artistVariants.add(
            track.artists.map { it.name }.reversed().joinToString(", "),
        )
        val artists = artistVariants.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (artists.isEmpty()) return@withContext null

        var plainFallback: Lyrics? = null
        var syncedFallback: Lyrics? = null
        for (a in artists) {
            for (title in titles) {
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
                if (candidate.wordSynced) return@withContext candidate
                if (candidate.synced && candidate.lines.isNotEmpty()) {
                    if (syncedFallback == null) syncedFallback = candidate
                    continue
                }
                if (plainFallback == null) plainFallback = candidate
            }
        }

        // Точный запрос не нашёл пословную синхронизацию — пробуем поиск LRCLIB.
        val fromSearch = searchLrclib(track)
        if (fromSearch != null) {
            if (fromSearch.wordSynced) return@withContext fromSearch
            if (syncedFallback == null && fromSearch.synced && fromSearch.lines.isNotEmpty()) {
                syncedFallback = fromSearch
            }
            if (plainFallback == null) plainFallback = fromSearch
        }
        return@withContext syncedFallback ?: plainFallback
    }

    private fun parseLrclibEntry(json: JSONObject, track: Track): Lyrics? {
        // Сначала пословно-синхронизированный файл (YAML), если LRCLIB его отдал.
        val lyricsFile = json.optString("lyricsfile").ifBlank { null }?.sanitized()
        if (!lyricsFile.isNullOrBlank()) {
            Lyrics.parseLyricsFile(lyricsFile, track.id, source = "lrclib")?.let { parsed ->
                if (parsed.synced && parsed.lines.isNotEmpty()) return parsed
            }
        }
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
        val title = track.title.trim().ifEmpty { track.sourceTitle?.trim().orEmpty() }
        if (title.isEmpty()) return@withContext null
        val artist = track.artists.firstOrNull()?.name?.trim().orEmpty()

        data class Candidate(
            val json: JSONObject,
            val hasSynced: Boolean,
            val hasWords: Boolean,
            val diffMs: Long,
        )

        suspend fun query(includeArtist: Boolean): List<Candidate>? {
            val url = buildString {
                append("https://lrclib.net/api/search?")
                append("track_name=").append(title.encode())
                if (includeArtist && artist.isNotEmpty()) {
                    append("&artist_name=").append(artist.encode())
                }
            }
            val body = get(url) ?: return null
            val array = runCatching { JSONArray(body) }.getOrNull() ?: return null
            val result = ArrayList<Candidate>()
            for (i in 0 until array.length()) {
                val json = array.optJSONObject(i) ?: continue
                // Название должно совпадать с искомым (без учёта регистра, знаков,
                // «(feat. …)», «[Remastered]» и т. п.). Иначе поиск только по
                // названию «Amore» цепляет чужие песни «Amore, amore, amore…».
                if (!titleMatches(title, json.optString("trackName"))) continue
                // При поиске без исполнителя (он мог быть записан иначе) исполнитель
                // проверяется вручную — в том числе в транслитерации.
                if (!includeArtist && artist.isNotEmpty() &&
                    !artistMatches(artist, json.optString("artistName"))
                ) {
                    continue
                }
                val synced = json.optString("syncedLyrics").ifBlank { null }?.sanitized()
                val plain = json.optString("plainLyrics").ifBlank { synced }?.sanitized()
                val file = json.optString("lyricsfile").ifBlank { null }
                if (synced.isNullOrBlank() && plain.isNullOrBlank() && file.isNullOrBlank()) continue
                val durationSec = json.optLong("duration", 0L)
                val diff = if (track.durationMs > 0 && durationSec > 0) {
                    abs(durationSec * 1000L - track.durationMs)
                } else {
                    Long.MAX_VALUE
                }
                result += Candidate(
                    json = json,
                    hasSynced = !synced.isNullOrBlank() || !file.isNullOrBlank(),
                    hasWords = json.optBoolean("hasWordSync", false) && !file.isNullOrBlank(),
                    diffMs = diff,
                )
            }
            return result
        }

        // Синхронизированный (тем более пословный) вариант берём только при приемлемом
        // совпадении длительности (±8 с), иначе легко получить текст другой версии
        // или другой песни с тем же названием («Amore» и т. п.).
        fun pick(candidates: List<Candidate>): Lyrics? {
            if (candidates.isEmpty()) return null
            val within = if (track.durationMs > 0) {
                candidates.filter { it.diffMs != Long.MAX_VALUE && it.diffMs <= 8_000L }
            } else {
                candidates
            }
            if (within.isEmpty()) return null
            val bestWords = within.filter { it.hasWords }.minByOrNull { it.diffMs }
            val bestSynced = within.filter { it.hasSynced }.minByOrNull { it.diffMs }
            val bestAny = within.minByOrNull { it.diffMs }
            val chosen = bestWords ?: bestSynced ?: bestAny ?: return null
            return parseLrclibEntry(chosen.json, track)
        }

        val exact = query(includeArtist = true)?.let { pick(it) }
        if (exact?.wordSynced == true) return@withContext exact
        // Исполнитель в LRCLIB может быть записан иначе (транслитерация и т. п.),
        // поэтому пробуем ещё и поиск только по названию — с той же проверкой длительности.
        val byTitle = query(includeArtist = false)?.let { pick(it) }
        if (byTitle?.wordSynced == true) return@withContext byTitle
        val synced = listOfNotNull(exact, byTitle).firstOrNull { it.synced && it.lines.isNotEmpty() }
        if (synced != null) return@withContext synced
        return@withContext byTitle ?: exact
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

    // ── Сверка кандидатов LRCLIB ──────────────────────────────────────

    /** Слова в нижнем регистре, «ё»→«е», любые знаки — границы слов. */
    private fun String.normalizedWords(): String {
        val out = StringBuilder(length)
        var needSpace = false
        for (raw in this) {
            val ch = if (raw == 'ё' || raw == 'Ё') 'е' else raw
            if (ch.isLetterOrDigit()) {
                if (needSpace && out.isNotEmpty()) out.append(' ')
                out.append(ch.lowercaseChar())
                needSpace = false
            } else {
                needSpace = true
            }
        }
        return out.toString()
    }

    /** Кириллица → латиница (простая транслитерация для сверки имён). */
    private fun String.latinized(): String {
        val out = StringBuilder(length * 2)
        for (raw in this) {
            val add = when (raw.lowercaseChar()) {
                'а' -> "a"; 'б' -> "b"; 'в' -> "v"; 'г' -> "g"; 'д' -> "d"
                'е', 'ё' -> "e"; 'ж' -> "zh"; 'з' -> "z"; 'и' -> "i"; 'й' -> "y"
                'к' -> "k"; 'л' -> "l"; 'м' -> "m"; 'н' -> "n"; 'о' -> "o"
                'п' -> "p"; 'р' -> "r"; 'с' -> "s"; 'т' -> "t"; 'у' -> "u"
                'ф' -> "f"; 'х' -> "kh"; 'ц' -> "ts"; 'ч' -> "ch"; 'ш' -> "sh"
                'щ' -> "shch"; 'ъ' -> ""; 'ы' -> "y"; 'ь' -> ""; 'э' -> "e"
                'ю' -> "yu"; 'я' -> "ya"; 'і' -> "i"; 'ї' -> "yi"; 'є' -> "ye"
                'ґ' -> "g"
                else -> raw.lowercaseChar().toString()
            }
            out.append(add)
        }
        return out.toString().normalizedWords()
    }

    /** Транслитерация с унификацией частых вариантов (y/j→i, w→v, ph→f, ck→k). */
    private fun String.looseLatin(): String = latinized()
        .replace('y', 'i')
        .replace('j', 'i')
        .replace('w', 'v')
        .replace("ph", "f")
        .replace("ck", "k")
        .replace("q", "k")
        .replace("x", "ks")

    private fun artistMatches(queryArtist: String, candidateArtist: String): Boolean {
        if (queryArtist.isBlank() || candidateArtist.isBlank()) return false
        val keyPairs = listOf(
            queryArtist.normalizedWords() to candidateArtist.normalizedWords(),
            queryArtist.looseLatin() to candidateArtist.looseLatin(),
            queryArtist.looseLatin().replace(" ", "") to candidateArtist.looseLatin().replace(" ", ""),
        )
        for ((q, c) in keyPairs) {
            if (q.isNotEmpty() && c.isNotEmpty() && (c.contains(q) || q.contains(c))) return true
        }
        return false
    }

    private val BRACKETS_REGEX = Regex("\\([^)]*\\)|\\[[^\\]]*]")
    private val FEAT_REGEX = Regex("(?i)\\s+(feat\\.?|ft\\.?|при уч\\.?)\\s+.*$")
    private val VERSION_TAIL_REGEX =
        Regex("(?i)\\s+[-–—]\\s+[^-–—]*(remaster\\w*|version|edit|mix|mono|stereo|live|acoustic|single|radio|original|deluxe|bonus)[^-–—]*$")

    /** Ключ названия: без регистра, знаков, скобок, «feat.» и хвостов «- Remastered». */
    private fun titleKey(title: String): String = title
        .replace(BRACKETS_REGEX, " ")
        .replace(FEAT_REGEX, " ")
        .replace(VERSION_TAIL_REGEX, " ")
        .normalizedWords()

    /** Название кандидата должно совпадать с искомым, а не просто содержать его. */
    private fun titleMatches(queryTitle: String, candidateTitle: String): Boolean {
        val q = titleKey(queryTitle)
        return q.isNotEmpty() && q == titleKey(candidateTitle)
    }
}
