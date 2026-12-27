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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Link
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.ymusicfree.data.ReplacementPrioritySetting
import com.ymusicfree.data.model.QueueKind
import com.ymusicfree.data.model.QueueSource
import com.ymusicfree.data.model.Track
import com.ymusicfree.ui.DetailRoute
import com.ymusicfree.ui.PlayerViewModel
import com.ymusicfree.ui.components.CoverArt
import com.ymusicfree.ui.components.TrackRow
import com.ymusicfree.ui.components.bottomInsetPadding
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
    val downloadsInProgress by viewModel.downloadsInProgress.collectAsStateWithLifecycle()
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val downloadedIds by viewModel.downloadedIds.collectAsStateWithLifecycle()
    val settings by viewModel.settingsState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var replaceTrackId: String? = null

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

    val sourceKind = when (route) {
        is DetailRoute.Album -> QueueKind.ALBUM
        is DetailRoute.Artist -> QueueKind.ARTIST
    }

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        LazyColumn(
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
                    val artistRoute = route as? DetailRoute.Artist
                    if (artistRoute != null && artistRoute.id > 0L) {
                        IconButton(onClick = { viewModel.shareArtist(artistRoute.id, detail.title) }) {
                            Icon(
                                Icons.Filled.Share,
                                contentDescription = "Поделиться",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        IconButton(onClick = { viewModel.copyArtistLink(artistRoute.id) }) {
                            Icon(
                                Icons.Filled.Link,
                                contentDescription = "Скопировать ссылку",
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

            itemsIndexed(detail.tracks, key = { index, track -> "$index:${track.id}" }) { index, track ->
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
                            val contextKind = if (sourceKind == QueueKind.ALBUM) "album" else "artist"
                            val contextId = when (route) {
                                is DetailRoute.Album -> route.id
                                is DetailRoute.Artist -> route.id
                            }.takeIf { it != 0L }
                            val source = QueueSource(
                                kind = sourceKind,
                                title = detail.title,
                                subtitle = detail.subtitle,
                                coverUri = detail.coverUri,
                                context = contextKind,
                                contextItem = contextId?.toString(),
                                albumId = (route as? DetailRoute.Album)?.id,
                                from = if (sourceKind == QueueKind.ALBUM) {
                                    "desktop-album-album-default"
                                } else {
                                    "desktop-artist-artist-default"
                                },
                            )
                            viewModel.playTracks(detail.tracks, index, source, keepStart = true)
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
        }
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
