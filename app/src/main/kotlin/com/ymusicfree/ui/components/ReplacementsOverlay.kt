package com.ymusicfree.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ymusicfree.data.model.Track
import com.ymusicfree.ui.LocalReplacementEntry

/**
 * Единый центр подмен.
 *
 * Здесь собраны все действия над локальными заменами: название, обложка,
 * аудио, приоритет, сброс, а также импорт/экспорт конфига. Открывается из
 * контекстного меню трека и из настроек.
 */
@Composable
fun ReplacementsOverlay(
    focused: LocalReplacementEntry?,
    focusedTrack: Track?,
    entries: List<LocalReplacementEntry>,
    bottomPadding: Dp = 0.dp,
    onDismiss: () -> Unit,
    /** Назад в контекстное меню трека, если центр подмен открыт из него. */
    onBack: (() -> Unit)? = null,
    onSelect: (Track) -> Unit,
    onReplaceAudio: (Track) -> Unit,
    onReplaceCover: (Track) -> Unit,
    onSaveTitle: (Track, String) -> Unit,
    onClearTitle: (Track) -> Unit,
    onClearCover: (Track) -> Unit,
    onRemoveAll: (Track) -> Unit,
    onTogglePriority: (Track) -> Unit,
    onImportConfig: () -> Unit,
    onExportConfig: (includeAudio: Boolean) -> Unit,
) {
    val activeTrack = focused?.track ?: focusedTrack
    var editingTrack by remember { mutableStateOf<Track?>(null) }
    var titleDraft by remember { mutableStateOf("") }
    var includeAudio by remember { mutableStateOf(false) }

    OverlayScrim(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 8.dp)
                .padding(bottom = bottomPadding)
                .navigationBarsPadding()
                .statusBarsPadding()
                .glassSurface(strength = 2.2f)
                .consumeClicks(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 8.dp, top = 10.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Filled.Tune,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Подмены",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = if (entries.isEmpty()) {
                            "пока нет локальных замен"
                        } else {
                            "${entries.size} треков с заменами"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                    )
                }
                if (onBack != null) {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Назад в меню",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                } else {
                    IconButton(onClick = onDismiss) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "Закрыть",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            MenuDivider()

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp),
            ) {
                if (activeTrack != null) {
                    ActiveTrackCard(
                        track = activeTrack,
                        entry = focused,
                        onReplaceAudio = { onReplaceAudio(activeTrack) },
                        onReplaceCover = { onReplaceCover(activeTrack) },
                        onEditTitle = {
                            editingTrack = activeTrack
                            titleDraft = activeTrack.title
                        },
                        onClearTitle = { onClearTitle(activeTrack) },
                        onClearCover = { onClearCover(activeTrack) },
                        onRemoveAll = { onRemoveAll(activeTrack) },
                        onTogglePriority = { onTogglePriority(activeTrack) },
                    )
                    Spacer(Modifier.height(16.dp))
                }

                Text(
                    text = "Все подмены",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                )
                if (entries.isEmpty()) {
                    Text(
                        text = "Здесь появятся треки, у которых заменено название, обложка или аудио.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
                    )
                } else {
                    entries.forEach { entry ->
                        ReplacementRow(
                            entry = entry,
                            selected = activeTrack?.id == entry.track.id,
                            onClick = { onSelect(entry.track) },
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))
                MenuDivider()
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = includeAudio,
                        onCheckedChange = { includeAudio = it },
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "С аудиофайлами",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = if (includeAudio) {
                                "Полный бэкап: файл на сотни МБ, сохранение займёт несколько минут"
                            } else {
                                "Быстро: список треков, названия, обложки и правила"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onImportConfig,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Импорт")
                    }
                    OutlinedButton(
                        onClick = { onExportConfig(includeAudio) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Экспорт")
                    }
                }
                Text(
                    text = "Импорт: выберите папку с fckcensor-config.json — приложение найдёт файл само. " +
                        "Экспорт сохраняет файл в выбранную папку и перезаписывает старый. " +
                        "Без аудио — килобайты, с аудио — полный бэкап.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                )
                Spacer(Modifier.height(8.dp))
            }
        }
    }

    val edit = editingTrack
    if (edit != null) {
        AlertDialog(
            onDismissRequest = { editingTrack = null },
            title = { Text("Название трека") },
            text = {
                Column {
                    Text(
                        text = edit.artistNames.ifBlank { edit.title },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = titleDraft,
                        onValueChange = { titleDraft = it },
                        singleLine = true,
                        label = { Text("Новое название") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    focused?.originalTitle?.let { original ->
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "Исходное: $original",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = titleDraft.isNotBlank(),
                    onClick = {
                        onSaveTitle(edit, titleDraft)
                        editingTrack = null
                    },
                ) { Text("Сохранить") }
            },
            dismissButton = {
                TextButton(onClick = { editingTrack = null }) { Text("Отмена") }
            },
        )
    }
}

@Composable
private fun ActiveTrackCard(
    track: Track,
    entry: LocalReplacementEntry?,
    onReplaceAudio: () -> Unit,
    onReplaceCover: () -> Unit,
    onEditTitle: () -> Unit,
    onClearTitle: () -> Unit,
    onClearCover: () -> Unit,
    onRemoveAll: () -> Unit,
    onTogglePriority: () -> Unit,
) {
    val hasAudio = entry?.hasAudio == true
    val hasTitle = entry?.hasTitle == true
    val hasCover = entry?.hasCover == true
    val hasException = entry?.hasException == true
    val hasAny = hasAudio || hasTitle || hasCover || hasException

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))
            .padding(vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoverArt(track = track, boxSize = 64.dp, corner = 14.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = track.artistNames,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val badges = buildList {
                    if (hasAudio) add("аудио")
                    if (hasTitle) add("название")
                    if (hasCover) add("обложка")
                    if (hasException) add("исключение")
                    if (entry?.unknown == true) add("id ${track.id}")
                }
                if (badges.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = badges.joinToString(" · "),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        if (hasTitle && entry?.originalTitle != null) {
            Text(
                text = "Было: ${entry.originalTitle}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
            )
        }

        Spacer(Modifier.height(6.dp))
        MenuDivider()
        MenuAction(
            icon = Icons.Filled.Edit,
            label = "Заменить название",
            tint = MaterialTheme.colorScheme.primary,
            onClick = onEditTitle,
        )
        MenuAction(
            icon = Icons.Filled.Image,
            label = "Заменить обложку из файла",
            onClick = onReplaceCover,
        )
        MenuAction(
            icon = Icons.Filled.MusicNote,
            label = "Заменить аудио из файла",
            tint = if (!track.available) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            onClick = onReplaceAudio,
        )
        if (hasTitle) {
            MenuAction(
                icon = Icons.Filled.Restore,
                label = "Вернуть исходное название",
                onClick = onClearTitle,
            )
        }
        if (hasCover) {
            MenuAction(
                icon = Icons.Filled.Restore,
                label = "Вернуть исходную обложку",
                onClick = onClearCover,
            )
        }
        if (hasAudio) {
            MenuAction(
                icon = Icons.Filled.Tune,
                label = "Приоритет: ${if (entry?.remotePriority == true) "интернет" else "локальный файл"}",
                onClick = onTogglePriority,
            )
        }
        if (hasAny) {
            MenuAction(
                icon = Icons.Filled.Delete,
                label = "Удалить все подмены",
                tint = MaterialTheme.colorScheme.error,
                onClick = onRemoveAll,
            )
        }
    }
}

@Composable
private fun ReplacementRow(
    entry: LocalReplacementEntry,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val badges = buildList {
        if (entry.hasAudio) add("аудио")
        if (entry.hasTitle) add("название")
        if (entry.hasCover) add("обложка")
        if (entry.hasException) add("исключение")
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverArt(track = entry.track, boxSize = 44.dp, corner = 10.dp)
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.track.title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = entry.track.artistNames.ifBlank { "id ${entry.track.id}" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (badges.isNotEmpty()) {
                Text(
                    text = badges.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.9f),
                )
            }
        }
        Icon(
            imageVector = Icons.Filled.Tune,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f),
            modifier = Modifier.size(18.dp),
        )
    }
}
