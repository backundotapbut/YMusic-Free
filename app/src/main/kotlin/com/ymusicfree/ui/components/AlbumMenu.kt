package com.ymusicfree.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ymusicfree.data.model.Album
import com.ymusicfree.ui.PlayerViewModel

/** Меню «три точки» для альбома (по аналогии с меню плейлиста и трека). */
@Composable
fun AlbumMenuOverlay(
    album: Album?,
    onDismiss: () -> Unit,
    viewModel: PlayerViewModel,
) {
    if (album == null) return
    val shown = album
    val likedAlbumIds by viewModel.likedAlbumIds.collectAsStateWithLifecycle()
    val isLiked = shown.id in likedAlbumIds
    AppMenuOverlay(
        expanded = true,
        onDismiss = onDismiss,
        bottomPadding = appMenuBottomPadding(),
    ) {
        MenuAction(
            icon = Icons.Filled.PlayArrow,
            label = "Играть",
            tint = MaterialTheme.colorScheme.primary,
            onClick = {
                onDismiss()
                viewModel.playAlbumFromMenu(shown, shuffled = false)
            },
        )
        MenuAction(
            icon = Icons.Filled.Shuffle,
            label = "Перемешать",
            onClick = {
                onDismiss()
                viewModel.playAlbumFromMenu(shown, shuffled = true)
            },
        )
        MenuAction(
            icon = if (isLiked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
            label = if (isLiked) "Убрать лайк" else "Лайкнуть альбом",
            tint = if (isLiked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            onClick = {
                onDismiss()
                viewModel.toggleAlbumLike(shown)
            },
        )
        MenuAction(
            icon = Icons.Filled.PlayArrow,
            label = "Играть следующим",
            onClick = {
                onDismiss()
                viewModel.playAlbumNext(shown)
            },
        )
        MenuAction(
            icon = Icons.AutoMirrored.Filled.QueueMusic,
            label = "В конец очереди",
            onClick = {
                onDismiss()
                viewModel.addAlbumToQueue(shown)
            },
        )
        MenuDivider()
        MenuAction(
            icon = Icons.Filled.Download,
            label = "Скачать",
            onClick = {
                onDismiss()
                viewModel.downloadAlbum(shown)
            },
        )
        MenuAction(
            icon = Icons.Filled.Share,
            label = "Поделиться",
            onClick = {
                onDismiss()
                viewModel.shareAlbum(shown)
            },
        )
        MenuAction(
            icon = Icons.Filled.Link,
            label = "Скопировать ссылку",
            onClick = {
                onDismiss()
                viewModel.copyAlbumLink(shown)
            },
        )
        MenuDivider()
        MenuAction(
            icon = Icons.Filled.Album,
            label = "Открыть альбом",
            onClick = {
                onDismiss()
                viewModel.openAlbum(shown.id, shown.title)
            },
        )
        shown.artists.filter { it.id > 0 && it.name.isNotBlank() }.forEach { artist ->
            MenuAction(
                icon = Icons.Filled.Person,
                label = "Исполнитель: ${artist.name}",
                onClick = {
                    onDismiss()
                    viewModel.openArtist(artist.id, artist.name)
                },
            )
        }
    }
}

/** Маленькая кнопка «⋮» поверх обложки альбома. */
@Composable
fun AlbumMoreButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(onClick = onClick)
            .consumeClicks(),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.MoreVert,
            contentDescription = "Ещё",
            tint = Color.White,
            modifier = Modifier.size(18.dp),
        )
    }
}
