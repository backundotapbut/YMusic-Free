package com.ymusicfree.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ymusicfree.data.model.Track

/**
 * Мини-плеер поверх навигации.
 *
 * Стеклянная панель, компактный прогресс-слайдер и подпись источника очереди
 * («Моя волна», «Мне нравится», название плейлиста/альбома).
 */
@Composable
fun MiniPlayer(
    track: Track,
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    isLiked: Boolean,
    sourceTitle: String?,
    showProgress: Boolean,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    canPrevious: Boolean,
    onExpand: () -> Unit,
    onLike: () -> Unit,
    onDownload: () -> Unit = {},
    onSeek: (Long) -> Unit = {},
    modifier: Modifier = Modifier,
    downloadsInProgress: Set<String> = emptySet(),
    downloadProgress: Map<String, Float> = emptyMap(),
    isDownloaded: Boolean = false,
    backdrop: GlassBackdropState? = null,
) {
    val panelShape = glassShape()
    Box(
        modifier = modifier
            .fillMaxWidth()
            // Вся зона мини-плеера (включая прозрачные поля по краям)
            // перехватывает нажатия: клик мимо панели раскрывает плеер, а не
            // проваливается в строку трека под ней. Дочерние кнопки и
            // заголовок получают события раньше и работают как обычно.
            // clickable стоит до padding, чтобы покрывать и боковые поля.
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { onExpand() },
            )
            .padding(horizontal = 8.dp),
    ) {
        // Настоящее размытие содержимого под стеклом (Liquid glass).
        GlassBackdrop(
            state = backdrop,
            shape = panelShape,
            modifier = Modifier.matchParentSize(),
            blurRadius = 22.dp,
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .glassSurface(shape = panelShape, strength = 1.4f),
        ) {
        if (showProgress) {
            ProgressSlider(
                positionMs = positionMs,
                durationMs = durationMs,
                onSeek = onSeek,
                height = 16.dp,
                trackThickness = 2.dp,
                showThumb = false,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .clickable { onExpand() }
                    .padding(2.dp),
            ) {
                CoverArt(track = track, boxSize = 44.dp, corner = 12.dp)
            }
            Spacer(Modifier.width(10.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable { onExpand() },
            ) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = track.artistNames.ifBlank { sourceTitle ?: track.title },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(
                onClick = onPrevious,
                modifier = Modifier.size(40.dp),
                enabled = canPrevious,
            ) {
                Icon(
                    Icons.Filled.SkipPrevious,
                    contentDescription = "Предыдущий трек",
                    tint = if (canPrevious) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
                    },
                    modifier = Modifier.size(22.dp),
                )
            }
            IconButton(onClick = onLike, modifier = Modifier.size(40.dp)) {
                Icon(
                    imageVector = if (isLiked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    contentDescription = "Лайк",
                    tint = if (isLiked) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(
                onClick = onDownload,
                modifier = Modifier.size(40.dp),
            ) {
                val downloadProg = if (downloadsInProgress.contains(track.id)) {
                    downloadProgress[track.id] ?: 0f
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
                    Icon(
                        imageVector = if (isDownloaded) Icons.Filled.DownloadDone else Icons.Filled.Download,
                        contentDescription = if (isDownloaded) "Скачано" else "Скачать",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            IconButton(
                onClick = onToggle,
                modifier = Modifier
                    .size(40.dp)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(20.dp)),
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (isPlaying) "Пауза" else "Играть",
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(22.dp),
                )
            }
            IconButton(onClick = onNext, modifier = Modifier.size(40.dp)) {
                Icon(
                    Icons.Filled.SkipNext,
                    contentDescription = "Следующий трек",
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        }
    }
}
