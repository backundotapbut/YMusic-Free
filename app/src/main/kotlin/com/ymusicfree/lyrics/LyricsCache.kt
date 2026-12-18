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
data class CachedLyricLine(val timeMs: Long, val text: String)

@Serializable
data class CachedLyrics(
    @Serializable(with = FlexibleTrackIdSerializer::class)
    val trackId: String,
    val source: String,
    val plain: String,
    val synced: Boolean,
    val lines: List<CachedLyricLine> = emptyList(),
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
            Lyrics(
                trackId = cached.trackId,
                source = cached.source,
                plain = cached.plain,
                synced = cached.synced,
                lines = cached.lines.map { LyricLine(it.timeMs, it.text) },
            )
        }.getOrNull()
    }

    suspend fun put(lyrics: Lyrics) = withContext(Dispatchers.IO) {
        val cached = CachedLyrics(
            trackId = lyrics.trackId,
            source = lyrics.source,
            plain = lyrics.plain,
            synced = lyrics.synced,
            lines = lyrics.lines.map { CachedLyricLine(it.timeMs, it.text) },
        )
        fileFor(lyrics.trackId).writeText(json.encodeToString(cached))
    }
}
