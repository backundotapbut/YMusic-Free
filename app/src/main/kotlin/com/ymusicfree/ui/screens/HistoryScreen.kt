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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.ymusicfree.data.model.HistoryDay
import com.ymusicfree.data.model.HistorySession
import com.ymusicfree.data.model.Track
import com.ymusicfree.ui.PlayerViewModel
import com.ymusicfree.ui.components.CoverArt
import com.ymusicfree.ui.components.TrackRow
import com.ymusicfree.ui.components.bottomInsetPadding
import com.ymusicfree.ui.components.coverPreviewClick
import com.ymusicfree.ui.components.glassSurface
import com.ymusicfree.ui.theme.TextSecondary
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * История прослушиваний Яндекс.Музыки: вкладки по дням и сессии с источником
 * (плейлист, волна, поиск или другое). Внутри сессии треки идут в том порядке,
 * в котором играли; сервер не отдаёт время, поэтому «когда» — это дата.
 */
@UnstableApi
@Composable
fun HistoryScreen(viewModel: PlayerViewModel) {
    val state by viewModel.history.collectAsStateWithLifecycle()
    val current by viewModel.currentTrack.collectAsStateWithLifecycle()
    val liked by viewModel.likedIds.collectAsStateWithLifecycle()
    val downloadedIds by viewModel.downloadedIds.collectAsStateWithLifecycle()
    val downloadsInProgress by viewModel.downloadsInProgress.collectAsStateWithLifecycle()
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val settings by viewModel.settingsState.collectAsStateWithLifecycle()

    val listState = rememberLazyListState()
    val day = state.days.firstOrNull { it.date == state.selectedDate }

    LaunchedEffect(state.selectedDate) {
        if (state.selectedDate != null) listState.scrollToItem(0)
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp),
        state = listState,
        contentPadding = bottomInsetPadding(24.dp),
    ) {
        item(key = "history_header") {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = viewModel::closeHistory) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Назад",
                    )
                }
                Text(
                    text = "История",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextSecondary,
                )
                Spacer(Modifier.weight(1f))
                IconButton(onClick = viewModel::refreshHistory) {
                    Icon(
                        Icons.Filled.Refresh,
                        contentDescription = "Обновить историю",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Что играло в Яндекс.Музыке",
                style = MaterialTheme.typography.headlineMedium,
            )
            Spacer(Modifier.height(12.dp))
        }

        if (state.days.isNotEmpty()) {
            item(key = "history_dates") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    state.days.forEach { historyDay ->
                        val selected = historyDay.date == state.selectedDate
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .then(
                                    if (selected) {
                                        Modifier.background(MaterialTheme.colorScheme.primary)
                                    } else {
                                        Modifier.glassSurface()
                                    },
                                )
                                .clickable { viewModel.selectHistoryDate(historyDay.date) }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = historyDateLabel(historyDay.date),
                                style = MaterialTheme.typography.labelLarge,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.surface
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }

        state.error?.let { message ->
            item(key = "history_error") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = viewModel::refreshHistory) { Text("Повторить") }
                }
            }
        }

        if (state.days.isEmpty()) {
            if (state.loading) {
                item(key = "history_loading") {
                    LoadingRow("Загружаем историю…")
                }
            } else {
                item(key = "history_empty") {
                    Text(
                        text = "История пуста или Яндекс её ещё не вернул.",
                        color = TextSecondary,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                }
            }
        } else if (day == null) {
            item(key = "history_no_day") {
                Text(
                    text = "Выберите день выше.",
                    color = TextSecondary,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            }
        } else {
            HistoryDayContent(
                day = day,
                resolving = state.resolvingDate == day.date,
                currentTrackId = current?.id,
                liked = liked,
                downloadedIds = downloadedIds,
                downloadsInProgress = downloadsInProgress,
                downloadProgress = downloadProgress,
                showSpoofIndicator = settings.censorshipShowIndicator,
                showAlbum = settings.showAlbumNames,
                viewModel = viewModel,
            )
        }
    }
}

