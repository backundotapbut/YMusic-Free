package com.ymusicfree.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Report
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ymusicfree.R
import com.ymusicfree.data.model.Artist
import com.ymusicfree.data.model.Track
import com.ymusicfree.ui.PlaylistPickerItem
import com.ymusicfree.ui.PlaylistPickerState
import com.ymusicfree.ui.theme.LocalReduceMotion

/** Позволяет любой строке трека открыть общее меню, размещённое в MainActivity. */
val LocalTrackMenuOpener = compositionLocalOf<((Track) -> Unit)?> { null }

/**
 * Общее контекстное меню трека в стиле «жидкое стекло».
 *
 * Живёт поверх всего интерфейса, поэтому одинаково работает и из списков,
 * и из полноэкранного плеера.
 */
@Composable
fun TrackMenuOverlay(
    track: Track?,
    isLiked: Boolean,
    isDisliked: Boolean,
    isDownloaded: Boolean,
    downloadProgress: Float?,
    isSpoofed: Boolean,
    onDismiss: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleDislike: () -> Unit,
    onDownload: () -> Unit,
    onDeleteDownload: () -> Unit,
    onRedownload: (() -> Unit)? = null,
    onShare: () -> Unit,
    onCopyLink: (() -> Unit)? = null,
    onInfo: () -> Unit,
    onOpenAlbum: (() -> Unit)?,
    onOpenArtist: (Artist) -> Unit,
    onPlayOriginal: (() -> Unit)?,
    onPlayWaveFromTrack: (() -> Unit)?,
    onOpenReplacements: (() -> Unit)? = null,
    onSaveCover: (() -> Unit)? = null,
    /** Загрузить трек в дисковый кэш (не скачивать навсегда). */
    onDownloadToCache: (() -> Unit)? = null,
    /** Трек уже в дисковом кэше (иконка «в кэше» показана в строке). */
    isCached: Boolean = false,
    /** Информация об онлайн-подмене (если есть). */
    onlineSpoofInfo: com.ymusicfree.spoof.FckCensorEngine.OnlineSpoofInfo? = null,
    /** Показать пункт «Информация об онлайн-подмене». */
    onShowOnlineSpoofInfo: (() -> Unit)? = null,
    /** Показать пункт «Сообщить о цензуре». */
    canReportCensor: Boolean = false,
    onReportCensor: (() -> Unit)? = null,
    /** Принудительно ли отключена любая подмена для трека. */
    isSpoofDisabled: Boolean = false,
    /** Переключить персональный запрет подмены для трека. */
    onToggleSpoofDisabled: (() -> Unit)? = null,
    bottomPadding: Dp = 0.dp,
    /** Видимость для плавного выдвижения/скрытия панели; данные остаются, пока идёт анимация. */
    visible: Boolean = true,
) {
    if (track == null) return
    // Те же иконки сердца, что в полноэкранном плеере и уведомлении:
    // заполненное сердце — лайк, перечёркнутое — дизлайк.
    val likeIcon = ImageVector.vectorResource(
        if (isLiked) R.drawable.ic_heart_filled else R.drawable.ic_heart_outline,
    )
    val dislikeIcon = ImageVector.vectorResource(
        if (isDisliked) R.drawable.ic_heart_crossed_filled else R.drawable.ic_heart_crossed_outline,
    )
    val reduceMotion = LocalReduceMotion.current
    OverlayScrim(onDismiss = onDismiss) {
        // Панель выезжает снизу, как очередь в полноэкранном плеере; затемнение
        // и размытие фона анимируются на уровне MainActivity.
        AnimatedVisibility(
            visible = visible,
            enter = if (reduceMotion) {
                fadeIn(tween(0))
            } else {
                slideInVertically(
                    initialOffsetY = { it },
                    animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
                )
            },
            exit = if (reduceMotion) {
                fadeOut(tween(0))
            } else {
                slideOutVertically(
                    targetOffsetY = { it },
                    animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                )
            },
            modifier = Modifier.fillMaxSize(),
        ) {
        AppMenuPanel(
            onDismiss = onDismiss,
            bottomPadding = bottomPadding,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverArt(track = track, boxSize = 52.dp, corner = 12.dp)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = track.artistNames,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Закрыть", tint = MaterialTheme.colorScheme.onSurface)
                }
            }

            MenuDivider()
            MenuAction(
                icon = Icons.Filled.PlayArrow,
                label = "Играть следующим",
                onClick = onPlayNext,
            )
            MenuAction(
                icon = Icons.AutoMirrored.Filled.QueueMusic,
                label = "Добавить в очередь",
                onClick = onAddToQueue,
            )
            MenuAction(
                icon = Icons.Filled.PlaylistAdd,
                label = "Добавить в плейлист",
                onClick = onAddToPlaylist,
            )
            MenuDivider()

            MenuAction(
                icon = likeIcon,
                label = if (isLiked) "Убрать лайк" else "Мне нравится",
                tint = if (isLiked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                onClick = onToggleLike,
            )
            MenuAction(
                icon = dislikeIcon,
                label = if (isDisliked) "Убрать дизлайк" else "Не нравится",
                tint = if (isDisliked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                onClick = onToggleDislike,
            )
            if (isDownloaded) {
                MenuAction(
                    icon = Icons.Filled.DownloadDone,
                    label = "Удалить загрузку",
                    tint = MaterialTheme.colorScheme.primary,
                    onClick = onDeleteDownload,
                )
                if (onRedownload != null) {
                    MenuAction(
                        icon = Icons.Filled.Refresh,
                        label = "Перекачать трек",
                        onClick = onRedownload,
                    )
                }
            } else {
                MenuAction(
                    icon = Icons.Filled.Download,
                    label = if (downloadProgress != null) {
                        "Скачивание… ${(downloadProgress.coerceIn(0f, 1f) * 100).toInt()}%"
                    } else {
                        "Скачать"
                    },
                    enabled = downloadProgress == null,
                    trailing = if (downloadProgress != null) {
                        {
                            CircularProgressIndicator(
                                progress = { downloadProgress.coerceIn(0f, 1f) },
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    } else {
                        null
                    },
                    onClick = onDownload,
                )
            }
            // Загрузка в дисковый кэш (не навсегда) для треков, которые ещё не скачаны и не в кэше.
            if (!isDownloaded && !isCached && onDownloadToCache != null) {
                MenuAction(
                    icon = Icons.Filled.CloudDone,
                    label = "Загрузить в кэш",
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                    onClick = onDownloadToCache,
                )
            }
            // У загруженных пользователем (UGC) треков нет каталожной страницы —
            // делиться ими нельзя.
            if (!track.isUgc) {
                MenuAction(
                    icon = Icons.Filled.Share,
                    label = "Поделиться",
                    onClick = onShare,
                )
                if (onCopyLink != null) {
                    MenuAction(
                        icon = Icons.Filled.Link,
                        label = "Скопировать ссылку",
                        onClick = onCopyLink,
                    )
                }
            }
            MenuAction(
                icon = Icons.Filled.Info,
                label = "Информация о треке",
                onClick = onInfo,
            )
            MenuAction(
                icon = Icons.Filled.Image,
                label = "Сохранить обложку в галерею",
                onClick = { onSaveCover?.invoke() },
            )

            // У UGC-треков нет каталоговых страниц альбома и исполнителя.
            val showAlbumPage = onOpenAlbum != null && !track.isUgc
            val showArtistPages = !track.isUgc && track.artists.any { it.name.isNotBlank() }
            if (showAlbumPage || showArtistPages || (isSpoofed && onPlayOriginal != null) ||
                onPlayWaveFromTrack != null || onOpenReplacements != null ||
                onToggleSpoofDisabled != null
            ) {
                MenuDivider()
            }
            if (showAlbumPage) {
                MenuAction(
                    icon = Icons.Filled.Album,
                    label = "Открыть альбом",
                    onClick = onOpenAlbum,
                )
            }
            if (showArtistPages) {
                track.artists.forEach { artist ->
                    if (artist.name.isNotBlank()) {
                        MenuAction(
                            icon = Icons.Filled.Person,
                            label = "Исполнитель: ${artist.name}",
                            onClick = { onOpenArtist(artist) },
                        )
                    }
                }
            }
            if (isSpoofed && onPlayOriginal != null) {
                MenuAction(
                    icon = Icons.AutoMirrored.Filled.OpenInNew,
                    label = "Играть оригинал (без подмены)",
                    tint = MaterialTheme.colorScheme.primary,
                    onClick = onPlayOriginal,
                )
            }
            onToggleSpoofDisabled?.let {
                MenuAction(
                    icon = Icons.Filled.Sync,
                    label = if (isSpoofDisabled) {
                        "Включить подмену для трека"
                    } else {
                        "Отключить подмену для трека"
                    },
                    tint = if (isSpoofDisabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    onClick = onToggleSpoofDisabled,
                )
            }
            onPlayWaveFromTrack?.let {
                MenuAction(
                    icon = Icons.AutoMirrored.Filled.QueueMusic,
                    label = "Моя волна по треку",
                    tint = MaterialTheme.colorScheme.primary,
                    onClick = it,
                )
            }
            onlineSpoofInfo?.takeIf { it.hasAny }?.let { info ->
                MenuAction(
                    icon = Icons.Filled.Info,
                    label = "Информация об онлайн-подмене",
                    tint = MaterialTheme.colorScheme.primary,
                    onClick = { onShowOnlineSpoofInfo?.invoke() },
                )
            }
            onOpenReplacements?.let {
                MenuAction(
                    icon = Icons.Filled.Tune,
                    label = "Подмены трека…",
                    tint = if (!track.available || isSpoofed) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    onClick = it,
                )
            }
            if (canReportCensor && onReportCensor != null) {
                MenuDivider()
                MenuAction(
                    icon = Icons.Filled.Report,
                    label = "Сообщить о цензуре",
                    tint = MaterialTheme.colorScheme.error,
                    onClick = onReportCensor,
                )
            }
        }
        }
    }
}

/** Шторка «Добавить в плейлист» с галочками и индикатором операции. */
@Composable
fun PlaylistPickerOverlay(
    state: PlaylistPickerState,
    onDismiss: () -> Unit,
    onToggle: (Long) -> Unit,
    bottomPadding: Dp = 0.dp,
    visible: Boolean = true,
) {
    val track = state.track ?: return
    val reduceMotion = LocalReduceMotion.current
    OverlayScrim(onDismiss = onDismiss) {
        AnimatedVisibility(
            visible = visible,
            enter = if (reduceMotion) {
                fadeIn(tween(0))
            } else {
                slideInVertically(
                    initialOffsetY = { it },
                    animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
                )
            },
            exit = if (reduceMotion) {
                fadeOut(tween(0))
            } else {
                slideOutVertically(
                    targetOffsetY = { it },
                    animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                )
            },
            modifier = Modifier.fillMaxSize(),
        ) {
        AppMenuPanel(
            onDismiss = onDismiss,
            bottomPadding = bottomPadding,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverArt(track = track, boxSize = 48.dp, corner = 12.dp)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Добавить в плейлист",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Закрыть", tint = MaterialTheme.colorScheme.onSurface)
                }
            }

            state.error?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
                )
            }

            when {
                state.loading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(132.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(28.dp),
                            strokeWidth = 3.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                state.items.isEmpty() -> {
                    Text(
                        text = "Плейлисты не найдены",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                        modifier = Modifier.padding(18.dp),
                    )
                }

                else -> {
                    LazyColumn(modifier = Modifier.heightIn(max = 440.dp)) {
                        items(state.items, key = { it.playlist.kind }) { item ->
                            PlaylistPickerRow(
                                item = item,
                                busy = state.busyKind == item.playlist.kind,
                                enabled = state.busyKind == null,
                                onClick = { onToggle(item.playlist.kind) },
                            )
                        }
                        item {
                            Text(
                                text = "Нажмите на плейлист, чтобы добавить или убрать трек",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun PlaylistPickerRow(
    item: PlaylistPickerItem,
    busy: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val playlist = item.playlist
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled && !busy, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverArt(
            track = Track(
                id = playlist.kind.toString(),
                title = playlist.title,
                coverUri = playlist.coverUri,
            ),
            boxSize = 44.dp,
            corner = 10.dp,
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = playlist.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${playlist.trackCount} треков",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
            )
        }
        if (busy) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary,
            )
        } else {
            Icon(
                imageVector = if (item.containsTrack) {
                    Icons.Filled.CheckCircle
                } else {
                    Icons.Filled.AddCircleOutline
                },
                contentDescription = if (item.containsTrack) "Уже в плейлисте" else "Добавить",
                tint = if (item.containsTrack) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                },
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

/** Карточка с подробной информацией о треке (стеклянная панель, как меню). */
@Composable
fun TrackInfoOverlay(
    track: Track?,
    isDownloaded: Boolean,
    onDismiss: () -> Unit,
    onOpenAlbum: (() -> Unit)?,
    onOpenArtist: (Artist) -> Unit,
    onBack: (() -> Unit)? = null,
) {
    if (track == null) return
    OverlayScrim(onDismiss = onDismiss) {
        AppMenuPanel(
            onDismiss = onDismiss,
            maxHeight = 640.dp,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 2.dp, bottom = 10.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Назад в меню",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                } else {
                    IconButton(onClick = onDismiss) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "Закрыть",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                Spacer(Modifier.width(4.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Информация о треке",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            MenuDivider()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CoverArt(track = track, boxSize = 96.dp, corner = 16.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track.title,
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = track.artistNames,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                MenuDivider()
                InfoRow("Длительность", formatTime(track.durationMs))
                track.albumTitle?.let { album ->
                    InfoRow(
                        label = "Альбом",
                        value = album,
                        onClick = if (track.isUgc) null else onOpenAlbum,
                    )
                }
                InfoRow("Скачан", if (isDownloaded) "Да" else "Нет")
                InfoRow("Доступен", if (track.available) "Да" else "Нет")
                track.trackSource?.takeIf { it.isNotBlank() }?.let { source ->
                    InfoRow("Источник", source)
                }
                InfoRow("ID трека", track.id.toString())
                track.albumId?.let { InfoRow("ID альбома", it.toString()) }
                if (track.artists.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    MenuDivider()
                    track.artists.forEach { artist ->
                        InfoRow(
                            label = "Исполнитель",
                            value = artist.name,
                            onClick = if (track.isUgc) null else ({ onOpenArtist(artist) }),
                        )
                    }
                }
                track.error?.takeIf { it.isNotBlank() }?.let { message ->
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun InfoRow(
    label: String,
    value: String,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
            modifier = Modifier.width(112.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = if (onClick != null) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f)
            },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
internal fun MenuAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    enabled: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint.copy(alpha = if (enabled) 1f else 0.35f),
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 0.95f else 0.35f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
    }
}

@Composable
internal fun MenuDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .height(1.dp)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)),
    )
}

/**
 * Затемнение на весь экран с перехватом клика. Панель сама «съедает» нажатия
 * через [consumeClicks], чтобы тап по пункту меню не закрывал шторку.
 */
@Composable
internal fun OverlayScrim(
    onDismiss: () -> Unit,
    content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.62f))
                .clickable(onClick = onDismiss),
        )
        content()
    }
}

/** Поглощает нажатия по пустым местам панели, не пропуская их к затемнению. */
@Composable
internal fun Modifier.consumeClicks(): Modifier = clickable(
    interactionSource = remember { MutableInteractionSource() },
    indication = null,
) { }

