package com.ymusicfree.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.ymusicfree.data.model.Artist
import com.ymusicfree.data.model.Playlist
import com.ymusicfree.data.model.QueueKind
import com.ymusicfree.data.model.QueueSource
import com.ymusicfree.data.model.Track
import com.ymusicfree.ui.PlayerViewModel
import com.ymusicfree.ui.components.CoverArt
import com.ymusicfree.ui.components.TrackRow
import com.ymusicfree.ui.components.glassSurface
import com.ymusicfree.ui.theme.TextSecondary
import kotlinx.coroutines.flow.collectLatest

/**
 * Плейлисты: «Мне нравится» закреплён сверху, у каждого плейлиста есть кнопка
 * воспроизведения. Внутри — шапка с названием и обложкой, play/shuffle и треки.
 *
 * Пагинация целиком на ViewModel: экран лишь просит очередную страницу, когда
 * нижний индикатор появляется на экране, и не показывает его в конце списка.
 */
@UnstableApi
@Composable
fun PlaylistsScreen(viewModel: PlayerViewModel) {
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val tracks by viewModel.playlistTracks.collectAsStateWithLifecycle()
    val opened by viewModel.openedPlaylist.collectAsStateWithLifecycle()
    val playlistLoading by viewModel.playlistLoading.collectAsStateWithLifecycle()
    val playlistHasMore by viewModel.playlistHasMore.collectAsStateWithLifecycle()
    val playlistLoadingMore by viewModel.playlistLoadingMore.collectAsStateWithLifecycle()
    val current by viewModel.currentTrack.collectAsStateWithLifecycle()
    val liked by viewModel.likedIds.collectAsStateWithLifecycle()
    val downloadsInProgress by viewModel.downloadsInProgress.collectAsStateWithLifecycle()
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val downloadedIds by viewModel.downloadedIds.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val settings by viewModel.settingsState.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { viewModel.loadPlaylists() }

    val detail = opened
    if (detail != null) {
        PlaylistDetail(
            playlist = detail,
            tracks = tracks,
            loading = playlistLoading,
            hasMore = playlistHasMore,
            loadingMore = playlistLoadingMore,
            currentTrackId = current?.id,
            liked = liked,
            downloadsInProgress = downloadsInProgress,
            downloadProgress = downloadProgress,
            onBack = viewModel::closePlaylist,
            onPlay = { viewModel.playPlaylist(detail.kind) },
            onShuffle = { viewModel.playPlaylistShuffled(detail.kind) },
            onPlayTrack = { index ->
                val clickedTrack = tracks[index]
                if (clickedTrack.id == current?.id) {
                    // Клик на текущий трек — пауза/воспроизведение вместо перезапуска.
                    viewModel.toggle()
                } else {
                    val source = QueueSource(
                        kind = if (detail.isLiked) QueueKind.LIKED else QueueKind.PLAYLIST,
                        title = detail.title,
                        subtitle = "${tracks.size} треков",
                        coverUri = detail.coverUri ?: tracks.firstOrNull()?.cover,
                    )
                    viewModel.playTracks(tracks, index, source, keepStart = true)
                }
            },
            onDownload = { viewModel.download(it) },
            onArtist = { artist ->
                viewModel.openArtist(artist.id, artist.name)
            },
            onAlbum = { viewModel.openAlbumForTrack(it) },
            onLike = { viewModel.toggleLike(it) },
            isDownloaded = { id -> id in downloadedIds },
            onLoadMore = viewModel::loadMorePlaylistTracks,
            isSpoofed = { id -> viewModel.hasPlayerReplacement(id) },
            onPlayOriginal = { viewModel.playTrackOriginal(it) },
            showSpoofIndicator = settings.censorshipShowIndicator,
            onDownloadAll = { viewModel.downloadPlaylistAll(tracks) },
            onDeleteDownloads = { viewModel.deletePlaylistDownloads(tracks) },
            onDeleteTrackDownload = { viewModel.deleteDownload(it.id) },
        )
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item {
            Spacer(Modifier.height(16.dp))
            Text("Плейлисты", style = MaterialTheme.typography.displaySmall)
            Spacer(Modifier.height(4.dp))
        }
        error?.let { message ->
            item {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(vertical = 6.dp),
                )
            }
        }
        if (playlists.isEmpty()) {
            item {
                Text(
                    "Список загружается. Если он пуст — нужен вход в аккаунт.",
                    color = TextSecondary,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
        } else {
            itemsIndexed(playlists, key = { _, playlist -> playlist.kind }) { _, playlist ->
                PlaylistRow(
                    playlist = playlist,
                    onOpen = { viewModel.openPlaylist(playlist.kind) },
                    onPlay = { viewModel.playPlaylist(playlist.kind) },
                    onWaveFromPlaylist = { viewModel.playWaveFromPlaylist(playlist.kind) },
                )
            }
        }
    }
}

/** Карточка плейлиста в общем списке. */
@Composable
private fun PlaylistRow(
    playlist: Playlist,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    onWaveFromPlaylist: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onOpen)
            .glassSurface(shape = RoundedCornerShape(18.dp))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlaylistCover(playlist = playlist, size = 60.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = playlist.title.ifBlank { "Без названия" },
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = playlistSubtitle(playlist),
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onPlay, modifier = Modifier.size(44.dp)) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = "Играть",
                    tint = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(44.dp)) {
            Icon(
                Icons.Default.MoreVert,
                contentDescription = "Ещё",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
        DropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
        ) {
            DropdownMenuItem(
                text = { Text("Моя волна по плейлисту") },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null) },
                onClick = {
                    menuOpen = false
                    onWaveFromPlaylist()
                },
            )
        }
    }
}

