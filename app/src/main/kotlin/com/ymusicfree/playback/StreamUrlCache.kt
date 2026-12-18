package com.ymusicfree.playback

import android.content.Context
import com.ymusicfree.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class CachedStreamUrl(
    val trackId: String,
    val url: String,
    val quality: String,
    val cachedAt: Long,
)

/** Кэш разрешённых URL потоков для нескачанных треков.
 *
 * Ссылки `raw` живут около часа, поэтому кэш短коживущий (по умолчанию 50 минут).
 * Это позволяет не запрашивать get-file-info при каждом добавлении трека в очередь.
 */
class StreamUrlCache(private val context: Context, private val maxAgeMillis: Long = 50 * 60 * 1000) {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private val dir: File = File(context.filesDir, "stream_urls").apply { mkdirs() }

    private fun fileFor(trackId: String): File = File(dir, "$trackId.json")

    suspend fun get(trackId: String, quality: String): String? = withContext(Dispatchers.IO) {
        val file = fileFor(trackId)
        if (!file.exists()) return@withContext null
        runCatching {
            val cached = json.decodeFromString<CachedStreamUrl>(file.readText())
            if (cached.quality != quality) return@runCatching null
            if (System.currentTimeMillis() - cached.cachedAt > maxAgeMillis) return@runCatching null
            cached.url
        }.getOrNull()
    }

    suspend fun put(trackId: String, quality: String, url: String) = withContext(Dispatchers.IO) {
        val cached = CachedStreamUrl(
            trackId = trackId,
            url = url,
            quality = quality,
            cachedAt = System.currentTimeMillis(),
        )
        fileFor(trackId).writeText(json.encodeToString(cached))
    }

    suspend fun remove(trackId: String) = withContext(Dispatchers.IO) {
        fileFor(trackId).delete()
    }
}
