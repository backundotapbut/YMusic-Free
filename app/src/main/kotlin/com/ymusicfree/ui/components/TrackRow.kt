package com.ymusicfree.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ymusicfree.data.model.Artist
import com.ymusicfree.data.model.Track

/** Показывать ли облачко «в кэше» в слоте слева от «трёх точек». */
val LocalShowCacheState = staticCompositionLocalOf { false }

/** Показывать ли значок загрузки (Скачать/Скачано) слева от «трёх точек». */
val LocalShowDownloadIcon = staticCompositionLocalOf { false }

/**
 * Строка трека. Используется на главной, в плейлистах, поиске и на страницах
 * исполнителя/альбома.
 *
 * Тап по строке запускает трек; тап по имени исполнителя открывает страницу
 * исполнителя; в меню «⋮» есть переход к альбому и исполнителю.
 */
@Composable
fun TrackRow(
    track: Track,
    playing: Boolean,
    downloaded: Boolean,
    cached: Boolean = false,
    isSpoofed: Boolean = false,
    showSpoofIndicator: Boolean = true,
    /** Показывать ли название альбома рядом с исполнителем (по умолчанию скрыто). */
    showAlbum: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    downloadProgress: Float? = null,
    isLiked: Boolean = false,
    onDownload: (() -> Unit)? = null,
    onDeleteDownload: (() -> Unit)? = null,
    onArtistClick: ((Artist) -> Unit)? = null,
    onAlbumClick: (() -> Unit)? = null,
    onLike: (() -> Unit)? = null,
    onPlayOriginal: (() -> Unit)? = null,
    onReplaceAudio: (() -> Unit)? = null,
    onReplaceCover: (() -> Unit)? = null,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val openGlobalMenu = LocalTrackMenuOpener.current
    val unavailable = !track.available

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverArt(track = track, boxSize = 48.dp, corner = 10.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (playing) {
                        MaterialTheme.colorScheme.primary
                    } else if (unavailable) {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isSpoofed && showSpoofIndicator) {
                    Icon(
                        imageVector = Icons.Filled.Sync,
                        contentDescription = "Подмена аудио",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(14.dp).padding(horizontal = 4.dp),
                    )
                }
                if (unavailable) {
                    Icon(
                        imageVector = Icons.Filled.Error,
                        contentDescription = "Трек недоступен",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(14.dp).padding(horizontal = 4.dp),
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = track.artistNames,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val albumTitle = track.albumTitle
                if (showAlbum && albumTitle != null) {
                    Text(
                        text = " · $albumTitle",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        val showCacheState = LocalShowCacheState.current
        val showDownloadIcon = LocalShowDownloadIcon.current
        if (downloadProgress != null) {
            Box(modifier = Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    progress = { downloadProgress.coerceIn(0f, 1f) },
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                )
            }
        } else if (showCacheState && cached && !downloaded) {
            // Облачко кэша — на месте кнопки загрузки (слева от «трёх точек»),
            // приглушённым цветом, чтобы не спорить с акцентными элементами.
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .then(
                        if (onDownload != null) {
                            Modifier.clickable(onClick = onDownload)
                        } else {
                            Modifier
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.CloudDone,
                    contentDescription = if (onDownload != null) "В кэше — скачать в память" else "В кэше",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.size(20.dp),
                )
            }
        } else if (showDownloadIcon && onDownload != null) {
            IconButton(onClick = onDownload, modifier = Modifier.size(40.dp)) {
                Icon(
                    imageVector = if (downloaded) Icons.Filled.DownloadDone else Icons.Filled.Download,
                    contentDescription = if (downloaded) "Скачано" else "Скачать",
                    tint = if (downloaded) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        Box {
            IconButton(
                onClick = {
                    if (openGlobalMenu != null) openGlobalMenu(track) else menuOpen = true
                },
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    Icons.Filled.MoreVert,
                    contentDescription = "Ещё",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
            ) {
                if (onAlbumClick != null) {
                    DropdownMenuItem(
                        text = { Text("Открыть альбом") },
                        leadingIcon = { Icon(Icons.Filled.Album, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onAlbumClick()
                        },
                    )
                }
                // Каждый артист трека — отдельный пункт меню.
                track.artists.forEach { artist ->
                    if (onArtistClick != null) {
                        DropdownMenuItem(
                            text = { Text("Исполнитель: ${artist.name}") },
                            leadingIcon = { Icon(Icons.Filled.Person, contentDescription = null) },
                            onClick = {
                                menuOpen = false
                                onArtistClick(artist)
                            },
                        )
                    }
                }
                if (onDownload != null || onDeleteDownload != null) {
                    if (downloaded && onDeleteDownload != null) {
                        DropdownMenuItem(
                            text = { Text("Удалить загрузку") },
                            leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                            onClick = {
                                menuOpen = false
                                onDeleteDownload?.invoke()
                            },
                        )
                    } else if (!downloaded) {
                        DropdownMenuItem(
                            text = { Text("Скачать") },
                            leadingIcon = { Icon(Icons.Filled.Download, contentDescription = null) },
                            onClick = {
                                menuOpen = false
                                onDownload?.invoke()
                            },
                        )
                    }
                }
                if (onLike != null) {
                    DropdownMenuItem(
                        text = { Text(if (isLiked) "Убрать лайк" else "Мне нравится") },
                        leadingIcon = {
                            Icon(
                                if (isLiked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                                contentDescription = null,
                            )
                        },
                        onClick = {
                            menuOpen = false
                            onLike()
                        },
                    )
                }
                if (onPlayOriginal != null && isSpoofed) {
                    DropdownMenuItem(
                        text = { Text("Играть оригинал (без подмены)") },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onPlayOriginal()
                        },
                    )
                }
                if (unavailable && onReplaceAudio != null) {
                    DropdownMenuItem(
                        text = { Text("Заменить треком из файла") },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onReplaceAudio()
                        },
                    )
                }
                if (unavailable && onReplaceCover != null) {
                    DropdownMenuItem(
                        text = { Text("Заменить обложку из файла") },
                        leadingIcon = { Icon(Icons.Filled.Image, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onReplaceCover()
                        },
                    )
                }
            }
        }
    }
}

/** Компактная карточка артиста для результатов поиска. */
@Composable
fun ArtistRow(
    name: String,
    subtitle: String?,
    coverUri: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isSpoofed: Boolean = false,
    onCoverClick: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverArt(
            track = Track(
                id = name.hashCode().toString(),
                title = name,
                coverUri = coverUri,
            ),
            boxSize = 48.dp,
            corner = 24.dp,
            onClick = onCoverClick,
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (isSpoofed) {
            Icon(
                imageVector = Icons.Filled.Sync,
                contentDescription = "Подмена аудио",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** Компактная карточка альбома для результатов поиска. */
@Composable
fun AlbumRow(
    title: String,
    subtitle: String?,
    coverUri: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isSpoofed: Boolean = false,
    onCoverClick: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverArt(
            track = Track(
                id = title.hashCode().toString(),
                title = title,
                coverUri = coverUri,
            ),
            boxSize = 48.dp,
            corner = 10.dp,
            onClick = onCoverClick,
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (isSpoofed) {
            Icon(
                imageVector = Icons.Filled.Sync,
                contentDescription = "Подмена аудио",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** Небольшая скруглённая иконка-кнопка. */
@Composable
fun RoundIconButton(
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
    background: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Transparent,
) {
    Box(
        modifier = modifier
            .size(40.dp)
            .clickable { onClick() }
            .then(
                if (background != androidx.compose.ui.graphics.Color.Transparent) {
                    Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(background)
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(22.dp),
        )
    }
}
