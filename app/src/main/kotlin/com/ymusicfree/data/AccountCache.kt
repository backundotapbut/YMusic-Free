package com.ymusicfree.data

import android.content.Context
import com.ymusicfree.data.model.FlexibleTrackIdListSerializer
import com.ymusicfree.data.model.HistoryDay
import com.ymusicfree.data.model.Playlist
import com.ymusicfree.data.model.QueueSource
import com.ymusicfree.data.model.Track
import com.ymusicfree.data.model.FlexibleTrackIdSerializer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** Минимальные данные аккаунта, переживающие перезапуск без сети. */
@Serializable
data class CachedAccount(
    val uid: Long = 0L,
    val name: String? = null,
)

/** Последняя не-волновая очередь: треки, позиция и режим перемешивания. */
@Serializable
data class QueueSnapshot(
    val tracks: List<Track> = emptyList(),
    /** Порядок id до перемешивания — чтобы выключение shuffle восстановило плейлист. */
    @Serializable(with = FlexibleTrackIdListSerializer::class)
    val originalIds: List<String> = emptyList(),
    val source: QueueSource = QueueSource(),
    val index: Int = 0,
    val positionMs: Long = 0L,
    val shuffle: Boolean = false,
    /** Режим повтора: 0 — выкл, 1 — очередь, 2 — трек. */
    val repeatMode: Int = 0,
    val savedAt: Long = 0L,
)

/**
 * Дисковый кэш аккаунта, плейлистов и очереди.
 *
 * Нужен для офлайн-старта: приложение показывает последние данные сразу,
 * не дёргая сеть и не продлевая токен, а обновляется только когда сеть есть.
 */
class AccountCache(context: Context) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        coerceInputValues = true
    }
    private val dir: File = File(context.filesDir, "cache").apply { mkdirs() }

    private val accountFile = File(dir, "account.json")
    private val likedIdsFile = File(dir, "liked_ids.json")
    private val likedTracksFile = File(dir, "liked_tracks.json")
    private val dislikedIdsFile = File(dir, "disliked_ids.json")
    private val dislikedTracksFile = File(dir, "disliked_tracks.json")
    private val playlistsFile = File(dir, "playlists.json")
    private val historyFile = File(dir, "history.json")
    private val queueFile = File(dir, "queue.json")

    private suspend fun <T> read(file: File, serializer: KSerializer<T>): T? =
        withContext(Dispatchers.IO) {
            if (!file.exists()) return@withContext null
            runCatching { json.decodeFromString(serializer, file.readText()) }.getOrNull()
        }

    private suspend fun <T> write(file: File, value: T, serializer: KSerializer<T>) =
        withContext(Dispatchers.IO) {
            runCatching {
                val temp = File(file.parentFile, "${file.name}.tmp")
                temp.writeText(json.encodeToString(serializer, value))
                if (file.exists()) file.delete()
                temp.renameTo(file)
            }
            Unit
        }

    suspend fun account(): CachedAccount? = read(accountFile, CachedAccount.serializer())

    suspend fun saveAccount(uid: Long, name: String? = null) =
        write(accountFile, CachedAccount(uid, name), CachedAccount.serializer())

    suspend fun likedIds(): List<String> =
        read(likedIdsFile, ListSerializer(FlexibleTrackIdSerializer)) ?: emptyList()

    suspend fun saveLikedIds(ids: List<String>) =
        write(likedIdsFile, ids, ListSerializer(FlexibleTrackIdSerializer))

    suspend fun likedTracks(): List<Track> =
        read(likedTracksFile, ListSerializer(Track.serializer())) ?: emptyList()

    suspend fun saveLikedTracks(tracks: List<Track>) =
        write(likedTracksFile, tracks, ListSerializer(Track.serializer()))

    /** Добавляет/обновляет треки, сохраняя порядок уже известных. */
    suspend fun mergeLikedTracks(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        val merged = LinkedHashMap<String, Track>()
        likedTracks().forEach { merged[it.id] = it }
        tracks.forEach { merged[it.id] = it }
        saveLikedTracks(merged.values.toList())
    }

    suspend fun dislikedIds(): List<String> =
        read(dislikedIdsFile, ListSerializer(FlexibleTrackIdSerializer)) ?: emptyList()

    suspend fun saveDislikedIds(ids: List<String>) =
        write(dislikedIdsFile, ids, ListSerializer(FlexibleTrackIdSerializer))

    suspend fun dislikedTracks(): List<Track> =
        read(dislikedTracksFile, ListSerializer(Track.serializer())) ?: emptyList()

    suspend fun saveDislikedTracks(tracks: List<Track>) =
        write(dislikedTracksFile, tracks, ListSerializer(Track.serializer()))

    /** Добавляет/обновляет дизлайкнутые треки, сохраняя порядок уже известных. */
    suspend fun mergeDislikedTracks(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        val merged = LinkedHashMap<String, Track>()
        dislikedTracks().forEach { merged[it.id] = it }
        tracks.forEach { merged[it.id] = it }
        saveDislikedTracks(merged.values.toList())
    }

    suspend fun playlists(): List<Playlist> =
        read(playlistsFile, ListSerializer(Playlist.serializer())) ?: emptyList()

    suspend fun savePlaylists(playlists: List<Playlist>) =
        write(playlistsFile, playlists, ListSerializer(Playlist.serializer()))

    private fun playlistTracksFile(kind: Long): File = File(dir, "playlist_${kind}_tracks.json")

    suspend fun playlistTracks(kind: Long): List<Track> =
        read(playlistTracksFile(kind), ListSerializer(Track.serializer())) ?: emptyList()

    suspend fun savePlaylistTracks(kind: Long, tracks: List<Track>) =
        write(playlistTracksFile(kind), tracks, ListSerializer(Track.serializer()))

    suspend fun history(): List<HistoryDay> {
        val stored = read(historyFile, ListSerializer(HistoryDay.serializer())) ?: return emptyList()
        // Храним и отдаём только последние 30 дней: старые записи отбрасываем.
        return HistoryWindow.filter(stored)
    }

    suspend fun saveHistory(days: List<HistoryDay>) =
        write(historyFile, HistoryWindow.filter(days), ListSerializer(HistoryDay.serializer()))

    suspend fun queue(): QueueSnapshot? = read(queueFile, QueueSnapshot.serializer())

    suspend fun saveQueue(snapshot: QueueSnapshot) =
        write(queueFile, snapshot, QueueSnapshot.serializer())

    suspend fun clearQueue() = withContext(Dispatchers.IO) {
        queueFile.delete()
        Unit
    }

    /** Полная очистка при выходе из аккаунта. */
    suspend fun clearAll() = withContext(Dispatchers.IO) {
        dir.listFiles()?.forEach { runCatching { it.delete() } }
        Unit
    }
}
