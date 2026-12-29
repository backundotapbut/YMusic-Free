package com.ymusicfree.data.model

/** Идентификаторы категорий страницы «Коллекция» (вкладка «Тренды»). */
object LandingCategory {
    const val FOR_YOU = "foryou"
    const val TRENDS = "popular"
    const val NEW_RELEASES = "new_releases"
    const val IN_STYLE = "in_style"
    const val PREMIERE = "premiere"
    const val PERSONAL = "personal"
}

/** Тип карточки в секции коллекции. */
enum class LandingCardKind { ALBUM, PLAYLIST, ARTIST }

/** Одна карточка горизонтальной ленты или сетки коллекции. */
data class LandingCard(
    val kind: LandingCardKind,
    val id: String = "",
    val title: String = "",
    val subtitle: String = "",
    val coverUri: String? = null,
    val album: Album? = null,
    val playlist: Playlist? = null,
    val artist: Artist? = null,
)

/** Как рисовать секцию коллекции на экране. */
enum class LandingSectionStyle {
    /** Горизонтальная лента карточек. */
    CARDS,
    /** Сетка карточек в два столбца. */
    GRID,
    /** Плейлист-шапка с кнопками и списком треков. */
    PLAYLIST,
    /** Просто список треков (например, чарт). */
    TRACKS,
    /** Несколько групп «В стиле {артист}» с альбомами. */
    IN_STYLE,
}

/** Группа «В стиле {артист}»: сам артист и его альбомы. */
data class InStyleGroup(
    val artist: Artist,
    val albums: List<LandingCard> = emptyList(),
)

/** Секция страницы коллекции, полученная из блока landing. */
data class LandingSection(
    val id: String = "",
    val type: String = "",
    val title: String = "",
    val description: String? = null,
    val style: LandingSectionStyle = LandingSectionStyle.CARDS,
    val cards: List<LandingCard> = emptyList(),
    val tracks: List<Track> = emptyList(),
    val playlist: Playlist? = null,
    val coverUri: String? = null,
    val groups: List<InStyleGroup> = emptyList(),
)

/** Описание блока из /landing/skeleton/main (id, тип, заголовок, ссылка на источник). */
data class LandingBlockRef(
    val id: String = "",
    val type: String = "",
    val title: String = "",
    val description: String? = null,
    val sourceUri: String? = null,
    val playlistType: String? = null,
)

/** Вкладка коллекции (foryou — «Для вас», popular — «Тренды») со списком блоков. */
data class LandingTab(
    val id: String = "",
    val title: String = "",
    val blocks: List<LandingBlockRef> = emptyList(),
)
