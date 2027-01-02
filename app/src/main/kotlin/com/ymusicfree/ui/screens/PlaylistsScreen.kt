package com.ymusicfree.ui.screens

import com.ymusicfree.ui.theme.LocalReduceMotion
import android.util.Log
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.material.icons.filled.Shuffle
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.ymusicfree.data.ReplacementPrioritySetting
import com.ymusicfree.data.SearchMatcher
import com.ymusicfree.data.model.Artist
import com.ymusicfree.data.model.Playlist
import com.ymusicfree.data.model.QueueKind
import com.ymusicfree.data.model.QueueSource
import com.ymusicfree.data.model.Track
import com.ymusicfree.ui.PlayerViewModel
import com.ymusicfree.ui.components.AppMenuOverlay
import com.ymusicfree.ui.components.CoverArt
import com.ymusicfree.ui.components.MenuAction
import com.ymusicfree.ui.components.MenuDivider
import com.ymusicfree.ui.components.TrackRow
import com.ymusicfree.ui.components.appMenuBottomPadding
import com.ymusicfree.ui.components.bottomInsetPadding
import com.ymusicfree.ui.components.coverPreviewClick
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
    val likedPlaylists by viewModel.likedPlaylists.collectAsStateWithLifecycle()
    val myUid by viewModel.accountUid.collectAsStateWithLifecycle()
    val historyState by viewModel.history.collectAsStateWithLifecycle()
    val tracks by viewModel.playlistTracks.collectAsStateWithLifecycle()
    val playlistAllTracks by viewModel.playlistAllTracksFlow.collectAsStateWithLifecycle()
    val opened by viewModel.openedPlaylist.collectAsStateWithLifecycle()
    val playlistLoading by viewModel.playlistLoading.collectAsStateWithLifecycle()
    val playlistHasMore by viewModel.playlistHasMore.collectAsStateWithLifecycle()
    val playlistLoadingMore by viewModel.playlistLoadingMore.collectAsStateWithLifecycle()
    val current by viewModel.currentTrack.collectAsStateWithLifecycle()
    val liked by viewModel.likedIds.collectAsStateWithLifecycle()
    val downloadsInProgress by viewModel.downloadsInProgress.collectAsStateWithLifecycle()
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val downloadedIds by viewModel.downloadedIds.collectAsStateWithLifecycle()
    val cacheIds by viewModel.cachedIds.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val settings by viewModel.settingsState.collectAsStateWithLifecycle()
    var createDialogOpen by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var deleteConfirmPlaylist by remember { mutableStateOf<Playlist?>(null) }
    var replaceTrackId: String? = null
    var playlistCoverKind: Long? = null
    val context = LocalContext.current
    // Меню «⋮» плейлиста: единая панель в стиле приложения поверх списка.
    var menuPlaylist by remember { mutableStateOf<Playlist?>(null) }
    var lastMenuPlaylist by remember { mutableStateOf<Playlist?>(null) }
    // Снимок открытого плейлиста: closePlaylist() сразу очищает треки,
    // а анимации закрытия нужно чем-то их дорисовать.
    var lastDetailSnapshot by remember { mutableStateOf<PlaylistDetailSnapshot?>(null) }
    LaunchedEffect(menuPlaylist) {
        if (menuPlaylist != null) lastMenuPlaylist = menuPlaylist
    }
    val detailRoute by viewModel.detail.collectAsStateWithLifecycle()
    // Переход в плейлист, к исполнителю/альбому или в историю закрывает меню.
    LaunchedEffect(opened?.kind, detailRoute.route, historyState.open) {
        menuPlaylist = null
    }

    val audioPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: android.net.Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        val id = replaceTrackId ?: return@rememberLauncherForActivityResult
        val cache = File(context.cacheDir, "import").apply { mkdirs() }
        val target = File(cache, "track_$id.mp3")
        val copied = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            target
        }.getOrNull()
        if (copied != null) {
            viewModel.replaceTrackAudio(id, copied, settings.censorshipPriority == ReplacementPrioritySetting.REMOTE)
        }
        replaceTrackId = null
    }

    val coverPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: android.net.Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        val playlistKind = playlistCoverKind
        val id = replaceTrackId
        if (playlistKind == null && id == null) return@rememberLauncherForActivityResult
        val cache = File(context.cacheDir, "import").apply { mkdirs() }
        val fileName = if (playlistKind != null) {
            val ext = context.contentResolver.getType(uri)?.substringAfter('/', "jpg") ?: "jpg"
            "playlist_${playlistKind}_cover.${if (ext == "jpeg") "jpg" else ext}"
        } else {
            "cover_$id.jpg"
        }
        val target = File(cache, fileName)
        val copied = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            target
        }.getOrNull()
        if (copied != null) {
            if (playlistKind != null) {
                viewModel.uploadPlaylistCover(playlistKind, copied)
            } else if (id != null) {
                viewModel.replaceTrackCover(id, copied)
            }
        }
        replaceTrackId = null
        playlistCoverKind = null
    }

    LaunchedEffect(Unit) {
        viewModel.loadPlaylists()
        viewModel.loadLikedPlaylists()
    }

    val detail = opened
    // Плейлист из коллекции («Тренды») не входит в список своих плейлистов:
    // для него воспроизведение идёт по uid владельца, а правка недоступна.
    val detailOwned = detail != null && !detail.isVirtual && detail.uid != 0L && detail.uid == myUid
    if (detail != null) {
        lastDetailSnapshot = PlaylistDetailSnapshot(
            playlist = detail,
            tracks = tracks,
            allTracks = playlistAllTracks,
            loading = playlistLoading,
            hasMore = playlistHasMore,
            loadingMore = playlistLoadingMore,
            owned = detailOwned,
        )
    }
    val currentSnapshot = lastDetailSnapshot
    val reduceMotion = LocalReduceMotion.current
    val pane: PlaylistPane = when {
        historyState.open -> PlaylistPane.History
        detail != null -> PlaylistPane.Detail(detail.kind)
        else -> PlaylistPane.List
    }

    // Плавный переход между списком, историей и плейлистом: вперёд — новый
    // экран выезжает справа, назад — уходит вправо, список мягко сдвигается.
    AnimatedContent(
        targetState = pane,
        transitionSpec = {
            if (reduceMotion) {
                fadeIn(tween(0)) togetherWith fadeOut(tween(0))
            } else {
            val forward = targetState.depth > initialState.depth
            val duration = 300
            if (forward) {
                (slideInHorizontally(tween(duration)) { it } + fadeIn(tween(duration * 2 / 3))) togetherWith
                    (slideOutHorizontally(tween(duration)) { -it / 3 } + fadeOut(tween(duration / 2)))
            } else {
                (slideInHorizontally(tween(duration)) { -it / 3 } + fadeIn(tween(duration * 2 / 3))) togetherWith
                    (slideOutHorizontally(tween(duration)) { it } + fadeOut(tween(duration / 2)))
            }.using(SizeTransform(clip = false))
            }
        },
        label = "playlistPane",
    ) { state ->
        when (state) {
            PlaylistPane.History -> HistoryScreen(viewModel)
            is PlaylistPane.Detail -> {
                val snap = currentSnapshot
                val active = detail != null && detail.kind == state.kind
                if (snap != null && (active || snap.playlist.kind == state.kind)) {
                    PlaylistDetail(
                        playlist = snap.playlist,
                        tracks = snap.tracks,
                        playlistAllTracks = snap.allTracks,
                        loading = if (active) snap.loading else false,
                        hasMore = if (active) snap.hasMore else false,
                        loadingMore = if (active) snap.loadingMore else false,
                        owned = snap.owned,
                        currentTrackId = current?.id,
                        liked = liked,
                        downloadsInProgress = downloadsInProgress,
                        downloadProgress = downloadProgress,
                        onBack = viewModel::closePlaylist,
                        onPlay = {
                            if (snap.owned) {
                                viewModel.playPlaylist(snap.playlist.kind)
                            } else {
                                viewModel.playCollectionPlaylist(snap.playlist.uid, snap.playlist.kind)
                            }
                        },
                        onShuffle = {
                            if (snap.owned) {
                                viewModel.playPlaylistShuffled(snap.playlist.kind)
                            } else {
                                viewModel.playCollectionPlaylistShuffled(snap.playlist.uid, snap.playlist.kind)
                            }
                        },
                        onDownload = { viewModel.download(it) },
                        onArtist = { artist ->
                            viewModel.openArtist(artist.id, artist.name)
                        },
                        onAlbum = { viewModel.openAlbumForTrack(it) },
                        onLike = { viewModel.toggleLike(it) },
                        isDownloaded = { id -> id in downloadedIds },
                        onLoadMore = {
                            if (active) viewModel.loadMorePlaylistTracks()
                        },
                        isSpoofed = { id -> viewModel.hasPlayerReplacement(id) },
                        onPlayOriginal = { viewModel.playTrackOriginal(it) },
                        showSpoofIndicator = settings.censorshipShowIndicator,
                        showAlbum = settings.showAlbumNames,
                        searchDebounceMs = settings.playlistSearchDebounceMs,
                        searchUnionSeparators = settings.searchUnionSeparators,
                        searchIntersectionSeparators = settings.searchIntersectionSeparators,
                        onDownloadAll = { viewModel.downloadPlaylistAll(snap.tracks) },
                        onDeleteDownloads = { viewModel.deletePlaylistDownloads(snap.tracks) },
                        onDeleteTrackDownload = { viewModel.deleteDownload(it.id) },
                        onReplaceAudio = { track ->
                            replaceTrackId = track.id
                            audioPicker.launch(arrayOf("audio/*"))
                        },
                        onReplaceCover = { track ->
                            replaceTrackId = track.id
                            playlistCoverKind = null
                            coverPicker.launch(arrayOf("image/*"))
                        },
                        onEditPlaylist = { title, description, isPrivate ->
                            viewModel.updatePlaylistDetails(snap.playlist.kind, title, description, isPrivate)
                        },
                        onPickPlaylistCover = {
                            replaceTrackId = null
                            playlistCoverKind = snap.playlist.kind
                            coverPicker.launch(arrayOf("image/*"))
                        },
                        viewModel = viewModel,
                    )
                }
            }
            PlaylistPane.List -> Box(modifier = Modifier.fillMaxSize()) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp),
        contentPadding = bottomInsetPadding(24.dp),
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
            val collapsedPlaylistSections = settings.collapsedPlaylistSections
            val dislikedPlaylist = playlists.firstOrNull { it.kind == Playlist.DISLIKED_KIND }
            val downloadsPlaylist = playlists.firstOrNull { it.kind == Playlist.DOWNLOADS_KIND }
            val mainPlaylists = playlists.filter {
                it.isVirtual &&
                    it.kind != Playlist.DISLIKED_KIND &&
                    it.kind != Playlist.DOWNLOADS_KIND
            }
            val userPlaylists = playlists.filter { !it.isVirtual }

            // Секция «Плейлисты» (основные + пользовательские).
            val mainSectionCollapsed = "playlists_main" in collapsedPlaylistSections
            val mainSectionHasItems = mainPlaylists.isNotEmpty() || userPlaylists.isNotEmpty()
            if (mainSectionHasItems) {
                item {
                    PlaylistSectionHeader(
                        title = "Плейлисты",
                        collapsed = mainSectionCollapsed,
                        onToggle = { viewModel.togglePlaylistSection("playlists_main") },
                        onCreate = { newPlaylistName = ""; createDialogOpen = true },
                    )
                }
                // Строки секции всегда в списке, а сворачивание анимируется
                // плавным изменением высоты и прозрачности (как в «Трендах»).
                itemsIndexed(mainPlaylists, key = { _, playlist -> playlist.kind }) { _, playlist ->
                    CollapsiblePlaylistItem(visible = !mainSectionCollapsed) {
                        PlaylistRow(
                            playlist = playlist,
                            onOpen = { viewModel.openPlaylist(playlist.kind) },
                            onPlay = { viewModel.playPlaylist(playlist.kind) },
                            onMenu = { menuPlaylist = playlist },
                        )
                    }
                }
                if (mainPlaylists.isNotEmpty() && userPlaylists.isNotEmpty()) {
                    item(key = "playlists-divider-main-user") {
                        CollapsiblePlaylistItem(visible = !mainSectionCollapsed) {
                            PlaylistSectionDivider()
                        }
                    }
                }
                itemsIndexed(userPlaylists, key = { _, playlist -> playlist.kind }) { _, playlist ->
                    CollapsiblePlaylistItem(visible = !mainSectionCollapsed) {
                        PlaylistRow(
                            playlist = playlist,
                            onOpen = { viewModel.openPlaylist(playlist.kind) },
                            onPlay = { viewModel.playPlaylist(playlist.kind) },
                            onMenu = { menuPlaylist = playlist },
                        )
                    }
                }
            }

            // Секция «Вам понравилось» (лайкнутые чужие плейлисты).
            if (likedPlaylists.isNotEmpty()) {
                val likedSectionCollapsed = "playlists_liked" in collapsedPlaylistSections
                item {
                    PlaylistSectionHeader(
                        title = "Вам понравилось",
                        collapsed = likedSectionCollapsed,
                        onToggle = { viewModel.togglePlaylistSection("playlists_liked") },
                    )
                }
                itemsIndexed(likedPlaylists, key = { _, playlist -> playlist.kind }) { _, playlist ->
                    CollapsiblePlaylistItem(visible = !likedSectionCollapsed) {
                        PlaylistRow(
                            playlist = playlist,
                            onOpen = { viewModel.openCollectionPlaylist(playlist) },
                            onPlay = { viewModel.playCollectionPlaylist(playlist.uid, playlist.kind) },
                            onMenu = { menuPlaylist = playlist },
                        )
                    }
                }
            }

            // Секция «Скачанные / Дизлайки».
            val hasBottomSection = downloadsPlaylist != null || dislikedPlaylist != null
            if (hasBottomSection) {
                val bottomSectionCollapsed = "playlists_bottom" in collapsedPlaylistSections
                item {
                    PlaylistSectionHeader(
                        title = "Скачанные и дизлайки",
                        collapsed = bottomSectionCollapsed,
                        onToggle = { viewModel.togglePlaylistSection("playlists_bottom") },
                    )
                }
                downloadsPlaylist?.let { playlist ->
                    item(key = playlist.kind) {
                        CollapsiblePlaylistItem(visible = !bottomSectionCollapsed) {
                            PlaylistRow(
                                playlist = playlist,
                                onOpen = { viewModel.openPlaylist(playlist.kind) },
                                onPlay = { viewModel.playPlaylist(playlist.kind) },
                                onMenu = { menuPlaylist = playlist },
                            )
                        }
                    }
                }
                dislikedPlaylist?.let { playlist ->
                    item(key = playlist.kind) {
                        CollapsiblePlaylistItem(visible = !bottomSectionCollapsed) {
                            PlaylistRow(
                                playlist = playlist,
                                onOpen = { viewModel.openPlaylist(playlist.kind) },
                                onPlay = { viewModel.playPlaylist(playlist.kind) },
                                onMenu = { menuPlaylist = playlist },
                            )
                        }
                    }
                }
            }
        }
    }

        AppMenuOverlay(
            expanded = menuPlaylist != null,
            onDismiss = { menuPlaylist = null },
            bottomPadding = appMenuBottomPadding(),
        ) {
            val shown = menuPlaylist ?: lastMenuPlaylist
            if (shown != null && (!shown.isVirtual || shown.isLiked)) {
                // Свои плейлисты — только те, где владелец совпадает с текущим
                // аккаунтом. Лайкнутые чужие/Яндекс.Музыки из «Вам понравилось»
                // не должны показывать приватность и удаление.
                val isOwn = shown.uid != 0L && shown.uid == myUid && !shown.isVirtual
                if (!shown.isVirtual) {
                    MenuAction(
                        icon = Icons.AutoMirrored.Filled.QueueMusic,
                        label = "Играть следующим",
                        onClick = {
                            menuPlaylist = null
                            viewModel.playCollectionPlaylist(shown.uid, shown.kind)
                            // Встраиваем в очередь первого — в текущей реализации
                            // playCollectionPlaylist заменяет очередь; для «следующим»
                            // нужны треки плейлиста.
                            viewModel.openPlaylist(shown.kind)
                        },
                    )
                }
                // Лайк чужого плейлиста (в т.ч. из «Вам понравилось»):
                // у своих и виртуальных плейлистов лайка нет.
                if (!shown.isVirtual && shown.uid != 0L && shown.uid != myUid) {
                    MenuAction(
                        icon = if (shown.likedByMe) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        label = if (shown.likedByMe) "Убрать лайк" else "Лайкнуть плейлист",
                        tint = if (shown.likedByMe) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        onClick = {
                            menuPlaylist = null
                            viewModel.toggleLikePlaylist(shown)
                        },
                    )
                }
                MenuAction(
                    icon = Icons.Filled.Share,
                    label = "Поделиться",
                    onClick = {
                        menuPlaylist = null
                        viewModel.sharePlaylist(shown)
                    },
                )
                MenuAction(
                    icon = Icons.Filled.Link,
                    label = "Скопировать ссылку",
                    onClick = {
                        menuPlaylist = null
                        viewModel.copyPlaylistLink(shown)
                    },
                )
                if (isOwn) {
                    MenuDivider()
                    MenuAction(
                        icon = if (shown.visibility == "private") {
                            Icons.Filled.Public
                        } else {
                            Icons.Filled.Public
                        },
                        label = if (shown.visibility == "private") {
                            "Сделать публичным"
                        } else {
                            "Сделать приватным"
                        },
                        onClick = {
                            menuPlaylist = null
                            val newPrivate = shown.visibility != "private"
                            viewModel.updatePlaylistVisibility(shown.kind, newPrivate)
                        },
                    )
                    MenuAction(
                        icon = Icons.Filled.Delete,
                        label = "Удалить плейлист",
                        tint = MaterialTheme.colorScheme.error,
                        onClick = {
                            menuPlaylist = null
                            deleteConfirmPlaylist = shown
                        },
                    )
                }
                MenuAction(
                    icon = Icons.AutoMirrored.Filled.QueueMusic,
                    label = "Моя волна по плейлисту",
                    onClick = {
                        menuPlaylist = null
                        viewModel.playWaveFromPlaylist(shown.kind)
                    },
                )
            }
        }
            }
        }
    }

    // Диалог создания плейлиста.
    if (createDialogOpen) {
        AlertDialog(
            onDismissRequest = { createDialogOpen = false },
            title = { Text("Новый плейлист") },
            text = {
                OutlinedTextField(
                    value = newPlaylistName,
                    onValueChange = { newPlaylistName = it },
                    singleLine = true,
                    placeholder = { Text("Название плейлиста") },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (newPlaylistName.isNotBlank()) {
                        viewModel.createPlaylist(newPlaylistName)
                        createDialogOpen = false
                        newPlaylistName = ""
                    }
                }) { Text("Создать") }
            },
            dismissButton = {
                TextButton(onClick = { createDialogOpen = false; newPlaylistName = "" }) {
                    Text("Отмена")
                }
            },
        )
    }

    // Диалог удаления плейлиста.
    deleteConfirmPlaylist?.let { playlistToDelete ->
        AlertDialog(
            onDismissRequest = { deleteConfirmPlaylist = null },
            title = { Text("Удалить плейлист?") },
            text = {
                Text("Треки из плейлиста «${playlistToDelete.title}» не удаляются, останутся в библиотеке.")
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deletePlaylist(playlistToDelete.kind)
                    deleteConfirmPlaylist = null
                }) { Text("Удалить") }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmPlaylist = null }) { Text("Отмена") }
            },
        )
    }
}

