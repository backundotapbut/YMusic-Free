package com.ymusicfree.playback

import android.util.Log
import com.ymusicfree.data.SettingsStore
import com.ymusicfree.data.YandexApi
import com.ymusicfree.data.model.Track
import com.ymusicfree.offline.DownloadStore
import com.ymusicfree.spoof.FckCensorEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "StreamResolver"

/**
 * Получение URL для воспроизведения трека.
 *
 * Порядок источников (важен для обхода цензуры и офлайна):
 *  1. скачанный ранее трек (включая скачанную подмену);
 *  2. подмена FckCensor — только если трека нет в скачанных;
 *  3. кэш stream URL (нескачанные треки);
 *  4. официальный эндпоинт потока `get-file-info` с транспортом `raw`;
 *  5. резерв — прямая ссылка из `download-info`.
 *
 * Без сети шаги 4–5 пропускаются, а локальная подмена получает приоритет
 * над удалённой, даже если в настройках выбран «интернет».
 */
class StreamResolver(
    private val api: YandexApi,
    private val censor: FckCensorEngine,
    private val downloads: DownloadStore,
    private val settings: SettingsStore,
    private val streamUrlCache: StreamUrlCache,
    private val offline: () -> Boolean,
) {
    /** Полный путь получения ссылки: подмена → скачанное → кэш → поток → резерв. */
    suspend fun resolve(track: Track): String? {
        Log.d(TAG, "resolve(trackId=${track.id}, title=${track.title}) start")

        // 1. Подмена FckCensor — приоритет над скачанным файлом, потому что
        // пользователь явно выбрал подменённую (например, незацензуренную) версию.
        // Если трека нет в скачанных, подмена — единственный источник аудио.
        spoofUrl(track)?.let { url ->
            Log.d(TAG, "resolve(trackId=${track.id}) using SPOOF: $url")
            return url
        }

        // 2. Скачанный трек — локальный файл работает без сети и не зависает.
        downloads.localUrlById(track.id)?.let { url ->
            Log.d(TAG, "resolve(trackId=${track.id}) using LOCAL DOWNLOAD: $url")
            return url
        }

        // 3. Кэш stream URL.
        val quality = runCatching { settings.current().streamQuality }.getOrDefault("hq")
        streamUrlCache.get(track.id, quality)?.let { url ->
            Log.d(TAG, "resolve(trackId=${track.id}) using CACHE: $url")
            return url
        }

        // Дальше нужен интернет.
        if (offline()) {
            Log.d(TAG, "resolve(trackId=${track.id}) offline, returning null")
            return null
        }

        // 4. Официальный эндпоинт потока.
        streamUrl(track.id, quality)?.let { url ->
            Log.d(TAG, "resolve(trackId=${track.id}) using STREAM URL: $url")
            streamUrlCache.put(track.id, quality, url)
            return url
        }

        // 5. Резерв — прямая ссылка из download-info.
        val fallback = downloadInfoUrl(track.id)
        Log.d(TAG, "resolve(trackId=${track.id}) using FALLBACK: $fallback")
        return fallback
    }

    private fun spoofUrl(track: Track): String? = when (
        val replacement = censor.audioReplacement(track.id, track = track, offline = offline())
    ) {
        is FckCensorEngine.AudioReplacement.Url -> replacement.url
        FckCensorEngine.AudioReplacement.None -> null
    }

    private suspend fun downloadInfoUrl(trackId: Long): String? {
        val infos = api.downloadInfo(trackId)
        if (infos.isEmpty()) return null
        val best = infos.maxByOrNull { it.bitrateInKbps } ?: return null
        return api.directLink(best.downloadInfoUrl, best.codec)
    }

    suspend fun streamUrl(
        trackId: Long,
        quality: String = "hq",
        codec: String = "mp3",
    ): String? = withContext(Dispatchers.IO) {
        api.getFileInfoUrls(trackId, quality, codec).firstOrNull()
    }
}
