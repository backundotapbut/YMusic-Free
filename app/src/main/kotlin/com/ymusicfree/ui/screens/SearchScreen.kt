package com.ymusicfree.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.ymusicfree.data.YandexApi
import com.ymusicfree.data.model.Album
import com.ymusicfree.data.model.Artist
import com.ymusicfree.data.model.LandingCard
import com.ymusicfree.data.model.LandingCardKind
import com.ymusicfree.data.model.QueueKind
import com.ymusicfree.data.model.QueueSource
import com.ymusicfree.data.model.Track
import com.ymusicfree.ui.PlayerViewModel
import com.ymusicfree.ui.components.ArtistRow
import com.ymusicfree.ui.components.AlbumRow
import com.ymusicfree.ui.components.CoverArt
import com.ymusicfree.ui.components.TrackRow
import com.ymusicfree.ui.components.bottomInsetPadding
import com.ymusicfree.ui.theme.TextSecondary
import kotlinx.coroutines.delay

/** Чипсы-фильтры на странице результатов поиска. */
private enum class SearchFilter(val title: String) {
    TOP("Топ"),
    ARTISTS("Исполнители"),
    TRACKS("Треки"),
    WAVE("Моя волна"),
    ALBUMS("Альбомы"),
    PLAYLISTS("Плейлисты"),
    PODCASTS("Подкасты"),
}

/** Вкладки стартовой страницы поиска. */
private enum class SearchStartTab(val title: String) {
    POPULAR("Популярное"),
    HISTORY("История"),
}

/**
 * Поиск, оформленный по аналогии с вкладкой «Тренды»:
 * — единый LazyColumn во весь экран с нижним отступом под миниплеер и навбар
 *   (контент продолжается под стеклянными панелями, без чёрной полосы);
 * — стартовая страница «Популярное» — блоки /landing/skeleton/Search,
 *   «История» — /landing-blocks/history;
 * — открытие карточек: альбом/исполнитель — DetailScreen, плейлист —
 *   вкладка «Плейлисты» (как из «Трендов»).
 */
