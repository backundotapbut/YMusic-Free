package com.ymusicfree.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.ymusicfree.data.model.Album
import com.ymusicfree.data.model.Artist
import com.ymusicfree.data.model.InStyleGroup
import com.ymusicfree.data.model.LandingCard
import com.ymusicfree.data.model.LandingCardKind
import com.ymusicfree.data.model.LandingCategory
import com.ymusicfree.data.model.LandingSection
import com.ymusicfree.data.model.LandingSectionStyle
import com.ymusicfree.data.model.Playlist
import com.ymusicfree.data.model.Track
import com.ymusicfree.ui.PlayerViewModel
import com.ymusicfree.ui.components.CoverArt
import com.ymusicfree.ui.components.TrackRow
import com.ymusicfree.ui.components.bottomInsetPadding
import com.ymusicfree.ui.components.glassSurface
import com.ymusicfree.ui.theme.TextSecondary

/**
 * «Тренды» — страница коллекции Яндекс Музыки: горизонтальные категории
 * («Для вас», «Тренды», «Новые релизы», «В стиле …», «Премьера»,
 * «Настроили для вас») и секции выбранной категории.
 */
@UnstableApi
@Composable
fun TrendsScreen(
    viewModel: PlayerViewModel,
    onOpenPlaylist: () -> Unit = {},
) {
    val trends by viewModel.trends.collectAsStateWithLifecycle()
    var selected by rememberSaveable { mutableStateOf(LandingCategory.FOR_YOU) }
    val current by viewModel.currentTrack.collectAsStateWithLifecycle()
    val liked by viewModel.likedIds.collectAsStateWithLifecycle()
    val downloadsInProgress by viewModel.downloadsInProgress.collectAsStateWithLifecycle()
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val downloadedIds by viewModel.downloadedIds.collectAsStateWithLifecycle()
    val settings by viewModel.settingsState.collectAsStateWithLifecycle()

    LaunchedEffect(selected) { viewModel.ensureTrendsCategory(selected) }

    val categories = listOf(
        LandingCategory.FOR_YOU to "Для вас",
        LandingCategory.TRENDS to "Тренды",
        LandingCategory.NEW_RELEASES to "Новые релизы",
        LandingCategory.IN_STYLE to trends.inStyleLabel,
        LandingCategory.PREMIERE to "Премьера",
        LandingCategory.PERSONAL to "Настроили для вас",
    )
    val state = trends.categories[selected]

    val cardClick: (LandingCard) -> Unit = { card ->
        when (card.kind) {
            LandingCardKind.ALBUM -> card.album?.let { album ->
                viewModel.openAlbum(album.id, album.title)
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

    Box(modifier = Modifier.fillMaxSize()) {
        androidx.compose.foundation.lazy.LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentPadding = bottomInsetPadding(24.dp),
        ) {
            item(key = "trends-header") {
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    Spacer(Modifier.height(16.dp))
                    Text("Коллекция", style = MaterialTheme.typography.displaySmall)
                    Spacer(Modifier.height(10.dp))
                }
            }
            item(key = "trends-chips") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    categories.forEach { (id, label) ->
                        TrendChip(
                            label = label,
                            selected = id == selected,
                            onClick = { selected = id },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            when {
                state == null || state.loading -> item(key = "trends-loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
                    }
                }
                state.error != null -> item(key = "trends-error") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = state.error ?: "Не удалось загрузить раздел",
                            color = TextSecondary,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        TextButton(onClick = { viewModel.retryTrendsCategory(selected) }) {
                            Text("Повторить")
                        }
                    }
                }
                else -> {
                    state.sections.forEach { section ->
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
        }
    }
}

/** Кнопка-чип категории коллекции. */
@Composable
internal fun TrendChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .then(
                if (selected) {
                    Modifier.background(MaterialTheme.colorScheme.primary)
                } else {
                    Modifier.glassSurface(shape = shape)
                },
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** Добавляет в LazyColumn секцию коллекции (заголовок + карточки/треки). */
@UnstableApi
internal fun LazyListScope.landingSection(
    section: LandingSection,
    viewModel: PlayerViewModel,
    currentId: String?,
    liked: Set<String>,
    downloadedIds: Set<String>,
    downloadsInProgress: Set<String>,
    downloadProgress: Map<String, Float>,
    showAlbum: Boolean,
    showSpoofIndicator: Boolean,
    onCard: (LandingCard) -> Unit,
) {
    when (section.style) {
        LandingSectionStyle.PLAYLIST -> {
            val playlist = section.playlist
            val tracks = section.tracks
            item(key = "sec-${section.id}-head") {
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    if (section.title.isNotBlank()) {
                        LandingSectionTitle(section.title)
                    }
                    LandingPlaylistHeader(
                        section = section,
                        onPlay = {
                            val firstSource = if (playlist != null && playlist.kind != 0L) playlist else null
                            viewModel.playLandingTracks(
                                tracks = tracks,
                                startIndex = 0,
                                title = section.title,
                                coverUri = section.coverUri,
                                playlist = firstSource,
                            )
                        },
                        onShuffle = {
                            val firstSource = if (playlist != null && playlist.kind != 0L) playlist else null
                            viewModel.playLandingTracks(
                                tracks = tracks.shuffled(),
                                startIndex = 0,
                                title = section.title,
                                coverUri = section.coverUri,
                                playlist = firstSource,
                            )
                        },
                    )
                }
            }
            itemsIndexed(
                items = tracks,
                key = { index, track -> "sec-${section.id}-tr-$index:${track.id}" },
            ) { index, track ->
                Box(modifier = Modifier.padding(horizontal = 8.dp)) {
                    TrendTrackRow(
                        track = track,
                        index = index,
                        allTracks = tracks,
                        section = section,
                        viewModel = viewModel,
                        currentId = currentId,
                        liked = liked,
                        downloadedIds = downloadedIds,
                        downloadsInProgress = downloadsInProgress,
                        downloadProgress = downloadProgress,
                        showAlbum = showAlbum,
                        showSpoofIndicator = showSpoofIndicator,
                    )
                }
            }
        }
        LandingSectionStyle.TRACKS -> {
            item(key = "sec-${section.id}-head") {
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    if (section.title.isNotBlank()) LandingSectionTitle(section.title)
                }
            }
            itemsIndexed(
                items = section.tracks,
                key = { index, track -> "sec-${section.id}-tr-$index:${track.id}" },
            ) { index, track ->
                Box(modifier = Modifier.padding(horizontal = 8.dp)) {
                    TrendTrackRow(
                        track = track,
                        index = index,
                        allTracks = section.tracks,
                        section = section,
                        viewModel = viewModel,
                        currentId = currentId,
                        liked = liked,
                        downloadedIds = downloadedIds,
                        downloadsInProgress = downloadsInProgress,
                        downloadProgress = downloadProgress,
                        showAlbum = showAlbum,
                        showSpoofIndicator = showSpoofIndicator,
                    )
                }
            }
        }
        LandingSectionStyle.IN_STYLE -> {
            section.groups.forEach { group ->
                item(key = "sec-${section.id}-g-${group.artist.id}") {
                    InStyleGroupView(
                        group = group,
                        onArtist = { artist -> viewModel.openArtist(artist.id, artist.name) },
                        onCard = onCard,
                    )
                }
            }
        }
        LandingSectionStyle.GRID -> {
            item(key = "sec-${section.id}-head") {
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    if (section.title.isNotBlank()) LandingSectionTitle(section.title)
                }
            }
            items(
                items = section.cards.chunked(2),
                key = { row -> "sec-${section.id}-row-${row.firstOrNull()?.id ?: row.hashCode()}" },
            ) { rowCards ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    rowCards.forEach { card ->
                        LandingGridCard(card = card, onClick = { onCard(card) }, modifier = Modifier.weight(1f))
                    }
                    if (rowCards.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        LandingSectionStyle.CARDS -> {
            if (section.cards.isNotEmpty()) {
                item(key = "sec-${section.id}-cards") {
                    Column {
                        if (section.title.isNotBlank()) {
                            Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                                LandingSectionTitle(section.title)
                            }
                        }
                        LazyRow(
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(
                                items = section.cards,
                                key = { card -> "${card.kind}:${card.id}" },
                            ) { card ->
                                LandingCardView(card = card, onClick = { onCard(card) })
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
        }
    }
}

@Composable
internal fun LandingSectionTitle(title: String) {
    Spacer(Modifier.height(14.dp))
    Text(
        text = title,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    Spacer(Modifier.height(8.dp))
}

/** Строка трека в секции коллекции (премьера, чарт). */
@UnstableApi
@Composable
private fun TrendTrackRow(
    track: Track,
    index: Int,
    allTracks: List<Track>,
    section: LandingSection,
    viewModel: PlayerViewModel,
    currentId: String?,
    liked: Set<String>,
    downloadedIds: Set<String>,
    downloadsInProgress: Set<String>,
    downloadProgress: Map<String, Float>,
    showAlbum: Boolean,
    showSpoofIndicator: Boolean,
) {
    TrackRow(
        track = track,
        playing = track.id == currentId,
        downloaded = track.id in downloadedIds,
        isSpoofed = viewModel.hasPlayerReplacement(track.id),
        showSpoofIndicator = showSpoofIndicator,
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
                val playlist = section.playlist?.takeIf { it.kind != 0L }
                viewModel.playLandingTracks(
                    tracks = allTracks,
                    startIndex = index,
                    title = section.title,
                    coverUri = section.coverUri,
                    playlist = playlist,
                )
            }
        },
        onDownload = { viewModel.download(track) },
        onDeleteDownload = { viewModel.deleteDownload(track.id) },
        onArtistClick = { viewModel.openArtistForTrack(track, it) },
        onAlbumClick = { viewModel.openAlbumForTrack(track) },
        onLike = { viewModel.toggleLike(track) },
        onPlayOriginal = { viewModel.playTrackOriginal(track) },
    )
}

/** Шапка плейлиста-секции: обложка, название, описание, «Слушать»/«Перемешать». */
@Composable
private fun LandingPlaylistHeader(
    section: LandingSection,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
) {
    val cover = section.coverUri ?: section.tracks.firstNotNullOfOrNull { it.cover }
    Column(modifier = Modifier.padding(top = 6.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TrendCover(
                coverUri = cover,
                title = section.title,
                size = 96.dp,
                corner = 18.dp,
                fallbackIcon = false,
            )
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = section.title.ifBlank { "Плейлист" },
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!section.description.isNullOrBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = section.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (section.tracks.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "${section.tracks.size} треков",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TrendActionButton(
                label = "Слушать",
                icon = Icons.Filled.PlayArrow,
                primary = true,
                onClick = onPlay,
            )
            TrendActionButton(
                label = "Перемешать",
                icon = Icons.Filled.Shuffle,
                primary = false,
                onClick = onShuffle,
            )
        }
    }
}

@Composable
private fun TrendActionButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    primary: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .then(
                if (primary) {
                    Modifier.background(MaterialTheme.colorScheme.primary)
                } else {
                    Modifier.glassSurface(shape = shape)
                },
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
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

/** Группа «В стиле {артист}»: заголовок-артист и лента его альбомов. */
@Composable
internal fun InStyleGroupView(
    group: InStyleGroup,
    onArtist: (Artist) -> Unit,
    onCard: (LandingCard) -> Unit,
) {
    Column(modifier = Modifier.padding(top = 6.dp)) {
        Row(
            modifier = Modifier
                .clickable { onArtist(group.artist) }
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TrendCover(
                coverUri = group.artist.coverUri,
                title = group.artist.name,
                size = 30.dp,
                corner = 15.dp,
                fallbackIcon = false,
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = "В стиле ${group.artist.name}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        LazyRow(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(items = group.albums, key = { it.id }) { card ->
                LandingCardView(card = card, onClick = { onCard(card) })
            }
        }
    }
}

/** Вертикальная карточка альбома/плейлиста/артиста для горизонтальной ленты. */
@Composable
internal fun LandingCardView(
    card: LandingCard,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .width(140.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(bottom = 6.dp),
    ) {
        TrendCover(
            coverUri = card.coverUri,
            title = card.title,
            size = 140.dp,
            corner = if (card.kind == LandingCardKind.ARTIST) 70.dp else 14.dp,
            fallbackIcon = false,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = card.title.ifBlank { "Без названия" },
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (card.subtitle.isNotBlank()) {
            Text(
                text = card.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Горизонтальная карточка для сетки «Новые релизы». */
@Composable
internal fun LandingGridCard(
    card: LandingCard,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(bottom = 6.dp),
    ) {
        TrendCover(
            coverUri = card.coverUri,
            title = card.title,
            size = 0.dp,
            corner = 14.dp,
            fallbackIcon = false,
            fillWidth = true,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = card.title.ifBlank { "Без названия" },
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (card.subtitle.isNotBlank()) {
            Text(
                text = card.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Обложка карточки коллекции с запасным градиентом и буквой. */
@Composable
internal fun TrendCover(
    coverUri: String?,
    title: String,
    size: androidx.compose.ui.unit.Dp,
    corner: androidx.compose.ui.unit.Dp,
    fallbackIcon: Boolean = true,
    fillWidth: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(corner)
    val boxModifier = if (fillWidth) {
        Modifier.fillMaxWidth().aspectRatio(1f)
    } else {
        Modifier.size(size)
    }
    val url = com.ymusicfree.data.YandexApi.coverUrl(coverUri, 400)
    val clickModifier = if (onClick != null) Modifier.clip(shape).clickable(onClick = onClick) else Modifier
    if (url == null) {
        Box(
            modifier = boxModifier
                .clip(shape)
                .background(Brush.linearGradient(listOf(Color(0xFF2A2A2A), Color(0xFF121212))))
                .then(clickModifier),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = title.take(1).uppercase().ifBlank { "♪" },
                style = if (size < 50.dp) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleLarge,
                color = Color.White.copy(alpha = 0.85f),
            )
        }
        return
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    coil.compose.AsyncImage(
        model = coil.request.ImageRequest.Builder(context)
            .data(url)
            .crossfade(true)
            .build(),
        contentDescription = title,
        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
        modifier = boxModifier
            .clip(shape)
            .then(clickModifier),
    )
}
