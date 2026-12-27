package com.ymusicfree.lyrics

import android.content.Context
import com.ymusicfree.data.model.FlexibleTrackIdSerializer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class CachedLyricWord(
    val text: String,
    val startMs: Long,
    val endMs: Long? = null,
)

@Serializable
data class CachedLyricLine(
    val timeMs: Long,
    val text: String,
    val endMs: Long? = null,
    val words: List<CachedLyricWord> = emptyList(),
)

@Serializable
data class CachedLyrics(
    @Serializable(with = FlexibleTrackIdSerializer::class)
    val trackId: String,
    val source: String,
    val plain: String,
    val synced: Boolean,
    val lines: List<CachedLyricLine> = emptyList(),
    /**
     * Версия правил подбора текста. Старые записи (без поля → 0) могут
     * содержать текст не от того трека (например, из-за поиска LRCLIB
     * только по названию «Amore»), поэтому они игнорируются и загружаются заново.
     */
    val version: Int = 0,
)

/** Файловое кэширование текстов песен. Текст не меняется, поэтому можно хранить вечно. */
class LyricsCache(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private val dir: File = File(context.filesDir, "lyrics").apply { mkdirs() }

    private fun fileFor(trackId: String): File = File(dir, "$trackId.json")

    suspend fun get(trackId: String): Lyrics? = withContext(Dispatchers.IO) {
        val file = fileFor(trackId)
        if (!file.exists()) return@withContext null
        runCatching {
            val cached = json.decodeFromString<CachedLyrics>(file.readText())
            if (cached.version < CACHE_VERSION) return@withContext null
            Lyrics(
                trackId = cached.trackId,
                source = cached.source,
                plain = cached.plain,
                synced = cached.synced,
                lines = cached.lines.map { line ->
                    LyricLine(
                        timeMs = line.timeMs,
                        text = line.text,
                        endMs = line.endMs,
                        words = line.words.map { LyricWord(it.text, it.startMs, it.endMs) },
                    )
                },
            )
        }.getOrNull()
    }

    suspend fun put(lyrics: Lyrics) = withContext(Dispatchers.IO) {
        val cached = CachedLyrics(
            trackId = lyrics.trackId,
            source = lyrics.source,
            plain = lyrics.plain,
            synced = lyrics.synced,
            lines = lyrics.lines.map { line ->
                CachedLyricLine(
                    timeMs = line.timeMs,
                    text = line.text,
                    endMs = line.endMs,
                    words = line.words.map { CachedLyricWord(it.text, it.startMs, it.endMs) },
                )
            },
            version = CACHE_VERSION,
        )
        fileFor(lyrics.trackId).writeText(json.encodeToString(cached))
    }

    private companion object {
        /** 2 — исправлен подбор текста LRCLIB (сверка названия, исполнителя и длительности). */
        const val CACHE_VERSION = 2
    }
}
