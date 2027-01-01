package com.ymusicfree.spoof

import com.ymusicfree.data.model.Album
import com.ymusicfree.data.model.Artist
import com.ymusicfree.data.model.Cover
import com.ymusicfree.data.model.Track
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

/**
 * Порт структур данных аддона FckCensor.
 *
 * Формат удалённого списка — `list_v2.json` из репозиториев Hazzz895/FckCensorData
 * и fcensor-data/FkCensorData.
 * Формат локального конфига — `fckcensor-local-config` v1 (совместим с десктопом).
 */

// ── Удалённые (автоматические) подмены ────────────────────────────────────

/** Разобранная аудио-замена: готовый URL и длительность из списка (если есть). */
data class RemoteAudio(
    val url: String,
    val durationMs: Long? = null,
)

@Serializable
data class RemoteTrackSpoof(
    val title: String? = null,
    val artists: List<Artist>? = null,
    val coverUri: String? = null,
    val error: String? = null,
    val available: Boolean? = null,
    val durationMs: Long? = null,
)

@Serializable
data class RemoteAlbumSpoof(
    val title: String? = null,
    val coverUri: String? = null,
    val artists: List<Artist>? = null,
    /** Содержимое альбома из списка FkCensorData: тома с id треков (объекты {id} или числа). */
    val volumes: List<List<JsonElement>> = emptyList(),
    /** Дата релиза ISO-8601, например 2019-02-01T00:00:00+03:00. */
    val releaseDate: String? = null,
)

@Serializable
data class RemoteArtistSpoof(
    val name: String? = null,
    val coverUri: String? = null,
)

@Serializable
data class ArtistInsertions(
    val tracks: List<InsertionItem> = emptyList(),
    val albums: List<InsertionItem> = emptyList(),
)

@Serializable
data class InsertionItem(
    val releaseId: String = "",
    val index: Int? = null,
)

/**
 * Запись хранилища. В реальном списке `tracks` приходит как число (индекс в
 * шаблоне) или объект {url, durationMs}, а `trackIds` — как смесь объектов
 * {id, durationMs} и голых чисел. Поэтому тип общий: JsonElement.
 */
@Serializable
data class TracksStorage(
    val urlTemplate: String? = null,
    val tracks: Map<String, JsonElement> = emptyMap(),
    val trackIds: List<JsonElement> = emptyList(),
    val supportedVersions: JsonElement? = null,
)

@Serializable
data class RemoteSourceData(
    val tracks: Map<String, RemoteTrackSpoof> = emptyMap(),
    val albums: Map<String, RemoteAlbumSpoof> = emptyMap(),
    val artists: Map<String, RemoteArtistSpoof> = emptyMap(),
    val artistsInsertions: Map<String, ArtistInsertions> = emptyMap(),
    val tracksStorages: List<TracksStorage> = emptyList(),
    val supportedVersions: JsonElement? = null,
)

@Serializable
data class RemoteList(
    val sources: List<RemoteSourceData> = emptyList(),
)

// ── Локальные (пользовательские) подмены ──────────────────────────────────

/**
 * Локальная замена аудио. `filePath` — путь к файлу внутри приложения,
 * `priority` — приоритет относительно удалённых источников.
 */
@Serializable
data class LocalTrackRecord(
    val id: String,
    val fileName: String? = null,
    val priority: String = "local",
) {
    val hasAudio: Boolean get() = !fileName.isNullOrBlank()
    val remoteFirst: Boolean get() = priority == "remote"
}

/** Метаданные трека, сохраняемые локально (частичное переопределение). */
@Serializable
data class LocalTrackSpoof(
    val title: String? = null,
    val artists: List<Artist>? = null,
    val coverUri: String? = null,
    val error: String? = null,
    val available: Boolean? = null,
    val durationMs: Long? = null,
    /** Исходные значения — нужны для отката подмены и для экспорта конфига. */
    val originalTitle: String? = null,
    val originalArtists: List<Artist>? = null,
    val originalCoverUri: String? = null,
) {
    /** Есть ли реально заменённое поле (исходники сами по себе подменой не считаются). */
    val hasReplacement: Boolean
        get() = title != null || artists != null || coverUri != null ||
            error != null || available != null || durationMs != null
}

