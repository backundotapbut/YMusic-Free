package com.ymusicfree.ui

import com.ymusicfree.data.model.Playlist
import com.ymusicfree.data.model.Track

/** Состояние пикера плейлистов (для добавления/удаления трека). */
data class PlaylistPickerState(
    val track: Track? = null,
    val items: List<PlaylistPickerItem> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val busyKind: Long? = null,
)

/** Элемент пикера: плейлист + флаг, что трек уже в нём. */
data class PlaylistPickerItem(
    val playlist: Playlist,
    val containsTrack: Boolean = false,
)