@UnstableApi
@Composable
fun SearchScreen(
    viewModel: PlayerViewModel,
    onOpenPlaylist: () -> Unit = {},
) {
    val tracks by viewModel.searchTracks.collectAsStateWithLifecycle()
    val artists by viewModel.searchArtists.collectAsStateWithLifecycle()
    val albums by viewModel.searchAlbums.collectAsStateWithLifecycle()
    val searching by viewModel.searching.collectAsStateWithLifecycle()
    val query by viewModel.searchQuery.collectAsStateWithLifecycle()
    val current by viewModel.currentTrack.collectAsStateWithLifecycle()
    val liked by viewModel.likedIds.collectAsStateWithLifecycle()
    val downloadsInProgress by viewModel.downloadsInProgress.collectAsStateWithLifecycle()
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val downloadedIds by viewModel.downloadedIds.collectAsStateWithLifecycle()
    val cacheIds by viewModel.cachedIds.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val settings by viewModel.settingsState.collectAsStateWithLifecycle()
    val removedTracks by viewModel.searchRemovedTracks.collectAsStateWithLifecycle()
    val removedAlbums by viewModel.searchRemovedAlbums.collectAsStateWithLifecycle()
    val removedArtists by viewModel.searchRemovedArtists.collectAsStateWithLifecycle()
    val searchLanding by viewModel.searchLanding.collectAsStateWithLifecycle()
    val searchHistory by viewModel.searchHistory.collectAsStateWithLifecycle()

    var text by remember { mutableStateOf(query) }
    LaunchedEffect(query) {
        text = query
    }
    var filter by rememberSaveable { mutableStateOf(SearchFilter.TOP) }
    var startTab by rememberSaveable { mutableStateOf(SearchStartTab.POPULAR) }

    // Поиск с debounce (по настройке «Задержка поиска в плейлисте»).
    LaunchedEffect(text, settings.playlistSearchDebounceMs) {
        val delayMs = settings.playlistSearchDebounceMs.coerceIn(0, 1000).toLong()
        if (delayMs > 0) {
            delay(delayMs)
        }
        if (text.isNotBlank()) {
            viewModel.search(text)
            viewModel.searchRemoved(text)
        }
    }

    // Загружаем блоки стартовой страницы поиска и историю.
    LaunchedEffect(Unit) {
        viewModel.loadSearchLanding()
    }

    // Открытие карточки лендинга — точно так же, как на вкладке «Тренды».
    val cardClick: (LandingCard) -> Unit = { card ->
        when (card.kind) {
            LandingCardKind.ALBUM -> {
                val album = card.album
                if (album != null) {
                    viewModel.openAlbum(album.id, album.title.ifBlank { card.title })
                } else {
                    card.id.toLongOrNull()?.takeIf { it > 0 }?.let { id ->
                        viewModel.openAlbum(id, card.title)
                    }
                }
            }
            LandingCardKind.PLAYLIST -> card.playlist?.let { playlist ->
                viewModel.openCollectionPlaylist(playlist)
                onOpenPlaylist()
            }
            LandingCardKind.ARTIST -> card.artist?.let { artist ->
                viewModel.openArtist(artist.id, artist.name.ifBlank { card.title })
            }
        }
    }

    val spoofedTrackIds = removedTracks.map { it.id }.toSet()
    val spoofedAlbumIds = removedAlbums.map { it.id.toString() }.toSet()
    val spoofedArtistIds = removedArtists.map { it.id.toString() }.toSet()

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = bottomInsetPadding(24.dp),
        ) {
            item(key = "search-header") {
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    Spacer(Modifier.height(16.dp))
                    Text("Поиск", style = MaterialTheme.typography.displaySmall)
                    Spacer(Modifier.height(10.dp))

                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Исполнитель, трек, альбом, плейлист") },
                        singleLine = true,
                        shape = RoundedCornerShape(18.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            cursorColor = MaterialTheme.colorScheme.primary,
                        ),
                        keyboardActions = KeyboardActions(onDone = {
                            viewModel.search(text)
                            viewModel.searchRemoved(text)
                        }),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        trailingIcon = {
                            if (searching) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                IconButton(onClick = {
                                    if (text.isNotBlank()) {
                                        viewModel.search(text)
                                        viewModel.searchRemoved(text)
                                    }
                                }) {
                                    Icon(Icons.Filled.Search, contentDescription = "Поиск")
                                }
                            }
                        },
                    )

                    if (text.isBlank()) {
                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SearchStartTab.entries.forEach { tab ->
                                TrendChip(
                                    label = tab.title,
                                    selected = startTab == tab,
                                    onClick = { startTab = tab },
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                    } else {
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }

            if (text.isBlank()) {
                when (startTab) {
                    SearchStartTab.POPULAR -> {
                        if (searchLanding.isEmpty()) {
                            item(key = "search-landing-empty") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 48.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(28.dp),
                                        strokeWidth = 2.dp,
                                    )
                                }
                            }
                        } else {
                            searchLanding.forEach { section ->
                                landingSection(
                                    section = section,
                                    viewModel = viewModel,
                                    currentId = current?.id,
                                    liked = liked,
                                    downloadedIds = downloadedIds,
                                    downloadsInProgress = downloadsInProgress,
                                    downloadProgress = downloadProgress,
                                    showAlbum = settings.showAlbumNames,
                                    showSpoofIndicator = settings.censorshipShowIndicator,
                                    onCard = cardClick,
                                )
                            }
                        }
                    }
                    SearchStartTab.HISTORY -> {
                        if (searchHistory.isEmpty()) {
                            item(key = "search-history-empty") {
                                EmptySearchSection(
                                    title = "История",
                                    subtitle = "Здесь появятся треки, которые вы искали и слушали",
                                )
                            }
                        } else {
                            item(key = "search-history-title") {
                                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                                    LandingSectionTitle("История")
                                }
                            }
                            searchTrackItems(
                                tracks = searchHistory,
                                sourceTitle = "История поиска",
                                viewModel = viewModel,
                                currentId = current?.id,
                                liked = liked,
                                downloadedIds = downloadedIds,
                                cacheIds = cacheIds,
                                downloadsInProgress = downloadsInProgress,
                                downloadProgress = downloadProgress,
                                spoofedIds = spoofedTrackIds,
                                showAlbum = settings.showAlbumNames,
                            )
                        }
                    }
                }
            } else {
                error?.let { message ->
                    item(key = "search-error") {
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                }

                item(key = "search-results-header") {
                    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "Результаты: $query",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(vertical = 6.dp),
                        )
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(SearchFilter.entries, key = { it.title }) { f ->
                                FilterChip(
                                    selected = filter == f,
                                    onClick = { filter = f },
                                    label = { Text(text = f.title) },
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }

                val allArtists = (artists + removedArtists).distinctBy { it.id }
                val allAlbums = (albums + removedAlbums).distinctBy { it.id }
                val allTracks = (tracks + removedTracks).distinctBy { it.id }

                when (filter) {
                    SearchFilter.TOP -> {
                        if (allArtists.isNotEmpty()) {
                            item(key = "top-artists") {
                                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                                    LandingSectionTitle("Исполнители")
                                }
                                SearchArtistHorizontal(
                                    artists = allArtists,
                                    spoofedIds = spoofedArtistIds,
                                    viewModel = viewModel,
                                )
                            }
                        }
                        if (allAlbums.isNotEmpty()) {
                            item(key = "top-albums") {
                                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                                    LandingSectionTitle("Альбомы")
                                }
                                SearchAlbumHorizontal(
                                    albums = allAlbums,
                                    spoofedIds = spoofedAlbumIds,
                                    viewModel = viewModel,
                                )
                            }
                        }
                        if (allTracks.isNotEmpty()) {
                            item(key = "top-tracks-title") {
                                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                                    LandingSectionTitle("Треки (${allTracks.size})")
                                }
                            }
                            searchTrackItems(
                                tracks = allTracks,
                                sourceTitle = "Поиск: $query",
                                viewModel = viewModel,
                                currentId = current?.id,
                                liked = liked,
                                downloadedIds = downloadedIds,
                                cacheIds = cacheIds,
                                downloadsInProgress = downloadsInProgress,
                                downloadProgress = downloadProgress,
                                spoofedIds = spoofedTrackIds,
                                showAlbum = settings.showAlbumNames,
                            )
                        }
                        if (allArtists.isEmpty() && allAlbums.isEmpty() && allTracks.isEmpty()) {
                            item(key = "top-empty") {
                                EmptySearchSection("Результаты", "По запросу ничего не найдено")
                            }
                        }
                    }
                    SearchFilter.ARTISTS -> {
                        if (allArtists.isEmpty()) {
                            item(key = "artists-empty") {
                                EmptySearchSection("Исполнители", "Исполнители не найдены")
                            }
                        } else {
                            item(key = "artists-title") {
                                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                                    LandingSectionTitle("Исполнители")
                                }
                            }
                            searchArtistItems(allArtists, spoofedArtistIds, viewModel)
                        }
                    }
                    SearchFilter.TRACKS -> {
                        if (allTracks.isEmpty()) {
                            item(key = "tracks-empty") {
                                EmptySearchSection("Треки", "Треки не найдены")
                            }
                        } else {
                            item(key = "tracks-title") {
                                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                                    LandingSectionTitle("Треки")
                                }
                            }
                            searchTrackItems(
                                tracks = allTracks,
                                sourceTitle = "Поиск: $query",
                                viewModel = viewModel,
                                currentId = current?.id,
                                liked = liked,
                                downloadedIds = downloadedIds,
                                cacheIds = cacheIds,
                                downloadsInProgress = downloadsInProgress,
                                downloadProgress = downloadProgress,
                                spoofedIds = spoofedTrackIds,
                                showAlbum = settings.showAlbumNames,
                            )
                        }
                    }
                    SearchFilter.ALBUMS -> {
                        if (allAlbums.isEmpty()) {
                            item(key = "albums-empty") {
                                EmptySearchSection("Альбомы", "Альбомы не найдены")
                            }
                        } else {
                            item(key = "albums-title") {
                                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                                    LandingSectionTitle("Альбомы")
                                }
                            }
                            searchAlbumItems(allAlbums, spoofedAlbumIds, viewModel)
                        }
                    }
                    SearchFilter.WAVE -> item(key = "wave-empty") {
                        EmptySearchSection("Моя волна", "Моя волна по запросу пока недоступна")
                    }
                    SearchFilter.PLAYLISTS -> item(key = "playlists-empty") {
                        EmptySearchSection("Плейлисты", "Поиск плейлистов пока недоступен")
                    }
                    SearchFilter.PODCASTS -> item(key = "podcasts-empty") {
                        EmptySearchSection("Подкасты", "Поиск подкастов пока недоступен")
                    }
                }
            }
        }
    }
}

