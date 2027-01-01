package com.ymusicfree.data.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * id трека в API бывает числом (каталог) или UUID-строкой (UGC).
 * Старые кэши содержат числа, поэтому читаем оба варианта, а пишем всегда строку.
 */
object FlexibleTrackIdSerializer : KSerializer<String> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("FlexibleTrackId", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): String {
        val jsonDecoder = decoder as? JsonDecoder ?: return decoder.decodeString()
        return jsonDecoder.decodeJsonElement().jsonPrimitive.contentOrNull ?: ""
    }

    override fun serialize(encoder: Encoder, value: String) {
        encoder.encodeString(value)
    }
}

/** Список id треков: старые кэши с числами читаются, новые пишутся строками. */
object FlexibleTrackIdListSerializer : KSerializer<List<String>> by
    ListSerializer(FlexibleTrackIdSerializer)

/** Минимальная модель трека: ровно те поля, которые использует UI. */
@Serializable
data class Artist(
    val id: Long = 0,
    val name: String = "",
    val cover: Cover? = null,
    val ogImage: String? = null,
    val genres: List<String> = emptyList(),
    val counts: ArtistCounts? = null,
) {
    /** Обложка артиста: cover.uri или ogImage. */
    val coverUri: String?
        get() = cover?.uri ?: ogImage
}

@Serializable
data class ArtistCounts(
    val tracks: Int = 0,
    val directAlbums: Int = 0,
    val alsoAlbums: Int = 0,
    val alsoTracks: Int = 0,
)

/** Статистика исполнителя из /artists/{id}/brief-info → stats. */
@Serializable
data class ArtistStats(
    /** Слушателей за последний месяц. */
    val lastMonthListeners: Int = 0,
    /** Прирост (+) или убыль (−) слушателей за месяц. */
    val lastMonthListenersDelta: Int = 0,
)

/**
 * Расширенная страница исполнителя из одного запроса brief-info:
 * сам исполнитель, статистика, популярные треки/альбомы и похожие артисты.
 */
data class ArtistPage(
    val artist: Artist,
    val stats: ArtistStats? = null,
    val popularTracks: List<Track> = emptyList(),
    val albums: List<Album> = emptyList(),
    val similarArtists: List<Artist> = emptyList(),
)

/** Одна страница треков исполнителя (/artists/{id}/tracks). */
data class ArtistTracksSlice(
    val tracks: List<Track> = emptyList(),
    val total: Int = 0,
    val hasMore: Boolean = false,
)

/** Счётчики блока «Знакомое нам» (familiar-you/info). */
data class ArtistFamiliarInfo(
    val waveTracks: Int = 0,
    val collectionTracks: Int = 0,
    val collectionAlbums: Int = 0,
) {
    val isEmpty: Boolean
        get() = waveTracks <= 0 && collectionTracks <= 0 && collectionAlbums <= 0
}

/** Содержимое блока «Знакомое нам» (familiar-you). */
data class ArtistFamiliar(
    val waveTracks: List<Track> = emptyList(),
    val collectionTracks: List<Track> = emptyList(),
    val collectionAlbums: List<Album> = emptyList(),
) {
    /** Все треки блока без дублей: сначала из коллекции, затем из волны. */
    val tracks: List<Track>
        get() = (collectionTracks + waveTracks).distinctBy { it.id }
}

/** Настройки аккаунта Яндекс Музыки (/account/settings). */
@Serializable
data class MusicAccountSettings(
    /** «Меньше ИИ»: меньше сгенерированного ИИ контента в рекомендациях. */
    val aiContentReductionEnabled: Boolean = false,
    /** Детский режим. */
    val childModEnabled: Boolean = false,
    /** Пройден ли мастер «Уточнить предпочтения». */
    val wizardIsPassed: Boolean = false,
)

/** Жанр из мастера «Уточнить предпочтения» (wizard2-new/get-genres). */
@Serializable
data class WizardGenre(
    val id: String = "",
    val title: String = "",
)

@Serializable
data class Cover(val uri: String = "", val type: String? = null)

@Serializable
data class Album(
    val id: Long = 0,
    val title: String = "",
    val year: Int? = null,
    val coverUri: String? = null,
    val ogImage: String? = null,
    val type: String? = null,
    val trackCount: Int = 0,
    val artists: List<Artist> = emptyList(),
) {
    val cover: String?
        get() = coverUri ?: ogImage

    val artistNames: String
        get() = artists.joinToString(", ") { it.name }
}

/** Громкость/энергия трека по данным Яндекса (r128). */
@Serializable
data class R128(
    val i: Float = 0f,
    val tp: Float = 0f,
)

/** Производные цвета обложки, которые отдаёт Яндекс. */
@Serializable
data class DerivedColors(
    val average: String? = null,
    val waveText: String? = null,
    val miniPlayer: String? = null,
    val accent: String? = null,
)

