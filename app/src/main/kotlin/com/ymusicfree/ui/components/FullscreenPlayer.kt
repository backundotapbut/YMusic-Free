package com.ymusicfree.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.ymusicfree.data.model.Track
import com.ymusicfree.lyrics.Lyrics
import com.ymusicfree.ui.PlayerViewModel

/**
 * Полноэкранный плеер: обложка, волна, перемотка, управление, текст и очередь.
 */
@UnstableApi
@Composable
fun FullscreenPlayer(
    viewModel: PlayerViewModel,
    onClose: () -> Unit,
) {
    val track by viewModel.currentTrack.collectAsStateWithLifecycle()
    val isPlaying by viewModel.isPlaying.collectAsStateWithLifecycle()
    val position by viewModel.positionMs.collectAsStateWithLifecycle()
    val duration by viewModel.durationMs.collectAsStateWithLifecycle()
    val queue by viewModel.queue.collectAsStateWithLifecycle()
    val lyrics by viewModel.lyrics.collectAsStateWithLifecycle()
    val liked by viewModel.likedIds.collectAsStateWithLifecycle()
    val offline by viewModel.isOffline.collectAsStateWithLifecycle()
    val shuffle by viewModel.shuffleEnabled.collectAsStateWithLifecycle()
    val source by viewModel.queueSource.collectAsStateWithLifecycle()
    val settings by viewModel.settingsState.collectAsStateWithLifecycle()
    val level by viewModel.audioLevel.collectAsStateWithLifecycle()
    val bands by viewModel.audioBands.collectAsStateWithLifecycle()
    val downloadsInProgress by viewModel.downloadsInProgress.collectAsStateWithLifecycle()
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val downloadedIds by viewModel.downloadedIds.collectAsStateWithLifecycle()
    val loading by viewModel.isLoading.collectAsStateWithLifecycle()
    val lyricsLoading by viewModel.lyricsLoading.collectAsStateWithLifecycle()

    var showQueue by remember { mutableStateOf(false) }
    var showLyricsFull by remember { mutableStateOf(false) }
    val palette = rememberCoverPaletteForTrack(track)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .clickable {
                // Клик по фону сворачивает полноэкранный плеер
                viewModel.closeFullscreen()
            },
    ) {
        BlurredCoverBackground(track = track, modifier = Modifier.fillMaxSize())

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            val currentLyrics = lyrics
            if (showLyricsFull && currentLyrics != null && track != null) {
                LyricsFullScreen(
                    lyrics = currentLyrics,
                    track = track,
                    positionMs = position,
                    onClose = { showLyricsFull = false },
                    onSeekTo = { viewModel.seekTo(it) },
                )
                return@Column
            }

            // Сообщаем серверу, что пользователь открыл текст песни (для рекомендаций).
            val trackId = track?.id
            LaunchedEffect(showLyricsFull, trackId) {
                if (showLyricsFull && trackId != null) {
                    viewModel.sendLyricsOpened(trackId)
                }
            }

            // Верхняя панель
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.Close, contentDescription = "Закрыть", tint = MaterialTheme.colorScheme.onSurface)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = source.title.ifBlank { "Очередь" },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (offline) {
                        Text(
                            "офлайн",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
                IconButton(onClick = { track?.let { viewModel.download(it) } }) {
                    val downloadProg = if (downloadsInProgress.contains(track?.id ?: 0L)) {
                        downloadProgress[track?.id ?: 0L] ?: 0f
                    } else {
                        null
                    }
                    if (downloadProg != null) {
                        CircularProgressIndicator(
                            progress = { downloadProg.coerceIn(0f, 1f) },
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        val isDownloaded = (track?.id ?: 0L) in downloadedIds
                        Icon(
                            imageVector = if (isDownloaded) Icons.Filled.DownloadDone else Icons.Filled.Download,
                            contentDescription = if (isDownloaded) "Скачано" else "Скачать",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                // Кнопка текста всегда видна.
                if (currentLyrics != null) {
                    IconButton(onClick = { showLyricsFull = true }) {
                        Icon(
                            Icons.Filled.Description,
                            contentDescription = "Текст песни",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                } else if (!lyricsLoading) {
                    track?.let {
                        IconButton(onClick = { viewModel.loadLyrics(it) }) {
                            Icon(
                                Icons.Filled.Description,
                                contentDescription = "Поиск текста",
                                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                            )
                        }
                    }
                }
                IconButton(onClick = { showQueue = !showQueue }) {
                    Icon(
                        Icons.AutoMirrored.Filled.QueueMusic,
                        contentDescription = "Очередь",
                        tint = if (showQueue) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                }
                IconButton(onClick = { track?.let { viewModel.openTrackMenu(it) } }) {
                    Icon(
                        Icons.Filled.MoreVert,
                        contentDescription = "Ещё",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            if (showQueue) {
                Text(
                    "Очередь · ${queue.size}",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                QueueList(
                    queue = queue,
                    currentId = track?.id ?: 0L,
                    onSelect = { selected -> viewModel.playTrackFromQueue(selected) },
                    modifier = Modifier.weight(1f),
                )
            } else {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(modifier = Modifier.size(260.dp)) {
                        CoverArt(
                            track = track,
                            boxSize = 260.dp,
                            corner = 26.dp,
                        )
                        // Визуальный отклик на буферизацию/подготовку трека.
                        if (loading) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.45f), RoundedCornerShape(26.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(36.dp),
                                    strokeWidth = 3.dp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                    AudioWave(
                        track = track,
                        playing = isPlaying,
                        height = 84.dp,
                        colors = palette,
                        bands = bands,
                        level = level,
                        style = settings.waveStyle,
                        sensitivity = settings.waveSensitivity,
                        reduceMotion = settings.reduceMotion,
                    )
                    Spacer(Modifier.height(16.dp))
                    // Название и исполнитель — без клика (переход через контекстное меню).
                    Text(
                        text = track?.title ?: "",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = track?.artistNames ?: "",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(12.dp))
                    val activeLine = lyrics?.activeLine(position) ?: -1
                    LyricsBlock(
                        lyrics = lyrics,
                        activeLine = activeLine,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp),
                    )
                }
            }

            // Перемотка
            ProgressSlider(
                positionMs = position,
                durationMs = duration,
                onSeek = { viewModel.seekTo(it) },
                accent = palette.firstOrNull() ?: MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(formatTime(position), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f), style = MaterialTheme.typography.labelMedium)
                Text(formatTime(duration), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f), style = MaterialTheme.typography.labelMedium)
            }

            // Управление
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                IconButton(onClick = viewModel::toggleShuffle) {
                    Icon(
                        Icons.Filled.Shuffle,
                        contentDescription = "Перемешать",
                        tint = if (shuffle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                }
                IconButton(onClick = viewModel::previous) {
                    Icon(Icons.Filled.SkipPrevious, contentDescription = "Назад", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(34.dp))
                }
                IconButton(
                    onClick = viewModel::toggle,
                    modifier = Modifier
                        .size(68.dp)
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(34.dp)),
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (isPlaying) "Пауза" else "Играть",
                        tint = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.size(34.dp),
                    )
                }
                IconButton(onClick = viewModel::next) {
                    Icon(Icons.Filled.SkipNext, contentDescription = "Вперёд", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(34.dp))
                }
                IconButton(onClick = viewModel::toggleLike) {
                    val isLiked = liked.contains(track?.id ?: 0L)
                    Icon(
                        imageVector = if (isLiked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = "Лайк",
                        tint = if (isLiked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

/** Текст песни с подсветкой активной строки и автопрокруткой.
 *
 * `activeLine` передаётся извне, чтобы не пересчитывать его при каждом тике
 * позиции (иначе composable рекомпозируется и сбрасывает состояние скролла).
 */
@Composable
fun LyricsBlock(
    lyrics: Lyrics?,
    activeLine: Int,
    modifier: Modifier = Modifier,
) {
    if (lyrics == null) {
        Text(
            text = "Текст песни не найден",
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            modifier = modifier,
        )
        return
    }
    if (!lyrics.synced || lyrics.lines.isEmpty()) {
        LazyColumn(modifier = modifier) {
            item {
                Text(
                    text = lyrics.plain,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        return
    }
    val listState = rememberLazyListState()
    // Автопрокрутка к активной строке, но только когда она реально изменилась.
    LaunchedEffect(activeLine) {
        if (activeLine in lyrics.lines.indices) {
            listState.scrollToItem(activeLine)
        }
    }
    LazyColumn(
        modifier = modifier,
        state = listState,
    ) {
        itemsIndexed(lyrics.lines) { index, line ->
            Text(
                text = line.text,
                color = if (index == activeLine) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
                style = if (index == activeLine) {
                    MaterialTheme.typography.titleMedium
                } else {
                    MaterialTheme.typography.bodyMedium
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Очередь треков. */
@Composable
fun QueueList(
    queue: List<Track>,
    currentId: Long,
    onSelect: (Track) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier = modifier) {
        items(queue, key = { it.id }) { track ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onSelect(track) }
                    .padding(vertical = 8.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverArt(track = track, boxSize = 44.dp, corner = 10.dp)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        color = if (track.id == currentId) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = track.artistNames,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (track.id == currentId) {
                    Text(
                        "играет",
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

/** mm:ss для позиции и длительности. */
fun formatTime(ms: Long): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%02d:%02d".format(minutes, seconds)
}

/** Текст песни на весь экран: подсветка строки, клик перематывает трек. */
@Composable
fun LyricsFullScreen(
    lyrics: Lyrics,
    track: Track?,
    positionMs: Long,
    onClose: () -> Unit,
    onSeekTo: (Long) -> Unit,
) {
    val active = lyrics.activeLine(positionMs)
    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (track != null) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = track.artistNames,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(24.dp))
            }
            LazyColumn(modifier = Modifier.fillMaxWidth()) {
                itemsIndexed(lyrics.lines) { index, line ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSeekTo(line.timeMs) }
                            .padding(vertical = 6.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = line.text,
                            color = if (index == active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                            style = if (index == active) {
                                MaterialTheme.typography.titleMedium
                            } else {
                                MaterialTheme.typography.bodyMedium
                            },
                            textAlign = TextAlign.Center,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
        IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopStart).padding(8.dp)) {
            Icon(Icons.Filled.Close, contentDescription = "Закрыть текст", tint = MaterialTheme.colorScheme.onSurface)
        }
    }
}