@Serializable
data class LocalAlbumSpoof(
    val title: String? = null,
    val coverUri: String? = null,
)

@Serializable
data class LocalArtistSpoof(
    val name: String? = null,
    val coverUri: String? = null,
)

@Serializable
data class LocalConfigTables(
    val tracks: List<LocalTrackRecord> = emptyList(),
    val track_spoofs: Map<String, LocalTrackSpoof> = emptyMap(),
    val album_spoofs: Map<String, LocalAlbumSpoof> = emptyMap(),
    val artists_spoofs: Map<String, LocalArtistSpoof> = emptyMap(),
    val artists_insertions: Map<String, ArtistInsertions> = emptyMap(),
    /** Правила из формата десктопного аддона (artist + title + uri). Совпадают по имени+артисту в рантайме. */
    val desktop_rules: List<DesktopTrackRule> = emptyList(),
)

/** Правило подмены из десктопного файла fckcensor_rules.json. */
@Serializable
data class DesktopTrackRule(
    val artist: String = "",
    val title: String = "",
    val uri: String? = null,
    val name: String? = null,
)

@Serializable
data class LocalConfigFile(
    val format: String = FORMAT,
    val version: Int = 1,
    val app: String = "FckCensor",
    val addonVersion: String = "",
    val exportedAt: String = "",
    val tables: LocalConfigTables = LocalConfigTables(),
) {
    companion object {
        const val FORMAT = "fckcensor-local-config"
    }
}

// ── Формат десктопного конфига (data в base64) ────────────────────────────

@Serializable
data class DesktopSerializedFile(
    @SerialName("__fckCensorFile") val fckCensorFile: Boolean = false,
    val kind: String = "blob",
    val name: String? = null,
    val type: String = "application/octet-stream",
    val data: String = "",
)

@Serializable
data class DesktopTrackRecord(
    val id: String,
    val data: DesktopSerializedFile? = null,
    val priority: String? = null,
    /**
     * Имя файла во внутренней папке подмен. Используется в «лёгком» экспорте
     * без встроенного аудио: при импорте на этом же устройстве файл находится
     * по имени и запись не теряется.
     */
    val fileName: String? = null,
)

@Serializable
data class DesktopTables(
    val tracks: List<DesktopTrackRecord> = emptyList(),
    val track_spoofs: Map<String, LocalTrackSpoof> = emptyMap(),
    val album_spoofs: Map<String, LocalAlbumSpoof> = emptyMap(),
    val artists_spoofs: Map<String, LocalArtistSpoof> = emptyMap(),
    val artists_insertions: Map<String, ArtistInsertions> = emptyMap(),
    /** Встроенные обложки локальных подмен: id трека -> файл в base64. */
    val cover_data: Map<String, DesktopSerializedFile> = emptyMap(),
    /** Правила из десктопного fckcensor_rules.json. */
    val desktop_rules: List<DesktopTrackRule> = emptyList(),
)

@Serializable
data class DesktopConfigFile(
    val format: String = "",
    val version: Int = 0,
    val tables: DesktopTables = DesktopTables(),
)

/** Результат применения подмен к списку треков (для UI-индикаторов). */
data class SpoofedEntity(
    val original: Track,
    val spoofed: Track,
    val audioReplacement: Boolean,
    val metadataSpoof: Boolean,
)

fun Track.applyMetadata(spoof: RemoteTrackSpoof): Track =
    copy(
        title = spoof.title ?: title,
        artists = spoof.artists ?: artists,
        coverUri = spoof.coverUri ?: coverUri,
        error = spoof.error ?: error,
        available = spoof.available ?: available,
        durationMs = spoof.durationMs ?: durationMs,
    )

fun Album.applyMetadata(spoof: RemoteAlbumSpoof): Album =
    copy(title = spoof.title ?: title, coverUri = spoof.coverUri ?: coverUri)

fun Artist.applyMetadata(spoof: RemoteArtistSpoof): Artist = copy(
    name = spoof.name ?: name,
    cover = when {
        spoof.coverUri == null -> cover
        cover == null -> Cover(uri = spoof.coverUri)
        else -> cover.copy(uri = spoof.coverUri)
    },
)