/** Обложка плейлиста с запасным градиентом. */
@Composable
private fun PlaylistCover(playlist: Playlist, size: androidx.compose.ui.unit.Dp) {
    val cover = playlist.coverUri
    if (cover != null) {
        CoverArt(
            track = Track(id = playlist.kind, title = playlist.title, coverUri = cover),
            boxSize = size,
            corner = 14.dp,
        )
    } else {
        Box(
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(14.dp))
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFF2A2440), Color(0xFF15131C)),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = playlist.title.take(1).uppercase(),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
            )
        }
    }
}

private fun playlistSubtitle(playlist: Playlist): String {
    val count = "${playlist.trackCount} треков"
    return if (playlist.isLiked) "Все ваши лайки · $count" else count
}

/** Внутренний экран плейлиста: шапка + треки. */
@UnstableApi
@Composable
private fun PlaylistDetail(
    playlist: Playlist,
    tracks: List<Track>,
    loading: Boolean,
    hasMore: Boolean,
    loadingMore: Boolean,
    currentTrackId: Long?,
    liked: Set<Long>,
    downloadsInProgress: Set<Long>,
    downloadProgress: Map<Long, Float>,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onPlayTrack: (Int) -> Unit,
    onDownload: (Track) -> Unit,
    onArtist: (Artist) -> Unit,
    onAlbum: (Track) -> Unit,
    onLike: (Track) -> Unit,
    isDownloaded: (Long) -> Boolean,
    onLoadMore: () -> Unit,
    isSpoofed: (Long) -> Boolean,
    onPlayOriginal: (Track) -> Unit,
    showSpoofIndicator: Boolean,
    onDownloadAll: () -> Unit,
    onDeleteDownloads: () -> Unit,
    onDeleteTrackDownload: ((Track) -> Unit)? = null,
) {
    val cover = playlist.coverUri ?: tracks.firstNotNullOfOrNull { it.cover }
    var confirmDelete by remember { mutableStateOf(false) }
    // «Все скачаны» имеет смысл только когда загружен весь плейлист:
    // иначе удаление затронуло бы лишь видимую страницу.
    val allDownloaded = !hasMore && tracks.isNotEmpty() && tracks.all { isDownloaded(it.id) }
    val listState = rememberLazyListState()

    // Догрузка, когда пользователь долистал до конца. snapshotFlow не даёт
    // цепочке страниц грузиться без прокрутки: после вставки новых треков
    // последний видимый индекс снова оказывается далеко от конца.
    LaunchedEffect(listState, hasMore, loadingMore, tracks.size) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collectLatest { lastVisible ->
                if (hasMore && !loadingMore && tracks.isNotEmpty() && lastVisible >= tracks.size - 1) {
                    onLoadMore()
                }
            }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Удалить скачанные треки?") },
            text = {
                Text(
                    "Будут удалены файлы всех скачанных треков этого плейлиста. " +
                        "Сами треки и плейлист останутся на месте.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        onDeleteDownloads()
                    },
                ) { Text("Удалить") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Отмена") }
            },
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp),
        state = listState,
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Назад",
                    )
                }
                Text(
                    text = if (playlist.isLiked) "Мне нравится" else "Плейлист",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextSecondary,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (cover != null) {
                    CoverArt(
                        track = Track(id = playlist.kind, title = playlist.title, coverUri = cover),
                        boxSize = 110.dp,
                        corner = 18.dp,
                    )
                } else {
                    PlaylistCover(playlist = playlist, size = 110.dp)
                }
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = playlist.title.ifBlank { "Без названия" },
                        style = MaterialTheme.typography.headlineMedium,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = playlistSubtitle(playlist),
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DetailActionButton(
                    label = "Слушать",
                    icon = Icons.Filled.PlayArrow,
                    primary = true,
                    onClick = onPlay,
                )
                DetailActionButton(
                    label = "Перемешать",
                    icon = Icons.Filled.Shuffle,
                    primary = false,
                    onClick = onShuffle,
                )
                if (allDownloaded) {
                    DetailActionButton(
                        label = "Удалить всё",
                        icon = Icons.Filled.Delete,
                        primary = false,
                        onClick = { confirmDelete = true },
                    )
                } else {
                    DetailActionButton(
                        label = "Скачать всё",
                        icon = Icons.Filled.Download,
                        primary = false,
                        onClick = onDownloadAll,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        if (loading && tracks.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
                }
            }
        }

        if (!loading && tracks.isEmpty()) {
            item {
                Text(
                    "Треков нет или они недоступны.",
                    color = TextSecondary,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
        }

        itemsIndexed(tracks, key = { _, track -> track.id }) { index, track ->
            TrackRow(
                track = track,
                playing = track.id == currentTrackId,
                downloaded = isDownloaded(track.id),
                isSpoofed = isSpoofed(track.id),
                showSpoofIndicator = showSpoofIndicator,
                downloadProgress = if (downloadsInProgress.contains(track.id)) {
                    downloadProgress[track.id] ?: 0f
                } else {
                    null
                },
                isLiked = liked.contains(track.id),
                onClick = { onPlayTrack(index) },
                onDownload = { onDownload(track) },
                onDeleteDownload = { onDeleteTrackDownload?.invoke(track) },
                onArtistClick = { artist ->
                    onArtist(artist)
                },
                onAlbumClick = { onAlbum(track) },
                onLike = { onLike(track) },
                onPlayOriginal = { onPlayOriginal(track) },
            )
        }

        // Индикатор и автоподгрузка только пока есть следующая страница.
        if (hasMore) {
            item(key = "load_more") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (loadingMore) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Загружаем ещё…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                        )
                    } else {
                        Text(
                            "Показать ещё",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                            modifier = Modifier.clickable { onLoadMore() },
                        )
                    }
                }
            }
        }
    }
}

/**
 * Кнопка действия в шапке. Обёртка нужна, чтобы не тянуть сюда весь ViewModel.
 */
@Composable
private fun DetailActionButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    primary: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(22.dp))
            .then(
                if (primary) {
                    Modifier.background(MaterialTheme.colorScheme.primary)
                } else {
                    Modifier.glassSurface(shape = RoundedCornerShape(22.dp))
                },
            )
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (primary) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (primary) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
        )
    }
}