@Serializable
data class Track(
    @Serializable(with = FlexibleTrackIdSerializer::class)
    val id: String = "",
    val title: String = "",
    val available: Boolean = true,
    val durationMs: Long = 0,
    val artists: List<Artist> = emptyList(),
    val albums: List<Album> = emptyList(),
    val coverUri: String? = null,
    val ogImage: String? = null,
    val trackSource: String? = null,
    val error: String? = null,
    val r128: R128? = null,
    @SerialName("derivedColors") val derivedColors: DerivedColors? = null,
    // Исходные метаданные до подмены (заполняются FckCensorEngine): нужны, чтобы
    // поиск в плейлистах находил трек и по оригинальному названию, и по подменённому.
    val sourceTitle: String? = null,
    val sourceArtistNames: String? = null,
    val sourceAlbumTitles: String? = null,
) {
    val artistNames: String
        get() = artists.joinToString(", ") { it.name }.ifEmpty { "Неизвестный исполнитель" }

    val cover: String?
        get() = coverUri ?: ogImage ?: albums.firstOrNull()?.coverUri

    val durationSec: Int
        get() = (durationMs / 1000).toInt()

    /**
     * Своя загрузка (UGC). У таких треков UUID вместо числового id и нет
     * страниц альбома/исполнителя в каталоге, поэтому ссылки на них в меню
     * показывать нельзя.
     */
    val isUgc: Boolean
        get() = trackSource.equals("UGC", ignoreCase = true) || id.toLongOrNull() == null

    val album: Album?
        get() = albums.firstOrNull()

    val albumId: Long?
        get() = album?.id?.takeIf { it != 0L }

    val albumTitle: String?
        get() = album?.title?.takeIf { it.isNotBlank() }

    /** Условная «энергия» трека 0..1: громкость + длительность как эвристика. */
    val energy: Float
        get() {
            val loudness = r128?.i ?: 0f
            // r128.i обычно -20..-4 dB. Приводим к 0..1.
            val byLoudness = ((loudness + 20f) / 16f).coerceIn(0f, 1f)
            val byLength = (durationMs / 1000f / 300f).coerceIn(0f, 1f)
            return (byLoudness * 0.75f + byLength * 0.25f).coerceIn(0.15f, 1f)
        }
}

@Serializable
data class Playlist(
    val kind: Long = 0,
    val uid: Long = 0,
    val title: String = "",
    /** Серверный идентификатор плейлиста (у «Мне нравится» — `lk.<uuid>`). */
    val playlistUuid: String? = null,
    val description: String? = null,
    val trackCount: Int = 0,
    val revision: Int = 0,
    /** "public" или "private"; null — неизвестно (старый кэш). */
    val visibility: String? = null,
    val owner: PlaylistOwner? = null,
    val cover: Cover? = null,
    /** Готовая Open Graph-обложка: есть и у плейлистов с автоматической обложкой. */
    val ogImage: String? = null,
    /** Дополнительная готовая обложка из ответа API. */
    val image: String? = null,
    @SerialName("coverWithoutText") val coverWithoutText: Cover? = null,
    /** Число лайков (у лайкнутых чужих плейлистов из коллекции). */
    val likesCount: Int = 0,
    /** Лайкнут ли плейлист текущим пользователем (для чужих/Я.М. из «Вам понравилось»). */
    val likedByMe: Boolean = false,
) {
    /**
     * Лучшая доступная обложка плейлиста.
     *
     * У плейлистов с автоматической (составной) обложкой поля `cover` может не быть,
     * зато API отдаёт `ogImage` / `image`. Если нет и их — используем обложку
     * первого трека, которую подставляет ViewModel.
     */
    val coverUri: String?
        get() = cover?.uri?.takeIf { it.isNotBlank() }
            ?: ogImage?.takeIf { it.isNotBlank() }
            ?: image?.takeIf { it.isNotBlank() }
            ?: coverWithoutText?.uri?.takeIf { it.isNotBlank() }

    /** Служебный флаг для виртуального плейлиста «Мне нравится». */
    val isLiked: Boolean
        get() = kind == LIKED_KIND

    /** Служебный флаг для виртуального плейлиста «Мои дизлайки». */
    val isDisliked: Boolean
        get() = kind == DISLIKED_KIND

    /** Служебный флаг для виртуального плейлиста «История». */
    val isHistory: Boolean
        get() = kind == HISTORY_KIND

    /** Виртуальный плейлист (лайки, дизлайки, скачанное, история) — его нельзя удалить/изменить на сервере. */
    val isVirtual: Boolean
        get() = kind < 0L

    companion object {
        /** Отрицательный kind не пересекается с реальными плейлистами Яндекса. */
        const val LIKED_KIND = -1L
        /** Серверный kind плейлиста «Мне нравится» в API Яндекса. */
        const val LIKED_SERVER_KIND = 3L
        /** Виртуальный плейлист «Скачанные». */
        const val DOWNLOADS_KIND = -2L
        /** Виртуальный плейлист «Мои дизлайки». */
        const val DISLIKED_KIND = -3L
        /** Виртуальный плейлист «История прослушиваний». */
        const val HISTORY_KIND = -4L
    }
}

/** Ссылка на трек в истории: id и альбом, пока сервер не отдал полную модель. */
@Serializable
data class HistoryTrackRef(
    @Serializable(with = FlexibleTrackIdSerializer::class)
    val trackId: String = "",
    val albumId: Long? = null,
    val track: Track? = null,
)

