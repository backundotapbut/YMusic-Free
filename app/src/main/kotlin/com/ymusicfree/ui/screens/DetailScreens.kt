package com.ymusicfree.ui.screens

import com.ymusicfree.ui.theme.LocalReduceMotion
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.ymusicfree.data.ReplacementPrioritySetting
import com.ymusicfree.data.model.Album
import com.ymusicfree.data.model.Artist
import com.ymusicfree.data.model.ArtistStats
import com.ymusicfree.data.model.QueueKind
import com.ymusicfree.data.model.QueueSource
import com.ymusicfree.data.model.Track
import com.ymusicfree.ui.DetailRoute
import com.ymusicfree.ui.PlayerViewModel
import com.ymusicfree.ui.components.AlbumMenuOverlay
import com.ymusicfree.ui.components.AlbumMoreButton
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
import java.io.File

/**
 * Полноэкранная страница исполнителя или альбома.
 *
 * Открывается поверх текущей вкладки, поэтому навигация не теряет состояние
 * главной/поиска/плейлистов.
 */
@UnstableApi
@Composable
fun DetailScreen(
    viewModel: PlayerViewModel,
    onClose: () -> Unit,
) {
    val detail by viewModel.detail.collectAsStateWithLifecycle()
    val current by viewModel.currentTrack.collectAsStateWithLifecycle()
    val liked by viewModel.likedIds.collectAsStateWithLifecycle()
    val likedAlbumIds by viewModel.likedAlbumIds.collectAsStateWithLifecycle()
    val likedArtistIds by viewModel.likedArtistIds.collectAsStateWithLifecycle()
    val downloadsInProgress by viewModel.downloadsInProgress.collectAsStateWithLifecycle()
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val downloadedIds by viewModel.downloadedIds.collectAsStateWithLifecycle()
    val settings by viewModel.settingsState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var replaceTrackId: String? = null
    // Меню «⋮» в шапке исполнителя (поделиться / скопировать ссылку).
    var artistMenuOpen by remember { mutableStateOf(false) }
    // Меню «⋮» альбома (поделиться, скачать, открыть и т.п.).
    var menuAlbum by remember { mutableStateOf<Album?>(null) }
    var lastMenuAlbum by remember { mutableStateOf<Album?>(null) }
    LaunchedEffect(menuAlbum) {
        if (menuAlbum != null) lastMenuAlbum = menuAlbum
    }

    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: android.net.Uri? ->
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

    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: android.net.Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        val id = replaceTrackId ?: return@rememberLauncherForActivityResult
        val cache = File(context.cacheDir, "import").apply { mkdirs() }
        val target = File(cache, "cover_$id.jpg")
        val copied = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            target
        }.getOrNull()
        if (copied != null) {
            viewModel.replaceTrackCover(id, copied)
        }
        replaceTrackId = null
    }

    val route = detail.route
    if (route == null) {
        onClose()
        return
    }

    val artistRoute = route as? DetailRoute.Artist
    val sourceKind = when (route) {
        is DetailRoute.Album -> QueueKind.ALBUM
        is DetailRoute.Artist -> QueueKind.ARTIST
    }
    // Очередь основного списка страницы: альбом или все треки исполнителя.
    val detailQueueSource = QueueSource(
        kind = sourceKind,
        title = detail.title,
        subtitle = detail.subtitle,
        coverUri = detail.coverUri,
        context = if (sourceKind == QueueKind.ALBUM) "album" else "artist",
        contextItem = when (route) {
            is DetailRoute.Album -> route.id
            is DetailRoute.Artist -> route.id
        }.takeIf { it != 0L }?.toString(),
        albumId = (route as? DetailRoute.Album)?.id,
        from = if (sourceKind == QueueKind.ALBUM) {
            "desktop-album-album-default"
        } else {
            "desktop-artist-artist-default"
        },
    )
    // «Знакомое нам» играет отдельной очередью без контекста артиста, чтобы
    // не искажать метрики прослушиваний.
    val familiarQueueSource = QueueSource(
        kind = QueueKind.OTHER,
        title = "Знакомое нам · ${detail.title}",
        subtitle = detail.subtitle,
        coverUri = detail.coverUri,
    )
    val trackRowContent: @Composable (Track, List<Track>, Int, QueueSource) -> Unit = { track, queue, index, source ->
        TrackRow(
            track = track,
            playing = track.id == current?.id,
            downloaded = track.id in downloadedIds,
            isSpoofed = viewModel.hasPlayerReplacement(track.id),
            showSpoofIndicator = settings.censorshipShowIndicator,
            showAlbum = settings.showAlbumNames,
            downloadProgress = if (downloadsInProgress.contains(track.id)) {
                downloadProgress[track.id] ?: 0f
            } else {
                null
            },
            isLiked = liked.contains(track.id),
            onClick = {
                if (track.id == current?.id) {
                    // Клик на текущий трек — пауза/воспроизведение вместо перезапуска.
                    viewModel.toggle()
                } else {
                    viewModel.playTracks(queue, index, source, keepStart = true)
                }
            },
            onDownload = { viewModel.download(track) },
            onDeleteDownload = { viewModel.deleteDownload(track.id) },
            onArtistClick = { artist ->
                viewModel.openArtistForTrack(track, artist)
            },
            onAlbumClick = { viewModel.openAlbumForTrack(track) },
            onLike = { viewModel.toggleLike(track) },
            onPlayOriginal = { viewModel.playTrackOriginal(track) },
            onReplaceAudio = {
                replaceTrackId = track.id
                audioPicker.launch(arrayOf("audio/*"))
            },
            onReplaceCover = {
                replaceTrackId = track.id
                coverPicker.launch(arrayOf("image/*"))
            },
        )
    }
    val listState = rememberLazyListState()
    // Свёрнутые секции страницы исполнителя. При переходе на другую страницу
    // все секции снова развёрнуты.
    var collapsedSections by remember(route) { mutableStateOf(setOf<String>()) }
    val toggleSection: (String) -> Unit = { id ->
        collapsedSections = if (id in collapsedSections) collapsedSections - id else collapsedSections + id
    }
    // При переходе на другого исполнителя/альбом прокручиваем страницу наверх
    // и закрываем меню шапки.
    LaunchedEffect(route) {
        artistMenuOpen = false
        listState.scrollToItem(0)
    }

    // Догрузка треков исполнителя по мере прокрутки: как только «хвост»
    // секции популярных треков показался на экране, запрашиваем следующую
    // страницу. Пока грузится одна страница, повторные запросы не идут.
    val tracksTailVisible by remember {
        derivedStateOf {
            listState.layoutInfo.visibleItemsInfo.any { it.key == "popular_tracks_tail" }
        }
    }
    LaunchedEffect(tracksTailVisible, detail.route, detail.tracks.size, detail.tracksHasMore) {
        if (tracksTailVisible && detail.tracksHasMore && !detail.tracksLoadingMore) {
            viewModel.loadMoreArtistTracks()
        }
    }

    // Плавное появление страницы альбома/исполнителя при открытии из
    // «Трендов», «Поиска» и других мест: лёгкий сдвиг снизу + масштаб + фейд.
    val reduceMotion = LocalReduceMotion.current
    val appear = remember { Animatable(if (reduceMotion) 1f else 0f) }
    LaunchedEffect(route) {
        if (reduceMotion) {
            appear.snapTo(1f)
        } else {
            appear.snapTo(0f)
            appear.animateTo(1f, animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing))
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .graphicsLayer {
                val p = appear.value
                alpha = p
                translationY = (1f - p) * 44.dp.toPx()
                scaleX = 0.96f + 0.04f * p
                scaleY = 0.96f + 0.04f * p
            },
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            contentPadding = bottomInsetPadding(28.dp),
        ) {
            item {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад", tint = MaterialTheme.colorScheme.onSurface)
                    }
                    Text(
                        text = detail.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = TextSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    // Поделиться доступно только для каталоговых исполнителей
                    // (id > 0); у загруженных пользователем страницы нет.
                    if (artistRoute != null && artistRoute.id > 0L) {
                        IconButton(onClick = { artistMenuOpen = true }) {
                            Icon(
                                Icons.Filled.MoreVert,
                                contentDescription = "Ещё",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (detail.coverUri != null) {
                        CoverArt(
                            track = Track(id = "", title = detail.title, coverUri = detail.coverUri),
                            boxSize = 120.dp,
                            corner = 20.dp,
                            onClick = coverPreviewClick(
                                com.ymusicfree.data.YandexApi.coverUrl(detail.coverUri, 800),
                                detail.title,
                            ),
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(120.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .glassSurface(),
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = detail.title,
                            style = MaterialTheme.typography.headlineMedium,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        detail.subtitle?.let {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    // Сердечко лайка рядом с обложкой/названием: для альбома
                    // и исполнителя (каталоговые id > 0).
                    if (route is DetailRoute.Artist && route.id > 0L) {
                        val artistLiked = route.id in likedArtistIds
                        IconButton(onClick = { viewModel.toggleArtistLike(route.id) }) {
                            Icon(
                                imageVector = if (artistLiked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                                contentDescription = if (artistLiked) "Убрать лайк" else "Лайкнуть исполнителя",
                                tint = if (artistLiked) MaterialTheme.colorScheme.primary else TextSecondary,
                            )
                        }
                    } else if (route is DetailRoute.Album) {
                        val album = detail.album
                        val albumId = album?.id?.takeIf { it > 0L } ?: route.id
                        if (albumId > 0L) {
                            val albumLiked = albumId in likedAlbumIds
                            IconButton(onClick = {
                                viewModel.toggleAlbumLike(
                                    album ?: com.ymusicfree.data.model.Album(id = albumId, title = detail.title),
                                )
                            }) {
                                Icon(
                                    imageVector = if (albumLiked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                                    contentDescription = if (albumLiked) "Убрать лайк" else "Лайкнуть альбом",
                                    tint = if (albumLiked) MaterialTheme.colorScheme.primary else TextSecondary,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DetailButton(
                        label = "Слушать",
                        icon = Icons.Filled.PlayArrow,
                        primary = true,
                        onClick = viewModel::playDetail,
                    )
                    DetailButton(
                        label = "Перемешать",
                        icon = Icons.Filled.Shuffle,
                        primary = false,
                        onClick = viewModel::playDetailShuffled,
                    )
                }
                Spacer(Modifier.height(12.dp))
            }

            if (detail.loading) {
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

            detail.error?.let { message ->
                item {
                    Text(
                        text = message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
            }

            if (artistRoute == null) {
                // Страница альбома: обычный список треков.
                itemsIndexed(detail.tracks, key = { index, track -> "$index:${track.id}" }) { index, track ->
                    trackRowContent(track, detail.tracks, index, detailQueueSource)
                }
            } else {
                // Страница исполнителя: слушатели, сворачиваемые секции
                // популярных треков/альбомов, «Знакомое нам» и похожих
                // исполнителей.
                if (!detail.loading) {
                    detail.stats?.takeIf { it.lastMonthListeners > 0 }?.let { stats ->
                        item(key = "artist_stats") {
                            ArtistListenersRow(stats)
                        }
                    }
                }

                if (detail.tracks.isNotEmpty()) {
                    item(key = "popular_tracks_header") {
                        CollapsibleSectionHeader(
                            title = "Популярные треки",
                            count = detail.tracksTotal.takeIf { it > detail.tracks.size } ?: detail.tracks.size,
                            expanded = "tracks" !in collapsedSections,
                            onToggle = { toggleSection("tracks") },
                        )
                    }
                    // Треки — отдельные ленивые элементы: даже при сотнях
                    // треков компилируются и рисуются только видимые строки.
                    if ("tracks" !in collapsedSections) {
                        itemsIndexed(
                            detail.tracks,
                            key = { index, track -> "popular:$index:${track.id}" },
                        ) { index, track ->
                            trackRowContent(track, detail.tracks, index, detailQueueSource)
                        }
                        if (detail.tracksLoadingMore) {
                            item(key = "popular_tracks_loading") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 12.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.dp,
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        text = "Загружаем ещё треки…",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = TextSecondary,
                                    )
                                }
                            }
                        }
                        // Невидимый «хвост» секции: когда он появляется в зоне
                        // видимости, догружаем следующую страницу треков.
                        if (detail.tracksHasMore) {
                            item(key = "popular_tracks_tail") {
                                Spacer(Modifier.height(1.dp))
                            }
                        }
                    }
                }

                if (detail.albums.isNotEmpty()) {
                    item(key = "popular_albums") {
                        CollapsibleSection(
                            title = "Популярные альбомы",
                            count = detail.albums.size,
                            expanded = "albums" !in collapsedSections,
                            onToggle = { toggleSection("albums") },
                        ) {
                            AlbumCardsRow(
                                albums = detail.albums,
                                keyPrefix = "album",
                                onOpen = { album -> viewModel.openAlbum(album.id, album.title) },
                                onMenu = { menuAlbum = it },
                            )
                        }
                    }
                }

                if (detail.familiarTracks.isNotEmpty() || detail.familiarAlbums.isNotEmpty()) {
                    item(key = "familiar") {
                        CollapsibleSection(
                            title = "Знакомое нам",
                            count = detail.familiarTracks.size.takeIf { it > 0 }
                                ?: detail.familiarAlbums.size,
                            expanded = "familiar" !in collapsedSections,
                            onToggle = { toggleSection("familiar") },
                        ) {
                            Column {
                                detail.familiarTracks.forEachIndexed { index, track ->
                                    key("familiar:$index:${track.id}") {
                                        trackRowContent(
                                            track,
                                            detail.familiarTracks,
                                            index,
                                            familiarQueueSource,
                                        )
                                    }
                                }
                                if (detail.familiarAlbums.isNotEmpty()) {
                                    Spacer(Modifier.height(4.dp))
                                    AlbumCardsRow(
                                        albums = detail.familiarAlbums,
                                        keyPrefix = "familiar_album",
                                        onOpen = { album -> viewModel.openAlbum(album.id, album.title) },
                                        onMenu = { menuAlbum = it },
                                    )
                                }
                            }
                        }
                    }
                }

                if (detail.similarArtists.isNotEmpty()) {
                    item(key = "similar_artists") {
                        CollapsibleSection(
                            title = "Похожие исполнители",
                            count = detail.similarArtists.size,
                            expanded = "similar" !in collapsedSections,
                            onToggle = { toggleSection("similar") },
                        ) {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                contentPadding = PaddingValues(bottom = 4.dp),
                            ) {
                                itemsIndexed(
                                    detail.similarArtists,
                                    key = { index, artist -> "similar:$index:${artist.id}" },
                                ) { _, artist ->
                                    SimilarArtistCard(
                                        artist = artist,
                                        onClick = { viewModel.openArtist(artist.id, artist.name) },
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                }
            }
        }

        // «Три точки» в шапке исполнителя: поделиться и скопировать ссылку.
        AppMenuOverlay(
            expanded = artistMenuOpen,
            onDismiss = { artistMenuOpen = false },
            bottomPadding = appMenuBottomPadding(),
        ) {
            val artistId = artistRoute?.id ?: 0L
            if (artistId > 0L) {
                val artistLiked = artistId in likedArtistIds
                MenuAction(
                    icon = if (artistLiked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    label = if (artistLiked) "Убрать лайк" else "Лайкнуть исполнителя",
                    tint = if (artistLiked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    onClick = {
                        artistMenuOpen = false
                        viewModel.toggleArtistLike(artistId)
                    },
                )
                MenuAction(
                    icon = Icons.Filled.Share,
                    label = "Поделиться",
                    onClick = {
                        artistMenuOpen = false
                        viewModel.shareArtist(artistId, detail.title)
                    },
                )
                MenuDivider()
                MenuAction(
                    icon = Icons.Filled.Link,
                    label = "Скопировать ссылку",
                    onClick = {
                        artistMenuOpen = false
                        viewModel.copyArtistLink(artistId)
                    },
                )
            }
        }

        // Меню «⋮» альбома: играть, перемешать, скачать, поделиться, открыть.
        AppMenuOverlay(
            expanded = menuAlbum != null,
            onDismiss = { menuAlbum = null },
            bottomPadding = appMenuBottomPadding(),
        ) {
            val shown = menuAlbum ?: lastMenuAlbum
            if (shown != null) {
                AlbumMenuOverlay(shown, { menuAlbum = null }, viewModel)
            }
        }
    }
}

/** Строка статистики исполнителя: слушатели за месяц и прирост/убыль. */
@Composable
private fun ArtistListenersRow(stats: ArtistStats) {
    val delta = stats.lastMonthListenersDelta
    val deltaColor = when {
        delta > 0 -> Color(0xFF4CAF50)
        delta < 0 -> MaterialTheme.colorScheme.error
        else -> TextSecondary
    }
    val deltaText = when {
        delta > 0 -> "▲ +${formatCount(delta)} за месяц"
        delta < 0 -> "▼ −${formatCount(-delta)} за месяц"
        else -> "без изменений за месяц"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .glassSurface(RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Filled.Person,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "${formatCount(stats.lastMonthListeners)} " +
                    "${plural(stats.lastMonthListeners, "слушатель", "слушателя", "слушателей")} в месяц",
                style = MaterialTheme.typography.titleMedium,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = deltaText,
            style = MaterialTheme.typography.bodyMedium,
            color = deltaColor,
        )
    }
    Spacer(Modifier.height(8.dp))
}

/**
 * Сворачиваемая секция страницы исполнителя: заголовок со стрелкой и
 * счётчиком, содержимое плавно разворачивается/сворачивается по нажатию.
 */
@Composable
private fun CollapsibleSection(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    count: Int? = null,
    content: @Composable () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        CollapsibleSectionHeader(
            title = title,
            count = count,
            expanded = expanded,
            onToggle = onToggle,
        )
        val reduceMotion = LocalReduceMotion.current
        AnimatedVisibility(
            visible = expanded,
            enter = if (reduceMotion) {
                fadeIn(tween(0))
            } else {
                expandVertically(
                    animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
                    expandFrom = Alignment.Top,
                ) + fadeIn(animationSpec = tween(durationMillis = 200))
            },
            exit = if (reduceMotion) {
                fadeOut(tween(0))
            } else {
                shrinkVertically(
                    animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                    shrinkTowards = Alignment.Top,
                ) + fadeOut(animationSpec = tween(durationMillis = 120))
            },
        ) {
            content()
        }
    }
}

/** Заголовок сворачиваемой секции: название, счётчик и вращающаяся стрелка. */
@Composable
private fun CollapsibleSectionHeader(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    count: Int? = null,
) {
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 0f else -90f,
        animationSpec = tween(durationMillis = if (LocalReduceMotion.current) 0 else 220, easing = FastOutSlowInEasing),
        label = "sectionArrow",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onToggle)
            .padding(top = 12.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (count != null) {
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.labelLarge,
                color = TextSecondary,
                modifier = Modifier.padding(end = 6.dp),
            )
        }
        Icon(
            imageVector = Icons.Filled.ExpandMore,
            contentDescription = if (expanded) "Свернуть" else "Развернуть",
            tint = TextSecondary,
            modifier = Modifier
                .size(24.dp)
                .rotate(arrowRotation),
        )
    }
}

/** Горизонтальный ряд карточек альбомов. */
@Composable
private fun AlbumCardsRow(
    albums: List<Album>,
    keyPrefix: String,
    onOpen: (Album) -> Unit,
    onMenu: (Album) -> Unit = {},
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 4.dp),
    ) {
        itemsIndexed(albums, key = { index, album -> "$keyPrefix:$index:${album.id}" }) { _, album ->
            AlbumCard(
                album = album,
                onClick = { onOpen(album) },
                onMenu = { onMenu(album) },
            )
        }
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun AlbumCard(
    album: Album,
    onClick: () -> Unit,
    onMenu: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .width(140.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(140.dp)
                .clip(RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.TopEnd,
        ) {
            CoverArt(
                track = Track(id = "album_${album.id}", title = album.title, coverUri = album.cover),
                boxSize = 140.dp,
                corner = 12.dp,
                onClick = coverPreviewClick(
                    com.ymusicfree.data.YandexApi.coverUrl(album.cover, 600),
                    album.title,
                ),
            )
            if (onMenu != null) {
                AlbumMoreButton(
                    onClick = onMenu,
                    modifier = Modifier.padding(6.dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = album.title,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val meta = listOfNotNull(
            album.year?.takeIf { it > 0 }?.toString(),
            albumTypeLabel(album.type),
        ).joinToString(" · ")
        if (meta.isNotBlank()) {
            Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SimilarArtistCard(artist: Artist, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .width(96.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CoverArt(
            track = Track(id = "artist_${artist.id}", title = artist.name, coverUri = artist.coverUri),
            boxSize = 96.dp,
            corner = 48.dp,
            onClick = coverPreviewClick(
                com.ymusicfree.data.YandexApi.coverUrl(artist.coverUri, 600),
                artist.name,
            ),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = artist.name,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

private fun albumTypeLabel(type: String?): String? = when (type?.lowercase()) {
    "album" -> "Альбом"
    "single" -> "Сингл"
    "ep" -> "EP"
    "compilation" -> "Сборник"
    else -> type?.takeIf { it.isNotBlank() }
}

/** Число с пробелами между разрядами: 356355 → «356 355». */
private fun formatCount(value: Int): String {
    val digits = kotlin.math.abs(value.toLong()).toString()
    val builder = StringBuilder()
    for ((index, char) in digits.withIndex()) {
        if (index > 0 && (digits.length - index) % 3 == 0) builder.append('\u00A0')
        builder.append(char)
    }
    return builder.toString()
}

private fun plural(value: Int, one: String, few: String, many: String): String {
    val mod100 = kotlin.math.abs(value) % 100
    val mod10 = mod100 % 10
    return when {
        mod100 in 11..14 -> many
        mod10 == 1 -> one
        mod10 in 2..4 -> few
        else -> many
    }
}

@Composable
private fun DetailButton(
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
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (primary) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (primary) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
        )
    }
}
