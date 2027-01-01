package com.ymusicfree.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * Дисковый кэш аудио (Media3 SimpleCache в cacheDir приложения).
 *
 * Проигранные и предзагруженные треки складываются на диск, а не держатся в
 * оперативной памяти. Ключ кэша для трека — [cacheKey]. При переполнении
 * вытесняются давно не использованные записи.
 */
@UnstableApi
class AudioCache(context: Context) {

    private val appContext = context.applicationContext
    private val cacheDir = File(appContext.cacheDir, "audio_cache")
    private val cache: SimpleCache = SimpleCache(
        cacheDir,
        LeastRecentlyUsedCacheEvictor(MAX_BYTES),
        StandaloneDatabaseProvider(appContext),
    )

    /** Фабрика источников данных: читает из кэша, недостающее качает и пишет в кэш. */
    val dataSourceFactory: CacheDataSource.Factory = CacheDataSource.Factory()
        .setCache(cache)
        .setUpstreamDataSourceFactory(DefaultDataSource.Factory(appContext))
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    private val _cachedIds = MutableStateFlow<Set<String>>(emptySet())

    /** id треков, полностью лежащих в дисковом кэше (для иконки в строках). */
    val cachedIds: StateFlow<Set<String>> = _cachedIds

    fun cacheKey(trackId: String): String = "$KEY_PREFIX$trackId"

    fun isCached(trackId: String): Boolean =
        runCatching { cache.getKeys().contains(cacheKey(trackId)) }.getOrDefault(false)

    /** Перечитывает набор ключей кэша в [cachedIds]. */
    fun refresh() {
        _cachedIds.value = runCatching {
            cache.getKeys()
                .filter { it.startsWith(KEY_PREFIX) }
                .map { it.removePrefix(KEY_PREFIX) }
                .toSet()
        }.getOrDefault(emptySet())
    }

    /**
     * Полностью скачивает трек в дисковый кэш. Блокирующий вызов: запускать
     * только с IO-потока. Если трек уже в кэше — ничего не делает.
     */
    @Volatile
    private var currentWriter: CacheWriter? = null

    fun preload(url: String, trackId: String, isCancelled: () -> Boolean = { false }): Boolean {
        if (!url.startsWith("http", ignoreCase = true)) return false
        if (isCached(trackId)) {
            refresh()
            return true
        }
        val dataSource = dataSourceFactory.createDataSource()
        val spec = DataSpec.Builder()
            .setUri(Uri.parse(url))
            .setKey(cacheKey(trackId))
            .build()
        lateinit var writer: CacheWriter
        writer = CacheWriter(dataSource, spec, null) { _, _, _ ->
            if (isCancelled()) {
                // Прерывание загрузки: CacheWriter.cancel() безопасно вызывать из другого потока.
                runCatching { writer.cancel() }
            }
        }
        currentWriter = writer
        return try {
            writer.cache()
            true
        } catch (_: Throwable) {
            // Обрыв сети/отмена — не страшно: при проигрывании трек докачается.
            false
        } finally {
            if (currentWriter === writer) currentWriter = null
            runCatching { dataSource.close() }
            refresh()
        }
    }

    /** Удаляет трек из кэша. */
    fun remove(trackId: String) {
        runCatching { cache.removeResource(cacheKey(trackId)) }
        refresh()
    }

    fun release() {
        runCatching { cache.release() }
    }

    companion object {
        private const val KEY_PREFIX = "track:"
        /** Ограничение размера дискового кэша аудио. */
        private const val MAX_BYTES = 1024L * 1024 * 1024
    }
}