/**
 * Плавно разворачивает/сворачивает строку секции плейлистов: высота
 * анимируется, соседние строки синхронно сдвигаются. При «Снижении движения»
 * анимация отключается.
 */
@Composable
private fun CollapsiblePlaylistItem(
    visible: Boolean,
    content: @Composable () -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    AnimatedVisibility(
        visible = visible,
        enter = if (reduceMotion) {
            fadeIn(tween(0))
        } else {
            expandVertically(
                animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
                expandFrom = Alignment.Top,
            ) + fadeIn(animationSpec = tween(durationMillis = 220))
        },
        exit = if (reduceMotion) {
            fadeOut(tween(0))
        } else {
            shrinkVertically(
                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                shrinkTowards = Alignment.Top,
            ) + fadeOut(animationSpec = tween(durationMillis = 150))
        },
    ) {
        content()
    }
}

/** Тонкий разделитель между основными и пользовательскими плейлистами. */
@Composable
private fun PlaylistSectionDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 6.dp)
            .height(1.dp)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)),
    )
}

/** Заголовок секции плейлистов со стрелочкой сворачивания и плавной анимацией. */
@Composable
private fun PlaylistSectionHeader(
    title: String,
    collapsed: Boolean,
    onToggle: () -> Unit,
    onCreate: (() -> Unit)? = null,
) {
    val reduceMotion = LocalReduceMotion.current
    var expanded by remember { mutableStateOf(!collapsed) }
    // Синхронизируем локальное состояние с переданным collapsed.
    LaunchedEffect(collapsed) {
        expanded = !collapsed
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp)
            .clickable(onClick = onToggle),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            onCreate?.let {
                Spacer(Modifier.width(4.dp))
                IconButton(
                    onClick = it,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = "Создать плейлист",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
        val rotation by animateFloatAsState(
            targetValue = if (expanded) 180f else 0f,
            animationSpec = tween(durationMillis = if (reduceMotion) 0 else 220),
            label = "playlistSectionArrow",
        )
        Icon(
            imageVector = Icons.Filled.ExpandMore,
            contentDescription = if (expanded) "Свернуть" else "Развернуть",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .size(24.dp)
                .rotate(rotation),
        )
    }
}

/** Карточка плейлиста в общем списке. */
@Composable
private fun PlaylistRow(
    playlist: Playlist,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    onMenu: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onOpen)
            .glassSurface()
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
        // У истории нет отдельной очереди для кнопки play — её открывает тап
        // по строке, а внутри уже выбирается сессия.
        if (!playlist.isHistory) {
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
            // Кнопка «⋮» показывается у своих плейлистов и у «Мне нравится»
            // ( у него тоже есть действия: поделиться, ссылка, приватность, удалить).
            val showMenu = onMenu != null && (!playlist.isVirtual || playlist.isLiked)
            if (showMenu) {
                IconButton(onClick = onMenu, modifier = Modifier.size(44.dp)) {
                    Icon(
                        Icons.Default.MoreVert,
                        contentDescription = "Ещё",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

/** Обложка плейлиста с запасным градиентом. */
@Composable
private fun PlaylistCover(playlist: Playlist, size: androidx.compose.ui.unit.Dp) {
    val cover = playlist.coverUri
    if (cover != null) {
        CoverArt(
            track = Track(id = playlist.kind.toString(), title = playlist.title, coverUri = cover),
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
                        listOf(Color(0xFF2A2A2A), Color(0xFF121212)),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = playlist.title.take(1).uppercase(),
                style = MaterialTheme.typography.titleLarge,
                color = Color.White.copy(alpha = 0.85f),
            )
        }
    }
}

private fun playlistSubtitle(playlist: Playlist): String {
    val count = "${playlist.trackCount} треков"
    return when {
        playlist.isLiked -> "Все ваши лайки · $count"
        playlist.isDisliked -> "Все ваши дизлайки · $count"
        playlist.isHistory -> "Недавно прослушанное"
        else -> count
    }
}

/** Панели экрана плейлистов для анимации перехода. */
private sealed interface PlaylistPane {
    val depth: Int

    data object List : PlaylistPane {
        override val depth: Int = 0
    }

    data object History : PlaylistPane {
        override val depth: Int = 1
    }

    data class Detail(val kind: Long) : PlaylistPane {
        override val depth: Int = 1
    }
}

/** Снимок открытого плейлиста (трек-лист, загрузка) для exit-анимации. */
private data class PlaylistDetailSnapshot(
    val playlist: Playlist,
    val tracks: List<Track>,
    val allTracks: List<Track>,
    val loading: Boolean,
    val hasMore: Boolean,
    val loadingMore: Boolean,
    val owned: Boolean,
)

/** Внутренний экран плейлиста: шапка + треки. */
@UnstableApi
@Composable
private fun PlaylistDetail(
    playlist: Playlist,
    tracks: List<Track>,
    playlistAllTracks: List<Track>,
    loading: Boolean,
    hasMore: Boolean,
    loadingMore: Boolean,
    owned: Boolean = true,
    currentTrackId: String?,
    liked: Set<String>,
    downloadsInProgress: Set<String>,
    downloadProgress: Map<String, Float>,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onDownload: (Track) -> Unit,
    onArtist: (Artist) -> Unit,
    onAlbum: (Track) -> Unit,
    onLike: (Track) -> Unit,
    isDownloaded: (String) -> Boolean,
    onLoadMore: () -> Unit,
    isSpoofed: (String) -> Boolean,
    onPlayOriginal: (Track) -> Unit,
    showSpoofIndicator: Boolean,
    searchDebounceMs: Int,
    searchUnionSeparators: String = SearchMatcher.DEFAULT_UNION_SEPARATORS,
    searchIntersectionSeparators: String = SearchMatcher.DEFAULT_INTERSECTION_SEPARATORS,
    showAlbum: Boolean = false,
    onDownloadAll: () -> Unit,
    onDeleteDownloads: () -> Unit,
    onDeleteTrackDownload: ((Track) -> Unit)? = null,
    onReplaceAudio: ((Track) -> Unit)? = null,
    onReplaceCover: ((Track) -> Unit)? = null,
    onEditPlaylist: (String, String, Boolean) -> Unit = { _, _, _ -> },
    onPickPlaylistCover: () -> Unit = {},
    viewModel: PlayerViewModel,
) {
    val cacheIds by viewModel.cachedIds.collectAsStateWithLifecycle()
    val myUid by viewModel.accountUid.collectAsStateWithLifecycle()
    val cover = playlist.coverUri ?: tracks.firstNotNullOfOrNull { it.cover }
    var confirmDelete by remember { mutableStateOf(false) }
    val editable = owned && !playlist.isVirtual && playlist.uid != 0L
    var editOpen by remember(playlist.kind) { mutableStateOf(false) }
    var editTitle by remember(playlist.kind) { mutableStateOf("") }
    var editDescription by remember(playlist.kind) { mutableStateOf("") }
    var editPrivate by remember(playlist.kind) { mutableStateOf(false) }
    // «Все скачаны» имеет смысл только когда загружен весь плейлист:
    // иначе удаление затронуло бы лишь видимую страницу.
    val allDownloaded = !hasMore && tracks.isNotEmpty() && tracks.all { isDownloaded(it.id) }
    val listState = rememberLazyListState()

    // В поле ввода текст меняется сразу, а фильтр и догрузка треков —
    // только после паузы. Иначе каждый символ перезапускал поиск по API.
    var searchInput by remember { mutableStateOf("") }
    var localSearchQuery by remember { mutableStateOf("") }
    LaunchedEffect(searchInput, searchDebounceMs) {
        if (searchInput.isBlank()) {
            localSearchQuery = ""
        } else {
            delay(searchDebounceMs.coerceAtLeast(0).toLong())
            localSearchQuery = searchInput
        }
    }
    val parsedSearch = remember(localSearchQuery, searchUnionSeparators, searchIntersectionSeparators) {
        SearchMatcher.parse(localSearchQuery, searchUnionSeparators, searchIntersectionSeparators)
    }
    val filteredTracks = remember(playlistAllTracks, parsedSearch) {
        if (localSearchQuery.isBlank() || parsedSearch.isEmpty) {
            emptyList()
        } else {
            // Ищем по названию, исполнителям и альбомам — и подменённым, и исходным:
            // один и тот же трек находится и по оригиналу из Яндекс Музыки, и по подмене.
            val filtered = playlistAllTracks.filter { track -> SearchMatcher.matches(parsedSearch, track) }
            Log.d("PlaylistSearch", "search results: ${filtered.size} of ${playlistAllTracks.size}")
            filtered
        }
    }
    val displayedTracks = if (localSearchQuery.isBlank()) tracks else filteredTracks

    // При начале поиска сразу догружаем ВСЕ треки плейлиста из API,
    // чтобы поиск работал моментально, а не только по загруженным 50.
    LaunchedEffect(localSearchQuery, playlist.kind) {
        if (localSearchQuery.isNotBlank()) {
            Log.d("PlaylistSearch", "search started, loading all tracks for kind=${playlist.kind}")
            viewModel.loadAllTracksForSearch(playlist.kind)
        }
    }

    // Догрузка при приближении к концу (на 70% прокрутки), чтобы следующая
    // страница успела загрузиться до того, как пользователь дошёл до конца.
    LaunchedEffect(listState, hasMore, loadingMore, displayedTracks.size) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collectLatest { lastVisible ->
                if (hasMore && !loadingMore && displayedTracks.isNotEmpty() && lastVisible >= displayedTracks.size * 0.7) {
                    onLoadMore()
                }
            }
    }

    // При поиске и пустых результатах — продолжаем догружать треки автоматически,
    // а не показывать «ничего не найдено» после первой страницы.
    LaunchedEffect(localSearchQuery, playlistAllTracks, hasMore, loadingMore) {
        if (localSearchQuery.isNotBlank() && filteredTracks.isEmpty() && hasMore && !loadingMore) {
            viewModel.loadMorePlaylistTracks()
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

    // Диалог редактирования пользовательского плейлиста: название,
    // описание, приватность и обложка.
    if (editOpen) {
        AlertDialog(
            onDismissRequest = { editOpen = false },
            title = { Text("Изменить плейлист") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = editTitle,
                        onValueChange = { editTitle = it },
                        singleLine = true,
                        label = { Text("Название") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = editDescription,
                        onValueChange = { editDescription = it },
                        label = { Text("Описание") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Приватный плейлист", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "Виден только вам",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                            )
                        }
                        Switch(
                            checked = editPrivate,
                            onCheckedChange = { editPrivate = it },
                        )
                    }
                    TextButton(
                        onClick = {
                            editOpen = false
                            onPickPlaylistCover()
                        },
                    ) {
                        Text("Сменить обложку")
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        editOpen = false
                        if (editTitle.isNotBlank()) {
                            onEditPlaylist(editTitle.trim(), editDescription, editPrivate)
                        }
                    },
                ) { Text("Сохранить") }
            },
            dismissButton = {
                TextButton(onClick = { editOpen = false }) { Text("Отмена") }
            },
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp),
        state = listState,
        contentPadding = bottomInsetPadding(24.dp),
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
                    text = when {
                        playlist.isLiked -> "Мне нравится"
                        playlist.isDisliked -> "Мои дизлайки"
                        else -> "Плейлист"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = TextSecondary,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (cover != null) {
                    CoverArt(
                        track = Track(id = playlist.kind.toString(), title = playlist.title, coverUri = cover),
                        boxSize = 110.dp,
                        corner = 18.dp,
                        onClick = coverPreviewClick(
                            com.ymusicfree.data.YandexApi.coverUrl(cover, 800),
                            playlist.title,
                        ),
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
                    // Описание показываем только у пользовательских плейлистов:
                    // у виртуальных («Мне нравится», дизлайки, история) поле
                    // description хранит служебную подпись и дублировало подзаголовок.
                    if (!playlist.isVirtual && !playlist.description.isNullOrBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = playlist.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                // Сердечко лайка рядом с обложкой чужого плейлиста
                // (например, из «Вам понравилось»).
                if (!playlist.isVirtual && playlist.uid != 0L && playlist.uid != myUid) {
                    val playlistLiked = playlist.likedByMe
                    IconButton(onClick = { viewModel.toggleLikePlaylist(playlist) }) {
                        Icon(
                            imageVector = if (playlistLiked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                            contentDescription = if (playlistLiked) "Убрать лайк" else "Лайкнуть плейлист",
                            tint = if (playlistLiked) MaterialTheme.colorScheme.primary else TextSecondary,
                        )
                    }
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
                if (!playlist.isVirtual || playlist.isLiked) {
                    DetailActionButton(
                        label = "Поделиться",
                        icon = Icons.Filled.Share,
                        primary = false,
                        onClick = { viewModel.sharePlaylist(playlist) },
                    )
                    DetailActionButton(
                        label = "Ссылка",
                        icon = Icons.Filled.Link,
                        primary = false,
                        onClick = { viewModel.copyPlaylistLink(playlist) },
                    )
                }
                if (editable) {
                    DetailActionButton(
                        label = "Изменить",
                        icon = Icons.Filled.Edit,
                        primary = false,
                        onClick = {
                            editTitle = playlist.title
                            editDescription = playlist.description ?: ""
                            editPrivate = playlist.visibility == "private"
                            editOpen = true
                        },
                    )
                }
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = "Поиск",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                OutlinedTextField(
                    value = searchInput,
                    onValueChange = { searchInput = it },
                    singleLine = true,
                    placeholder = { Text("Поиск в плейлисте…") },
                    leadingIcon = {},
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 4.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedBorderColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.32f),
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                    ),
                    textStyle = MaterialTheme.typography.bodyMedium,
                )
                if (searchInput.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            searchInput = ""
                            localSearchQuery = ""
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Очистить",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        if (localSearchQuery.isNotEmpty() && filteredTracks.isEmpty()) {
            item {
                Text(
                    "Ничего не найдено по запросу «$localSearchQuery»",
                    color = TextSecondary,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            }
        } else if (loading && tracks.isEmpty()) {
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

        // В плейлисте один трек может встречаться несколько раз.
        itemsIndexed(displayedTracks, key = { index, track -> "$index:${track.id}" }) { _, track ->
            TrackRow(
                track = track,
                playing = track.id == currentTrackId,
                downloaded = isDownloaded(track.id),
                cached = track.id in cacheIds,
                isSpoofed = isSpoofed(track.id),
                showSpoofIndicator = showSpoofIndicator,
                showAlbum = showAlbum,
                downloadProgress = if (downloadsInProgress.contains(track.id)) {
                    downloadProgress[track.id] ?: 0f
                } else {
                    null
                },
                isLiked = liked.contains(track.id),
                onClick = {
                    // При активном поиске очередь строим только из найденных треков,
                    // а не из всего плейлиста.
                    val sourceTracks = if (localSearchQuery.isNotEmpty()) filteredTracks else tracks
                    val startIndex = sourceTracks.indexOfFirst { it.id == track.id }
                    if (startIndex >= 0) {
                        val isLiked = playlist.isLiked
                        val isDisliked = playlist.isDisliked
                        val isDownloads = playlist.kind == Playlist.DOWNLOADS_KIND
                        val contextItem = when {
                            isLiked -> playlist.uid.takeIf { it != 0L }?.let { "$it:3" }
                            isDisliked || isDownloads -> null
                            else -> playlist.uid.takeIf { it != 0L }?.let { "$it:${playlist.kind}" }
                        }
                        val source = QueueSource(
                            kind = when {
                                isLiked -> QueueKind.LIKED
                                isDisliked -> QueueKind.DISLIKED
                                isDownloads -> QueueKind.DOWNLOADED
                                else -> QueueKind.PLAYLIST
                            },
                            title = playlist.title,
                            subtitle = "${sourceTracks.size} треков",
                            coverUri = playlist.coverUri ?: tracks.firstOrNull()?.cover,
                            context = if (contextItem != null) "playlist" else "other",
                            contextItem = contextItem,
                            playlistId = contextItem,
                            from = if (isDownloads) {
                                "desktop-downloaded-default"
                            } else {
                                "desktop-playlist-playlist-default"
                            },
                        )
                        viewModel.playTracks(sourceTracks, startIndex, source, keepStart = true)
                    }
                },
                onDownload = { onDownload(track) },
                onDeleteDownload = { onDeleteTrackDownload?.invoke(track) },
                onArtistClick = { artist ->
                    onArtist(artist)
                },
                onAlbumClick = { onAlbum(track) },
                onLike = { onLike(track) },
                onPlayOriginal = { onPlayOriginal(track) },
                onReplaceAudio = {
                    onReplaceAudio?.invoke(track)
                },
                onReplaceCover = {
                    onReplaceCover?.invoke(track)
                },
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
                    Modifier.glassSurface()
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