/** Пустая секция результатов поиска. */
@Composable
private fun EmptySearchSection(title: String, subtitle: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
        )
    }
}

/** Строки исполнителей внутри общего LazyColumn. */
@Composable
private fun SearchArtistRowItem(
    artist: Artist,
    spoofedIds: Set<String>,
    viewModel: PlayerViewModel,
) {
    ArtistRow(
        name = artist.name,
        subtitle = listOfNotNull(
            artist.genres.joinToString(","),
            "${artist.counts?.tracks ?: 0} треков",
        ).joinToString(" • ").takeIf { it.isNotBlank() },
        coverUri = artist.coverUri,
        onClick = { viewModel.openArtist(artist.id, artist.name) },
        isSpoofed = artist.id.toString() in spoofedIds
    )
}

private fun LazyListScope.searchArtistItems(
    artists: List<Artist>,
    spoofedIds: Set<String>,
    viewModel: PlayerViewModel,
) {
    itemsIndexed(artists, key = { index, artist -> "artist:$index:${artist.id}" }) { _, artist ->
        Box(modifier = Modifier.padding(horizontal = 16.dp)) {
            SearchArtistRowItem(artist, spoofedIds, viewModel)
        }
    }
}

/** Строки альбомов внутри общего LazyColumn. */
@Composable
private fun SearchAlbumRowItem(
    album: Album,
    spoofedIds: Set<String>,
    viewModel: PlayerViewModel,
) {
    AlbumRow(
        title = album.title,
        subtitle = listOfNotNull(
            album.year?.takeIf { it > 0 }?.toString(),
            album.artistNames.takeIf { it.isNotBlank() },
        ).joinToString(" • "),
        coverUri = album.cover,
        onClick = { viewModel.openAlbum(album.id, album.title) },
        isSpoofed = album.id.toString() in spoofedIds
    )
}