/** Сессии выбранного дня: заголовок сессии + её треки по порядку. */
@UnstableApi
private fun androidx.compose.foundation.lazy.LazyListScope.HistoryDayContent(
    day: HistoryDay,
    resolving: Boolean,
    currentTrackId: String?,
    liked: Set<String>,
    downloadedIds: Set<String>,
    downloadsInProgress: Set<String>,
    downloadProgress: Map<String, Float>,
    showSpoofIndicator: Boolean,
    showAlbum: Boolean = false,
    viewModel: PlayerViewModel,
) {
    if (day.sessions.isEmpty()) {
        item(key = "history_day_empty") {
            Text(
                text = "За этот день прослушиваний нет.",
                color = TextSecondary,
                modifier = Modifier.padding(vertical = 24.dp),
            )
        }
        return
    }

    day.sessions.forEachIndexed { sessionIndex, session ->
        item(key = "history_session_${day.date}_$sessionIndex") {
            HistorySessionHeader(
                session = session,
                sessionNumber = sessionIndex + 1,
                onPlay = {
                    viewModel.playHistorySession(day.date, sessionIndex)
                },
            )
        }

        if (session.resolvedTracks.isEmpty() && session.needsResolution) {
            item(key = "history_session_loading_${day.date}_$sessionIndex") {
                if (resolving) {
                    LoadingRow("Загружаем треки…")
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Не удалось загрузить треки",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = viewModel::retryHistoryDate) { Text("Повторить") }
                    }
                }
            }
        } else {
            session.tracks.forEachIndexed { trackIndex, ref ->
                val track = ref.track ?: return@forEachIndexed
                item(key = "history_track_${day.date}_${sessionIndex}_${trackIndex}_${track.id}") {
                    TrackRow(
                        track = track,
                        playing = track.id == currentTrackId,
                        downloaded = track.id in downloadedIds,
                        isSpoofed = viewModel.hasPlayerReplacement(track.id),
                        showSpoofIndicator = showSpoofIndicator,
                        showAlbum = showAlbum,
                        downloadProgress = if (track.id in downloadsInProgress) {
                            downloadProgress[track.id] ?: 0f
                        } else {
                            null
                        },
                        isLiked = track.id in liked,
                        onClick = {
                            viewModel.playHistorySession(day.date, sessionIndex, trackIndex)
                        },
                        onDownload = { viewModel.download(track) },
                        onDeleteDownload = { viewModel.deleteDownload(track.id) },
                        onArtistClick = { artist ->
                            viewModel.openArtist(artist.id, artist.name)
                        },
                        onAlbumClick = { viewModel.openAlbumForTrack(track) },
                        onLike = { viewModel.toggleLike(track) },
                        onPlayOriginal = { viewModel.playTrackOriginal(track) },
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        }

        item(key = "history_session_space_${day.date}_$sessionIndex") {
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun HistorySessionHeader(
    session: HistorySession,
    sessionNumber: Int,
    onPlay: () -> Unit,
) {
    val source = when (session.type) {
        "playlist" -> "Плейлист"
        "wave" -> "Волна"
        "search" -> "Поиск"
        else -> "Другое"
    }
    val heading = if (session.title.isNotBlank()) "$source · ${session.title}" else source
    val details = listOfNotNull(
        session.subtitle?.takeIf { it.isNotBlank() && it != session.title },
        "Сессия $sessionNumber",
        tracksLabel(session.tracks.size),
    ).joinToString(" · ")

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .clip(RoundedCornerShape(18.dp))
            .glassSurface()
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (session.coverUri != null) {
            CoverArt(
                track = Track(
                    id = "",
                    title = session.title,
                    coverUri = session.coverUri,
                ),
                boxSize = 44.dp,
                corner = 10.dp,
                onClick = coverPreviewClick(
                    com.ymusicfree.data.YandexApi.coverUrl(session.coverUri, 400),
                    session.title,
                ),
            )
        } else {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = historySourceIcon(session.type),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = heading,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = details,
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (session.resolvedTracks.isNotEmpty()) {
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
                        contentDescription = "Играть сессию",
                        tint = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun LoadingRow(text: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
    }
}

private fun historySourceIcon(type: String): ImageVector = when (type) {
    "playlist" -> Icons.AutoMirrored.Filled.QueueMusic
    "wave" -> Icons.Filled.Waves
    "search" -> Icons.Filled.Search
    else -> Icons.Filled.History
}

private fun historyDateLabel(date: String): String = runCatching {
    val parsed = LocalDate.parse(date)
    val today = LocalDate.now()
    when (parsed) {
        today -> "Сегодня"
        today.minusDays(1) -> "Вчера"
        else -> parsed.format(
            DateTimeFormatter.ofPattern("d MMM", Locale.forLanguageTag("ru")),
        )
    }
}.getOrDefault(date)

private fun tracksLabel(count: Int): String {
    val mod100 = count % 100
    val mod10 = count % 10
    val word = when {
        mod100 in 11..14 -> "треков"
        mod10 == 1 -> "трек"
        mod10 in 2..4 -> "трека"
        else -> "треков"
    }
    return "$count $word"
}
