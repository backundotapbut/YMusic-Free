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
 *  1. скачанный подменённый трек (локальная копия подмены);
 *  2. локальная подмена FckCensor / desktop-правило;
 *  3. удалённая подмена (только при наличии сети; офлайн — локальный файл);
 *  4. скачанный оригинал;
 *  5. кэш stream URL (только при наличии сети);
 *  6. официальный эндпоинт потока `get-file-info` с транспортом `raw`;
 *  7. резерв — прямая ссылка из `download-info`.
 *
 * Если подмена настроена, но недоступна (например, удалённая — без сети),
 * оригинал не подставляется: лучше пропустить трек, чем сыграть
 * зацензуренную версию.
 */
class StreamResolver(
    private val api: YandexApi,
    private val censor: FckCensorEngine,
    private val downloads: DownloadStore,
    private val settings: SettingsStore,
    private val streamUrlCache: StreamUrlCache,
    private val offline: () -> Boolean,
) {
    /** Полный путь получения ссылки: скачанная подмена → подмена → оригинал → поток. */
    suspend fun resolve(track: Track): String? {
        val offlineNow = offline()
        Log.d(TAG, "resolve(trackId=${track.id}, title=${track.title}, offline=$offlineNow) start")

        // Принудительно отключённая подмена для конкретного трека: никаких
        // спуфов (ни скачанных, ни локальных, ни удалённых) — только оригинал.
        val spoofDisabled = censor.isSpoofDisabled(track.id)

        // 1. Скачанная подмена — уже локальная копия нужной версии. Ей не нужна
        // сеть, поэтому она важнее удалённого URL, который может отвалиться.
        if (!spoofDisabled) {
            downloads.localSpoofUrlById(track.id)?.let { url ->
                Log.d(TAG, "resolve(trackId=${track.id}) using DOWNLOADED SPOOF: $url")
                return url
            }
        }

        // 2. Подмена FckCensor: desktop-правило или локальный файл, иначе
        // удалённая ссылка (только пока сеть доступна).
        val replacement = if (spoofDisabled) {
            FckCensorEngine.AudioReplacement.None
        } else {
            censor.audioReplacement(track.id, track = track, offline = offlineNow)
        }
        if (replacement is FckCensorEngine.AudioReplacement.Url) {
            if (!replacement.remote) {
                Log.d(TAG, "resolve(trackId=${track.id}) using LOCAL SPOOF: ${replacement.url}")
                return replacement.url
            }
            if (!offlineNow) {
                Log.d(TAG, "resolve(trackId=${track.id}) using REMOTE SPOOF: ${replacement.url}")
                return replacement.url
            }
            // Удалённая подмена настроена, но без сети не загрузится. Не
            // откатываемся к сетевому оригиналу (это включило бы
            // цензурированную версию), но локальный скачанный файл ещё можно
            // попробовать — он уже на устройстве.
            downloads.localUrlById(track.id)?.let { url ->
                Log.d(TAG, "resolve(trackId=${track.id}) remote spoof offline, using LOCAL DOWNLOAD: $url")
                return url
            }
            Log.d(TAG, "resolve(trackId=${track.id}) remote spoof unavailable offline")
            return null
        }

        // 3. Скачанный оригинал — локальный файл работает без сети и не зависает.
        downloads.localUrlById(track.id)?.let { url ->
            Log.d(TAG, "resolve(trackId=${track.id}) using LOCAL DOWNLOAD: $url")
            return url
        }

        // Дальше нужен интернет (в том числе для кэша stream URL: офлайн
        // кэшированные ссылки часто уже протухли, а локальные файлы выше).
        if (offlineNow) {
            Log.d(TAG, "resolve(trackId=${track.id}) offline, returning null")
            return null
        }

        // 4. Кэш stream URL.
        val quality = runCatching { settings.current().streamQuality }.getOrDefault("hq")
        streamUrlCache.get(track.id, quality)?.let { url ->
            Log.d(TAG, "resolve(trackId=${track.id}) using CACHE: $url")
            return url
        }

        // 5. Официальный эндпоинт потока.
        streamUrl(track.id, quality, isUgc = track.isUgc)?.let { url ->
            Log.d(TAG, "resolve(trackId=${track.id}) using STREAM URL: $url")
            streamUrlCache.put(track.id, quality, url)
            return url
        }

        // 6. Резерв — прямая ссылка из download-info.
        val fallback = downloadInfoUrl(track.id)
        Log.d(TAG, "resolve(trackId=${track.id}) using FALLBACK: $fallback")
        return fallback
    }

    private suspend fun downloadInfoUrl(trackId: String): String? {
        val infos = api.downloadInfo(trackId)
        if (infos.isEmpty()) return null
        val best = infos.maxByOrNull { it.bitrateInKbps } ?: return null
        return api.directLink(best.downloadInfoUrl, best.codec)
    }

    suspend fun streamUrl(
        trackId: String,
        quality: String = "hq",
        codec: String = "mp3",
        isUgc: Boolean = trackId.toLongOrNull() == null,
    ): String? = withContext(Dispatchers.IO) {
        api.getFileInfoUrls(trackId, quality, codec, isUgc).firstOrNull()
    }
}
