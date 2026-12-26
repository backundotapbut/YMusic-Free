package com.ymusicfree.offline

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import com.ymusicfree.data.Http
import com.ymusicfree.data.SettingsStore
import com.ymusicfree.data.YandexApi
import com.ymusicfree.data.model.FlexibleTrackIdSerializer
import com.ymusicfree.data.model.Track
import com.ymusicfree.spoof.FckCensorEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** Запись о скачанном треке: метаданные + путь к файлу. */
@Serializable
data class DownloadedTrack(
    @Serializable(with = FlexibleTrackIdSerializer::class)
    val id: String,
    val title: String,
    val artists: String,
    val durationMs: Long,
    val coverUri: String? = null,
    val albumId: Long? = null,
    val fileName: String,
    val downloadedAt: Long,
    val isSpoofed: Boolean = false,
    /** content:// URI для файлов в выбранной пользователем папке (SAF). */
    val uri: String? = null,
) {
    companion object {
        fun from(track: Track, fileName: String, downloadedAt: Long): DownloadedTrack =
            DownloadedTrack(
                id = track.id,
                title = track.title,
                artists = track.artistNames,
                durationMs = track.durationMs,
                coverUri = track.cover,
                albumId = track.albums.firstOrNull()?.id,
                fileName = fileName,
                downloadedAt = downloadedAt,
            )
    }
}

@Serializable
private data class DownloadIndex(val items: List<DownloadedTrack> = emptyList())

private data class SavedFile(val fileName: String, val uri: String?)

/**
 * Хранилище скачанных треков + менеджер загрузок.
 *
 * Файлы кладутся либо во внутреннюю папку приложения, либо в выбранную
 * пользователем папку через Storage Access Framework. Для SAF-файлов
 * сохраняется content:// URI: он переживает перезапуск и работает в ExoPlayer.
 */