private fun LazyListScope.searchAlbumItems(
    albums: List<Album>,
    spoofedIds: Set<String>,
    viewModel: PlayerViewModel,
) {
    itemsIndexed(albums, key = { index, album -> "album:$index:${album.id}" }) { _, album ->
        Box(modifier = Modifier.padding(horizontal = 16.dp)) {
            SearchAlbumRowItem(album, spoofedIds, viewModel)
        }
    }
}

/** Строки треков внутри общего LazyColumn (результаты/история). */
@UnstableApi
private fun LazyListScope.searchTrackItems(
    tracks: List<Track>,
    sourceTitle: String,
    viewModel: PlayerViewModel,
    currentId: String?,
    liked: Set<String>,
    downloadedIds: Set<String>,
    cacheIds: Set<String>,
    downloadsInProgress: Set<String>,
    downloadProgress: Map<String, Float>,
    spoofedIds: Set<String>,
    showAlbum: Boolean,
) {
    itemsIndexed(
        tracks,
        key = { index, track -> "search-track:$sourceTitle:$index:${track.id}" },
    ) { index, track ->
        Box(modifier = Modifier.padding(horizontal = 8.dp)) {
            TrackRow(
                track = track,
                playing = track.id == currentId,
                downloaded = track.id in downloadedIds,
                cached = track.id in cacheIds,
                isSpoofed = track.id in spoofedIds || viewModel.hasPlayerReplacement(track.id),
                showSpoofIndicator = true,
                showAlbum = showAlbum,
                downloadProgress = if (downloadsInProgress.contains(track.id)) {
                    downloadProgress[track.id] ?: 0f
                } else {
                    null
                },
                isLiked = liked.contains(track.id),
                onClick = {
                    if (track.id == currentId) {
                        viewModel.toggle()
                    } else {
                        viewModel.playTracks(
                            tracks = tracks,
                            startIndex = index,
                            source = QueueSource(
                                kind = QueueKind.SEARCH,
                                title = sourceTitle,
                                subtitle = "${tracks.size} треков",
                                coverUri = track.cover,
                                context = "search",
                                from = "desktop-search-search-default",
                            ),
                            keepStart = true,
                        )
                    }
                },
                onDownload = { viewModel.download(track) },
                onDeleteDownload = { viewModel.deleteDownload(track.id) },
                onArtistClick = { artist -> viewModel.openArtistForTrack(track, artist) },
                onAlbumClick = { viewModel.openAlbumForTrack(track) },
                onLike = { viewModel.toggleLike(track) },
                onPlayOriginal = { viewModel.playTrackOriginal(track) },
            )
        }
    }
}

/** Горизонтальный ряд исполнителей в топ-результатах. */
@Composable
private fun SearchArtistHorizontal(
    artists: List<Artist>,
    spoofedIds: Set<String>,
    viewModel: PlayerViewModel,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(artists, key = { "hartist:${it.id}" }) { artist ->
            Column(
                modifier = Modifier
                    .width(140.dp)
                    .clickable { viewModel.openArtist(artist.id, artist.name) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CoverArt(
                    track = Track(id = "hartist_${artist.id}", title = artist.name, coverUri = artist.coverUri),
                    boxSize = 120.dp,
                    corner = 60.dp,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = artist.name,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (artist.id.toString() in spoofedIds) {
                    Icon(
                        imageVector = Icons.Filled.Sync,
                        contentDescription = "Подмена аудио",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp).padding(top = 2.dp),
                    )
                }
            }
        }
    }
}

/** Горизонтальный ряд альбомов в топ-результатах. */
@Composable
private fun SearchAlbumHorizontal(
    albums: List<Album>,
    spoofedIds: Set<String>,
    viewModel: PlayerViewModel,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(albums, key = { "halbum:${it.id}" }) { album ->
            Column(
                modifier = Modifier
                    .width(140.dp)
                    .clickable { viewModel.openAlbum(album.id, album.title) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CoverArt(
                    track = Track(id = "halbum_${album.id}", title = album.title, coverUri = album.cover),
                    boxSize = 120.dp,
                    corner = 12.dp,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = album.title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (album.id.toString() in spoofedIds) {
                    Icon(
                        imageVector = Icons.Filled.Sync,
                        contentDescription = "Подмена аудио",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp).padding(top = 2.dp),
                    )
                }
            }
        }
    }
}
