package com.ymusicfree.ui.screens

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.ymusicfree.ui.PlayerViewModel
import com.ymusicfree.data.model.QueueKind
import com.ymusicfree.data.model.QueueSource
import com.ymusicfree.ui.components.AlbumRow
import com.ymusicfree.ui.components.ArtistRow
import com.ymusicfree.ui.components.TrackRow
import com.ymusicfree.ui.components.bottomInsetPadding
import com.ymusicfree.ui.theme.TextSecondary

/**
 * Поиск треков, исполнителей и альбомов. Вкладки переключают тип результата.
 */
@UnstableApi
@Composable
fun SearchScreen(viewModel: PlayerViewModel) {
    val tracks by viewModel.searchTracks.collectAsStateWithLifecycle()
    val artists by viewModel.searchArtists.collectAsStateWithLifecycle()
    val albums by viewModel.searchAlbums.collectAsStateWithLifecycle()
    val totals by viewModel.searchTotals.collectAsStateWithLifecycle()
    val searching by viewModel.searching.collectAsStateWithLifecycle()
    val query by viewModel.searchQuery.collectAsStateWithLifecycle()
    val current by viewModel.currentTrack.collectAsStateWithLifecycle()
    val liked by viewModel.likedIds.collectAsStateWithLifecycle()
    val downloadsInProgress by viewModel.downloadsInProgress.collectAsStateWithLifecycle()
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val downloadedIds by viewModel.downloadedIds.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val settings by viewModel.settingsState.collectAsStateWithLifecycle()

    var tab by remember { mutableIntStateOf(0) }
    var text by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(16.dp))
        Text("Поиск", style = MaterialTheme.typography.displaySmall)
        Spacer(Modifier.height(10.dp))

        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                viewModel.search(it)
            },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Трек, исполнитель, альбом") },
            singleLine = true,
            shape = RoundedCornerShape(18.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                cursorColor = MaterialTheme.colorScheme.primary,
            ),
            keyboardActions = KeyboardActions(onDone = { viewModel.search(text) }),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            trailingIcon = {
                if (searching) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(Icons.Filled.Search, contentDescription = "Искать")
                }
            },
        )

        Spacer(Modifier.height(8.dp))

        error?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }

        TabRow(
            selectedTabIndex = tab,
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.primary,
        ) {
            listOf(
                "Треки" to totals.first,
                "Исполнители" to totals.second,
                "Альбомы" to totals.third,
            ).forEachIndexed { index, (label, count) ->
                Tab(
                    selected = tab == index,
                    onClick = { tab = index },
                    text = {
                        // Название вкладки и счётчик — в две строки: иначе
                        // «Исполнители · 12» не влезает в треть ширины экрана
                        // и обрезается до «Исполнител».
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = label,
                                maxLines = 1,
                                softWrap = false,
                            )
                            if (count > 0) {
                                Text(
                                    text = count.toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    },
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        if (query.isBlank()) {
            Text(
                "Введите запрос — треки, исполнители и альбомы появятся здесь.",
                color = TextSecondary,
            )
            return@Column
        }

        when (tab) {
            0 -> TrackResults(
                viewModel = viewModel,
                tracks = tracks,
                currentId = current?.id,
                liked = liked,
                downloadedIds = downloadedIds,
                downloadsInProgress = downloadsInProgress,
                downloadProgress = downloadProgress,
                showAlbum = settings.showAlbumNames,
            )

            1 -> ArtistResults(artists = artists, onOpen = viewModel::openArtist)
            else -> AlbumResults(albums = albums, onOpen = viewModel::openAlbum)
        }
    }
}

@UnstableApi
@Composable
private fun TrackResults(
    viewModel: PlayerViewModel,
    tracks: List<com.ymusicfree.data.model.Track>,
    currentId: String?,
    liked: Set<String>,
    downloadedIds: Set<String>,
    downloadsInProgress: Set<String>,
    downloadProgress: Map<String, Float>,
    showAlbum: Boolean = false,
) {
    if (tracks.isEmpty()) {
        Text("Треки не найдены.", color = TextSecondary)
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "Найдено треков: ${tracks.size}",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
            modifier = Modifier.weight(1f),
        )
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.primary)
                .clickable { viewModel.playSearchAll() }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.surface,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text("Играть всё", color = MaterialTheme.colorScheme.surface, style = MaterialTheme.typography.labelLarge)
        }
    }
    Spacer(Modifier.height(4.dp))
    LazyColumn(contentPadding = bottomInsetPadding(24.dp)) {
        itemsIndexed(tracks, key = { index, track -> "$index:${track.id}" }) { index, track ->
            TrackRow(
                track = track,
                playing = track.id == currentId,
                downloaded = track.id in downloadedIds,
                isSpoofed = viewModel.hasPlayerReplacement(track.id),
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
                        // Клик на текущий трек — пауза/воспроизведение вместо перезапуска.
                        viewModel.toggle()
                    } else {
                        viewModel.playTracks(
                            tracks = tracks,
                            startIndex = index,
                            source = QueueSource(
                                kind = QueueKind.SEARCH,
                                title = "Поиск",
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
                onArtistClick = { artist ->
                    viewModel.openArtistForTrack(track, artist)
                },
                onAlbumClick = { viewModel.openAlbumForTrack(track) },
                onLike = { viewModel.toggleLike(track) },
                onPlayOriginal = { viewModel.playTrackOriginal(track) },
            )
        }
    }
}

@Composable
private fun ArtistResults(
    artists: List<com.ymusicfree.data.model.Artist>,
    onOpen: (Long, String) -> Unit,
) {
    if (artists.isEmpty()) {
        Text("Исполнители не найдены.", color = TextSecondary)
        return
    }
    LazyColumn(contentPadding = bottomInsetPadding(24.dp)) {
        items(artists) { artist ->
            ArtistRow(
                name = artist.name,
                subtitle = buildString {
                    if (artist.genres.isNotEmpty()) append(artist.genres.joinToString(", "))
                    val count = artist.counts?.tracks ?: 0
                    if (count > 0) {
                        if (isNotEmpty()) append(" · ")
                        append("$count треков")
                    }
                }.ifBlank { "Исполнитель" },
                coverUri = artist.coverUri,
                onClick = { onOpen(artist.id, artist.name) },
            )
        }
    }
}

@Composable
private fun AlbumResults(
    albums: List<com.ymusicfree.data.model.Album>,
    onOpen: (Long, String) -> Unit,
) {
    if (albums.isEmpty()) {
        Text("Альбомы не найдены.", color = TextSecondary)
        return
    }
    LazyColumn(contentPadding = bottomInsetPadding(24.dp)) {
        items(albums) { album ->
            AlbumRow(
                title = album.title,
                subtitle = buildString {
                    if (album.artistNames.isNotBlank()) append(album.artistNames)
                    album.year?.let {
                        if (isNotEmpty()) append(" · ")
                        append(it)
                    }
                    if (album.trackCount > 0) {
                        if (isNotEmpty()) append(" · ")
                        append("${album.trackCount} треков")
                    }
                }.ifBlank { "Альбом" },
                coverUri = album.cover,
                onClick = { onOpen(album.id, album.title) },
            )
        }
    }
}