class DownloadStore(
    private val context: Context,
    private val api: YandexApi,
    private val censor: FckCensorEngine,
    private val settings: SettingsStore,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val indexFile: File
        get() = File(SettingsStore.configDir(context), "downloads_index.json")

    private val _tracks = MutableStateFlow<List<DownloadedTrack>>(emptyList())
    val tracks: StateFlow<List<DownloadedTrack>> = _tracks.asStateFlow()

    /** Треки, которые скачиваются прямо сейчас. */
    private val _inProgress = MutableStateFlow<Set<String>>(emptySet())
    val inProgress: StateFlow<Set<String>> = _inProgress.asStateFlow()

    /** Прогресс загрузки 0..1 по id трека. */
    private val _progress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val progress: StateFlow<Map<String, Float>> = _progress.asStateFlow()

    suspend fun load() = withContext(Dispatchers.IO) {
        if (!indexFile.exists()) return@withContext
        runCatching {
            _tracks.value = json.decodeFromString(DownloadIndex.serializer(), indexFile.readText()).items
        }.onFailure { Log.w(TAG, "не удалось прочитать индекс загрузок", it) }
    }

    private suspend fun save() = withContext(Dispatchers.IO) {
        runCatching {
            indexFile.writeText(
                json.encodeToString(DownloadIndex.serializer(), DownloadIndex(_tracks.value)),
            )
        }
    }

    fun isDownloaded(trackId: String): Boolean = _tracks.value.any { it.id == trackId }

    fun downloadedTrack(trackId: String): DownloadedTrack? = _tracks.value.firstOrNull { it.id == trackId }

    /** file:// или content:// URL для плеера, если файл ещё существует. */
    suspend fun localUrl(track: DownloadedTrack): String? =
        if (exists(track)) playerUrl(track) else null

    suspend fun localUrlById(trackId: String): String? {
        val record = downloadedTrack(trackId)
        Log.d(TAG, "localUrlById(trackId=$trackId) record=${record?.title ?: "null"}")
        return record?.let { localUrl(it) }
    }

    /**
     * URL скачанного файла, только если он был скачан в подменённой форме.
     * Такой файл важнее удалённой подмены: он уже на устройстве и гарантированно
     * содержит нужную версию, даже когда сеть плохая или приложение в фоне.
     */
    suspend fun localSpoofUrlById(trackId: String): String? {
        val record = downloadedTrack(trackId) ?: return null
        if (!record.isSpoofed) return null
        return localUrl(record)
    }

    private fun playerUrl(track: DownloadedTrack): String {
        val url = track.uri ?: File(SettingsStore.downloadsDir(context), track.fileName).toURI().toString()
        Log.d(TAG, "playerUrl(trackId=${track.id}) url=$url exists=${exists(track)}")
        return url
    }

    private fun exists(track: DownloadedTrack): Boolean {
        val uri = track.uri
        return if (uri != null) {
            runCatching { DocumentFile.fromSingleUri(context, Uri.parse(uri))?.exists() == true }
                .getOrDefault(false)
        } else {
            File(SettingsStore.downloadsDir(context), track.fileName).exists()
        }
    }

    /**
     * Скачивает трек.
     *
     * Если для трека есть подмена FckCensor (локальный файл или удалённый URL),
     * скачивается именно подменённая версия. Информация о том, что трек был
     * скачан в подменённой форме, сохраняется в записи DownloadedTrack.
     *
     * @return имя файла или null при ошибке.
     */
    suspend fun download(track: Track, force: Boolean = false): String? = withContext(Dispatchers.IO) {
        Log.d(TAG, "download(trackId=${track.id}, title=${track.title}, force=$force) start")
        if (isDownloaded(track.id) && !force) {
            Log.d(TAG, "download(trackId=${track.id}) already downloaded")
            return@withContext downloadedTrack(track.id)?.fileName
        }
        if (track.id in _inProgress.value) {
            Log.d(TAG, "download(trackId=${track.id}) already in progress")
            return@withContext null
        }

        Log.d(TAG, "download(trackId=${track.id}) starting download")
        _inProgress.value = _inProgress.value + track.id
        _progress.value = _progress.value + (track.id to 0f)

        val temp = File(context.cacheDir, "download_${track.id}.part")
        try {
            // Передаём трек: desktop-правила подмены ищутся по артисту и названию,
            // без него скачивался оригинал, хотя подмена настроена.
            val spoofReplacement = censor.audioReplacement(track.id, track = track)
            val isSpoofed = spoofReplacement is FckCensorEngine.AudioReplacement.Url
            Log.d(TAG, "download(trackId=${track.id}) spoofReplacement=$spoofReplacement isSpoofed=$isSpoofed")
            val ok = when (spoofReplacement) {
                is FckCensorEngine.AudioReplacement.Url -> {
                    if (spoofReplacement.remote) {
                        downloadRemote(spoofReplacement.url, temp, track.id)
                    } else {
                        copyLocal(spoofReplacement.url, temp)
                    }
                }

                FckCensorEngine.AudioReplacement.None -> downloadOriginal(track, temp)
            }

            if (!ok || temp.length() <= 0L) {
                Log.d(TAG, "download(trackId=${track.id}) download failed ok=$ok temp.length=${temp.length()}")
                temp.delete()
                return@withContext null
            }

            // Перекачка: старую запись и файл удаляем только после того, как
            // новая версия успешно скачана во временный файл.
            if (force) {
                downloadedTrack(track.id)?.let { deleteFile(it) }
                _tracks.value = _tracks.value.filterNot { it.id == track.id }
            }
            val fileName = "${track.id}.mp3"
            val saved = saveToDestination(temp, fileName) ?: return@withContext null
            val record = DownloadedTrack.from(track, saved.fileName, System.currentTimeMillis())
                .copy(isSpoofed = isSpoofed, uri = saved.uri)
            _tracks.value = _tracks.value.filterNot { it.id == track.id } + record
            save()
            Log.d(TAG, "download(trackId=${track.id}) completed fileName=$fileName uri=${saved.uri}")
            record.fileName
        } finally {
            temp.delete()
            _inProgress.value = _inProgress.value - track.id
            _progress.value = _progress.value - track.id
        }
    }

    /** Копирует готовый локальный файл подмены во временный файл. */
    private fun copyLocal(url: String, target: File): Boolean = runCatching {
        val uri = Uri.parse(url)
        if (uri.scheme == "content") {
            // Desktop-правила могут ссылаться на SAF-документ (content://).
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            } ?: return false
        } else {
            val source = File(java.net.URI(url))
            if (!source.exists()) return false
            source.copyTo(target, overwrite = true)
        }
        true
    }.getOrDefault(false)

    private suspend fun downloadOriginal(track: Track, target: File): Boolean {
        val quality = runCatching { settings.current().downloadQuality }.getOrDefault("hq")
        val direct = api.streamUrl(track.id, quality = quality, isUgc = track.isUgc)
            ?: api.downloadInfo(track.id).maxByOrNull { it.bitrateInKbps }?.let {
                api.directLink(it.downloadInfoUrl, it.codec)
            }
            ?: return false
        return downloadRemote(direct, target, track.id)
    }

    private fun downloadRemote(url: String, target: File, trackId: String): Boolean = try {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "YMusicFree/0.1.0 (Android)")
            .build()
        Http.downloadClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val total = response.body?.contentLength() ?: -1L
            var copied = 0L
            // Не публикуем прогресс на каждый 64-КБ блок: при 8 параллельных
            // загрузках это сотни обновлений в секунду и сильные лаги списка.
            var lastProgressAt = 0L
            response.body?.byteStream()?.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        copied += read
                        val now = System.currentTimeMillis()
                        if (total > 0 && (now - lastProgressAt >= 200L || copied >= total)) {
                            lastProgressAt = now
                            _progress.value = _progress.value +
                                (trackId to (copied.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
            } ?: throw IOException("пустой ответ")
        }
        // Битая загрузка (например, «дырка» из нулей в середине из-за обрыва
        // потока): плеер упадёт на PARSING_CONTAINER_MALFORMED. Не сохраняем
        // такой файл — трек можно скачать заново.
        val corrupted = fileHasZeroHole(target)
        if (corrupted) {
            Log.w(TAG, "скачанный файл повреждён (нулевая дырка) trackId=$trackId size=${target.length()}")
            runCatching { target.delete() }
        }
        !corrupted && target.length() > 0
    } catch (error: IOException) {
        Log.w(TAG, "не удалось скачать трек", error)
        runCatching { target.delete() }
        false
    }

    /**
     * Проверяет файл на «дырку» из нулей. В валидном аудиофайле три 4-КБ окна
     * (25%/50%/75% размера) не могут быть одновременно полностью нулевыми:
     * даже тишина кодируется ненулевыми заголовками кадров. Дырка означает,
     * что поток загрузки оборвался и файл нужно скачивать заново.
     */
    private fun fileHasZeroHole(file: File): Boolean {
        val size = file.length()
        if (size < 16 * 1024) return false
        val sample = ByteArray(4 * 1024)
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                listOf(size / 4, size / 2, (size * 3) / 4).all { offset ->
                    raf.seek(offset)
                    var read = 0
                    while (read < sample.size) {
                        val n = raf.read(sample, read, sample.size - read)
                        if (n <= 0) break
                        read += n
                    }
                    (0 until read).all { sample[it] == 0.toByte() }
                }
            }
        }.getOrDefault(false)
    }

    /**
     * Переносит готовый временный файл в выбранную папку.
     * Если SAF-папка недоступна (удалена/отозван доступ) — падаем во внутреннюю.
     */
    private suspend fun saveToDestination(temp: File, fileName: String): SavedFile? {
        val downloadPath = runCatching { settings.current().downloadPath }.getOrDefault("")
        if (downloadPath.startsWith("content://")) {
            val tree = runCatching { DocumentFile.fromTreeUri(context, Uri.parse(downloadPath)) }.getOrNull()
            if (tree != null && tree.canWrite()) {
                runCatching { tree.findFile(fileName)?.delete() }
                val doc = runCatching { tree.createFile("audio/mpeg", fileName) }.getOrNull()
                if (doc != null) {
                    val copied = runCatching {
                        context.contentResolver.openOutputStream(doc.uri, "w")?.use { output ->
                            temp.inputStream().use { input -> input.copyTo(output) }
                        } != null
                    }.getOrDefault(false)
                    if (copied) {
                        return SavedFile(doc.name ?: fileName, doc.uri.toString())
                    }
                    runCatching { doc.delete() }
                }
            }
        }

        val dir = SettingsStore.downloadsDir(context)
        val target = File(dir, fileName)
        runCatching { temp.copyTo(target, overwrite = true) }.getOrElse {
            Log.w(TAG, "не удалось сохранить файл", it)
            return null
        }
        return SavedFile(target.name, null)
    }

    suspend fun delete(trackId: String) = withContext(Dispatchers.IO) {
        val record = downloadedTrack(trackId) ?: return@withContext
        deleteFile(record)
        _tracks.value = _tracks.value.filterNot { it.id == trackId }
        save()
    }

    /** Удалить все загрузки. */
    suspend fun deleteAll() = withContext(Dispatchers.IO) {
        _tracks.value.forEach { deleteFile(it) }
        _tracks.value = emptyList()
        save()
    }

    private fun deleteFile(record: DownloadedTrack) {
        val uri = record.uri
        if (uri != null) {
            val deleted = runCatching {
                DocumentFile.fromSingleUri(context, Uri.parse(uri))?.delete() == true
            }.getOrDefault(false)
            if (!deleted) {
                runCatching { context.contentResolver.delete(Uri.parse(uri), null, null) }
            }
        } else {
            runCatching { File(SettingsStore.downloadsDir(context), record.fileName).delete() }
        }
    }

    /** Случайный скачанный трек (для поведения «RANDOM_DOWNLOADED» при потере сети). */
    fun randomDownloaded(): DownloadedTrack? = _tracks.value.randomOrNull()

    suspend fun totalSizeBytes(): Long = withContext(Dispatchers.IO) {
        _tracks.value.sumOf { record ->
            val uri = record.uri
            if (uri != null) {
                runCatching {
                    DocumentFile.fromSingleUri(context, Uri.parse(uri))?.length() ?: 0L
                }.getOrDefault(0L)
            } else {
                runCatching { File(SettingsStore.downloadsDir(context), record.fileName).length() }
                    .getOrDefault(0L)
            }
        }
    }

    companion object {
        private const val TAG = "DownloadStore"
    }
}
