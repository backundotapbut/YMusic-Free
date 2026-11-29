package com.ymusicfree.playback

import com.ymusicfree.data.SettingsStore
import com.ymusicfree.data.YandexApi
import com.ymusicfree.data.model.Track
import com.ymusicfree.offline.DownloadStore
import com.ymusicfree.spoof.FckCensorEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Получение URL для воспроизведения трека.
 *
 * Порядок источников (важен для обхода цензуры и офлайна):
 *  1. подмена FckCensor (всегда имеет приоритет — даже если трек скачан);
 *  2. скачанный ранее трек (включая скачанную подмену);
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
        // 1. Подмена FckCensor имеет высший приоритет всегда,
        //    даже если трек скачан (пользователь явно хочет подмену).
        spoofUrl(track)?.let { return it }

        // 2. Скачанный трек (если нет подмены).
        downloads.localUrlById(track.id)?.let { return it }

        // 3. Кэш stream URL.
        val quality = runCatching { settings.current().streamQuality }.getOrDefault("hq")
        streamUrlCache.get(track.id, quality)?.let { return it }

        // Дальше нужен интернет.
        if (offline()) return null

        // 4. Официальный эндпоинт потока.
        streamUrl(track.id, quality)?.let { url ->
            streamUrlCache.put(track.id, quality, url)
            return url
        }

        // 5. Резерв — прямая ссылка из download-info.
        return downloadInfoUrl(track.id)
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