/**
 * Одна сессия прослушивания из истории Яндекс.Музыки.
 *
 * `type` — источник: `playlist`, `wave`, `search` или `other`.
 * Треки лежат в том порядке, в котором они играли внутри сессии.
 */
@Serializable
data class HistorySession(
    val type: String = "other",
    val title: String = "",
    val subtitle: String? = null,
    val coverUri: String? = null,
    val tracks: List<HistoryTrackRef> = emptyList(),
    /** Данные контекста, нужные для дозагрузки названия/обложки. */
    val contextUid: Long? = null,
    val contextKind: Long? = null,
    val contextSeeds: List<String> = emptyList(),
) {
    /** Треки, у которых уже есть полные метаданные. */
    val resolvedTracks: List<Track>
        get() = tracks.mapNotNull { it.track }

    /** Осталось ли что-то догрузить через /music-history/items. */
    val needsResolution: Boolean
        get() = tracks.any { it.track == null } ||
            (type == "playlist" && title.isBlank() && contextUid != null && contextKind != null) ||
            (type == "wave" && title.isBlank() && contextSeeds.isNotEmpty())
}

/** Один день истории: вкладка с датой и сессиями прослушивания. */
@Serializable
data class HistoryDay(
    val date: String = "",
    val sessions: List<HistorySession> = emptyList(),
) {
    val trackCount: Int
        get() = sessions.sumOf { it.tracks.size }

    val needsResolution: Boolean
        get() = sessions.any { it.needsResolution }
}

@Serializable
data class PlaylistOwner(val uid: Long = 0, val login: String = "", val name: String = "")

@Serializable
data class PlaylistsResponse(val result: List<Playlist> = emptyList())

/** Ответ users-playlists-list убран в result:[...] с разной глубиной, парсим вручную при надобности. */

@Serializable
data class SearchTracks(
    @Serializable(with = FlexibleTrackIdSerializer::class)
    val id: String = "",
    val title: String = "",
    val available: Boolean = true,
    val durationMs: Long = 0,
    val artists: List<Artist> = emptyList(),
    val albums: List<Album> = emptyList(),
    val coverUri: String? = null,
)

@Serializable
data class SearchResult(
    val best: JsonObject? = null,
    val tracks: SearchSection? = null,
    val artists: SearchSection? = null,
    val albums: SearchSection? = null,
    val playlists: SearchSection? = null,
)

@Serializable
data class SearchSection(
    val total: Int = 0,
    val results: JsonElement? = null,
)

@Serializable
data class SuggestionsItem(
    val type: String = "",
    val title: String? = null,
    val id: String? = null,
)

@Serializable
data class Suggestions(
    val best: JsonObject? = null,
    val suggestions: List<SuggestionsItem> = emptyList(),
)

/** Полный результат поиска: треки, исполнители, альбомы. */
data class SearchBundle(
    val tracks: List<Track> = emptyList(),
    val artists: List<Artist> = emptyList(),
    val albums: List<Album> = emptyList(),
    val tracksTotal: Int = 0,
    val artistsTotal: Int = 0,
    val albumsTotal: Int = 0,
)

/** Откуда сейчас играет очередь — для подписи на главной и в мини-плеере. */
@Serializable
enum class QueueKind {
    WAVE,
    LIKED,
    DISLIKED,
    PLAYLIST,
    ALBUM,
    ARTIST,
    SEARCH,
    DOWNLOADED,
    OTHER,
}

@Serializable
data class QueueSource(
    val kind: QueueKind = QueueKind.OTHER,
    val title: String = "",
    val subtitle: String? = null,
    val coverUri: String? = null,
    /** Контекст прослушивания для отчёта в Яндекс: "playlist", "wave", "search" или null. */
    val context: String? = null,
    /** Идентификатор контекста (например, "uid:kind" для плейлиста, "seeds" для волны). */
    val contextItem: String? = null,
    /** ID плейлиста для отчёта (например, "uid:kind"). */
    val playlistId: String? = null,
    /** ID альбома трека для отчёта. */
    val albumId: Long? = null,
    /** Значение `from` для отчёта о прослушивании (например, "desktop-sidebar-radio-default"). */
    val from: String? = null,
)

/** ── Подмены FckCensor ───────────────────────────────────────────────── */

/** Тип спуфа: подмена метаданных трека/альбома/артиста. */
data class SpoofData(
    val id: String,
    val title: String? = null,
    val artists: List<Artist>? = null,
    val coverUri: String? = null,
    val error: String? = null,
    val available: Boolean? = null,
)

/** Тип записи в tracks (локальная или удалённая замена аудио). */
sealed interface AudioSource {
    data class Remote(val url: String) : AudioSource
    data class LocalFile(val path: String) : AudioSource
    data object Original : AudioSource
}

/** Приоритет подмены: local — локальный файл первым, remote — интернет первым. */
enum class ReplacementPriority { LOCAL, REMOTE }

/** Исключение: для трека подмены отключены совсем. */
data class ReplacementException(val trackId: String)
