package com.ymusicfree.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.ymusicfree.data.OfflineBehaviour
import com.ymusicfree.data.QueueEndBehaviour
import com.ymusicfree.data.ReplacementPrioritySetting
import com.ymusicfree.data.WaveStyle
import com.ymusicfree.ui.PlayerViewModel
import com.ymusicfree.ui.components.CoverArt
import com.ymusicfree.ui.components.glassSurface
import com.ymusicfree.ui.theme.TextSecondary
import java.io.File

/**
 * Настройки: аккаунт, оформление (liquid glass), волна, очередь, офлайн,
 * качество звука, тексты и обход цензуры.
 */
@UnstableApi
@Composable
fun SettingsScreen(viewModel: PlayerViewModel) {
    val settings by viewModel.settingsState.collectAsStateWithLifecycle()
    val auth by viewModel.auth.collectAsStateWithLifecycle()
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    val downloadsSize by viewModel.downloadsSize.collectAsStateWithLifecycle()
    val current by viewModel.currentTrack.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var showCensorDialog by remember { mutableStateOf(false) }

    val configPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val text = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
        }.getOrNull()
        if (text != null) viewModel.importConfig(text)
    }

    // Импорт правил из десктопного fckcensor_rules.json.
    val desktopRulesPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val text = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
        }.getOrNull()
        if (text != null) viewModel.importDesktopRules(text)
    }

    // Экспорт всего конфига подмен в файл, выбранный пользователем.
    val exportPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        viewModel.exportCensorConfig(uri)
    }

    // Выбор папки загрузок через Storage Access Framework.
    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        viewModel.setDownloadPath(uri.toString())
    }

    val audioPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val trackId = current?.id ?: return@rememberLauncherForActivityResult
        val cache = File(context.cacheDir, "import").apply { mkdirs() }
        val target = File(cache, "track_$trackId.mp3")
        val copied = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            target
        }.getOrNull()
        if (copied != null) {
            viewModel.setLocalAudio(
                trackId,
                copied,
                settings.censorshipPriority == ReplacementPrioritySetting.REMOTE,
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp),
    ) {
        Text("Настройки", style = MaterialTheme.typography.displaySmall)
        Spacer(Modifier.height(12.dp))

        error?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(vertical = 6.dp),
            )
        }

        SettingsCard {
            Text("Аккаунт", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            if (auth.hasToken) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Аккаунт подключён", modifier = Modifier.weight(1f))
                    AssistChip(
                        onClick = { viewModel.logout() },
                        label = { Text("Выйти") },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null) },
                    )
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        "Токен не найден.",
                        color = TextSecondary,
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = { viewModel.startLogin() }) {
                        Text("Войти в аккаунт")
                    }
                }
            }
        }

        SectionGap()
        SectionTitle("Оформление")
        SettingsCard {
            SwitchRow(
                title = "Liquid glass",
                subtitle = "полупрозрачные панели и стеклянная навигация",
                checked = settings.themeGlass,
                onChange = viewModel::setThemeGlass,
            )
            SwitchRow(
                title = "Светлая тема",
                subtitle = "белая оформление вместо тёмного",
                checked = settings.themeLight,
                onChange = viewModel::setThemeLight,
            )
            SliderRow(
                title = "Прозрачность стекла",
                valueText = "${settings.glassAlpha}%",
                value = settings.glassAlpha.toFloat(),
                range = 2f..35f,
                steps = 32,
                onChange = { viewModel.setGlassAlpha(it.toInt()) },
            )
            SliderRow(
                title = "Скругление углов",
                valueText = "${settings.cornerRadius} dp",
                value = settings.cornerRadius.toFloat(),
                range = 4f..32f,
                steps = 27,
                onChange = { viewModel.setCornerRadius(it.toInt()) },
            )
            SwitchRow(
                title = "Уменьшить анимацию",
                subtitle = "медленная волна, меньше движения",
                checked = settings.reduceMotion,
                onChange = viewModel::setReduceMotion,
            )
            SwitchRow(
                title = "Не гасить экран",
                subtitle = "пока приложение открыто",
                checked = settings.keepScreenOn,
                onChange = viewModel::setKeepScreenOn,
            )
        }

        SectionGap()
        SectionTitle("Волна")
        SettingsCard {
            SwitchRow(
                title = "Анимация волны",
                subtitle = "реагирует на энергию трека и цвета обложки",
                checked = settings.waveEnabled,
                onChange = viewModel::setWaveEnabled,
            )
            OptionRow(
                title = "Стиль волны",
                options = listOf(
                    WaveStyle.BARS to "Столбики",
                    WaveStyle.LINE to "Линия",
                    WaveStyle.BOTH to "Оба",
                ),
                selected = settings.waveStyle,
                onSelect = viewModel::setWaveStyle,
            )
            OptionRow(
                title = "Цвет волны",
                options = listOf(
                    "cover" to "Обложка",
                    "accent" to "Акцент",
                ),
                selected = settings.waveColorSource,
                onSelect = viewModel::setWaveColorSource,
            )
            SliderRow(
                title = "Чувствительность",
                valueText = "${(settings.waveSensitivity * 100).toInt()}%",
                value = settings.waveSensitivity * 100f,
                range = 40f..200f,
                steps = 15,
                onChange = { viewModel.setWaveSensitivity(it.toInt()) },
            )
            SliderRow(
                title = "Сила энергии",
                valueText = "${(settings.waveEnergy * 100).toInt()}%",
                value = settings.waveEnergy * 100f,
                range = 0f..200f,
                steps = 20,
                onChange = { viewModel.setWaveEnergy(it.toInt()) },
            )
            SliderRow(
                title = "Размер волны",
                valueText = "${settings.waveSize.toInt()}%",
                value = settings.waveSize,
                range = 50f..200f,
                steps = 15,
                onChange = { viewModel.setWaveSize(it.toInt()) },
            )
            OptionRow(
                title = "Настроение",
                options = listOf(
                    "active" to "Бодрое",
                    "fun" to "Весёлое",
                    "calm" to "Спокойное",
                    "sad" to "Грустное",
                    "all" to "Любое",
                ),
                selected = settings.waveMood,
                onSelect = viewModel::setWaveMood,
            )
            OptionRow(
                title = "Характер",
                options = listOf(
                    "favorite" to "Любимое",
                    "discover" to "Незнакомое",
                    "popular" to "Популярное",
                    "default" to "Любое",
                ),
                selected = settings.waveDiversity,
                onSelect = viewModel::setWaveDiversity,
            )
            OptionRow(
                title = "Язык",
                options = listOf(
                    "any" to "Любой",
                    "russian" to "Русский",
                    "not-russian" to "Иностранный",
                    "without-words" to "Без слов",
                ),
                selected = settings.waveLanguage,
                onSelect = viewModel::setWaveLanguage,
            )
            Text(
                "Станция: ${settings.station}",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
            )
        }

        SectionGap()
        SectionTitle("Очередь")
        SettingsCard {
            OptionRow(
                title = "Когда очередь закончилась",
                options = listOf(
                    QueueEndBehaviour.WAVE to "Волна",
                    QueueEndBehaviour.OFFLINE to "Офлайн",
                    QueueEndBehaviour.PAUSE to "Пауза",
                    QueueEndBehaviour.REPEAT to "Повтор",
                ),
                selected = settings.queueEndBehaviour,
                onSelect = viewModel::setQueueEndBehaviour,
            )
            SliderRow(
                title = "Шаг перемотки",
                valueText = "${settings.seekStepSeconds} с",
                value = settings.seekStepSeconds.toFloat(),
                range = 5f..60f,
                steps = 10,
                onChange = { viewModel.setSeekStep(it.toInt()) },
            )
            SwitchRow(
                title = "Прогресс в мини-плеере",
                subtitle = "тонкая полоса перемотки под обложкой",
                checked = settings.showMiniProgress,
                onChange = viewModel::setShowMiniProgress,
            )
            SwitchRow(
                title = "Автозапуск при открытии",
                subtitle = "восстанавливать последнюю очередь и сразу играть",
                checked = settings.autoplayOnLaunch,
                onChange = viewModel::setAutoplayOnLaunch,
            )
        }

        SectionGap()
        SectionTitle("Офлайн и загрузки")
        SettingsCard {
            Text(
                "Скачано: ${downloads.size} треков · ${downloadsSize / 1024 / 1024} МБ",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { viewModel.playDownloaded() }) {
                    Text("Играть скачанные")
                }
                OutlinedButton(onClick = { viewModel.deleteAllDownloads() }) {
                    Text("Удалить все")
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Папка загрузок: ${folderLabel(settings.downloadPath)}",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(onClick = { folderPicker.launch(null) }) {
                    Icon(Icons.Filled.Folder, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Выбрать папку")
                }
                if (settings.downloadPath.isNotBlank()) {
                    TextButton(onClick = { viewModel.setDownloadPath("") }) {
                        Text("Сбросить")
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            OptionRow(
                title = "Качество загрузки",
                options = listOf(
                    "normal" to "Эконом",
                    "high" to "Высокое",
                    "hq" to "HQ",
                    "lossless" to "Lossless",
                ),
                selected = settings.downloadQuality,
                onSelect = viewModel::setDownloadQuality,
            )
            SwitchRow(
                title = "Скачивать только по Wi-Fi",
                subtitle = "экономим мобильный трафик",
                checked = settings.downloadWifiOnly,
                onChange = viewModel::setDownloadWifiOnly,
            )
            OptionRow(
                title = "При потере интернета",
                options = listOf(
                    OfflineBehaviour.RANDOM_DOWNLOADED to "Рандом",
                    OfflineBehaviour.PAUSE to "Пауза",
                    OfflineBehaviour.ONLY_DOWNLOADED to "Только скачанные",
                ),
                selected = settings.offlineBehaviour,
                onSelect = viewModel::setOfflineBehaviour,
            )
            SwitchRow(
                title = "Предзагрузка грядущих треков",
                subtitle = "чтобы обрыв связи не убил воспроизведение",
                checked = settings.preloadEnabled,
                onChange = viewModel::setPreloadEnabled,
            )
            SliderRow(
                title = "Треков в предзагрузке",
                valueText = "${settings.preloadCount}",
                value = settings.preloadCount.toFloat(),
                range = 1f..10f,
                steps = 9,
                onChange = { viewModel.setPreloadCount(it.toInt()) },
            )
            SliderRow(
                title = "Одновременных загрузок",
                valueText = "${settings.maxConcurrentDownloads}",
                value = settings.maxConcurrentDownloads.toFloat(),
                range = 1f..8f,
                steps = 7,
                onChange = { viewModel.setMaxConcurrentDownloads(it.toInt()) },
            )
            Spacer(Modifier.height(8.dp))
            SwitchRow(
                title = "Ручной офлайн-режим",
                subtitle = "при включении автоматика не вернёт онлайн",
                checked = settings.manualOffline,
                onChange = viewModel::setManualOffline,
            )
        }

        SectionGap()
        SectionTitle("Качество звука")
        SettingsCard {
            OptionRow(
                title = "Поток",
                options = listOf(
                    "normal" to "Эконом",
                    "high" to "Высокое",
                    "hq" to "HQ",
                    "lossless" to "Lossless",
                ),
                selected = settings.audioQuality,
                onSelect = viewModel::setAudioQuality,
            )
        }

        SectionGap()
        SectionTitle("Тексты песен")
        SettingsCard {
            SwitchRow(
                title = "Автозагрузка текста",
                subtitle = "при смене трека",
                checked = settings.autoLoadLyrics,
                onChange = viewModel::setAutoLoadLyrics,
            )
            SwitchRow(
                title = "Синхронизированный текст",
                subtitle = "подсветка активной строки",
                checked = settings.syncLyrics,
                onChange = viewModel::setSyncLyrics,
            )
            OptionRow(
                title = "Источник",
                options = listOf(
                    "auto" to "Авто",
                    "yandex" to "Яндекс",
                    "lrclib" to "LRCLIB",
                    "genius" to "Genius",
                ),
                selected = settings.lyricsSource,
                onSelect = viewModel::setLyricsSource,
            )
        }

        SectionGap()
        SectionTitle("Обход цензуры (FckCensor)")
        SettingsCard {
            SwitchRow(
                title = "Включить подмены",
                subtitle = "онлайн и офлайн подмены аудио и метаданных",
                checked = settings.censorshipBypassEnabled,
                onChange = viewModel::setCensorBypass,
            )
            SwitchRow(
                title = "Онлайн-подмены",
                subtitle = "список Hazzz895/FckCensorData",
                checked = settings.censorshipRemoteEnabled,
                onChange = viewModel::setCensorRemote,
            )
            SwitchRow(
                title = "Офлайн-подмены",
                subtitle = "локальные файлы для конкретных треков",
                checked = settings.censorshipLocalEnabled,
                onChange = viewModel::setCensorLocal,
            )
            OptionRow(
                title = "Приоритет подмены",
                options = listOf(
                    ReplacementPrioritySetting.LOCAL to "Локальный файл",
                    ReplacementPrioritySetting.REMOTE to "Интернет",
                ),
                selected = settings.censorshipPriority,
                onSelect = viewModel::setCensorPriority,
            )
            SwitchRow(
                title = "Показывать индикатор подмены",
                subtitle = "иконка sync на треках с заменой аудио",
                checked = settings.censorshipShowIndicator,
                onChange = viewModel::setCensorShowIndicator,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (current != null) {
                    OutlinedButton(onClick = { showCensorDialog = true }) {
                        Text("Подмены текущего трека")
                    }
                }
                OutlinedButton(onClick = { configPicker.launch(arrayOf("application/json", "*/*")) }) {
                    Icon(Icons.Filled.FileUpload, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Импорт конфига")
                }
                OutlinedButton(onClick = { desktopRulesPicker.launch(arrayOf("application/json", "*/*")) }) {
                    Icon(Icons.Filled.FileUpload, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Импорт правил (desktop)")
                }
                OutlinedButton(onClick = { exportPicker.launch("fckcensor-config.json") }) {
                    Icon(Icons.Filled.FileDownload, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Экспорт конфига")
                }
            }
        }

        Spacer(Modifier.height(20.dp))
        Text(
            "YMusicFree · Android · Media3",
            style = MaterialTheme.typography.labelMedium,
            color = TextSecondary,
        )
        Spacer(Modifier.height(24.dp))
    }

    val dialogTrack = current
    if (showCensorDialog && dialogTrack != null) {
        CensorTrackDialog(
            trackId = dialogTrack.id,
            title = dialogTrack.title,
            hasReplacement = viewModel.hasPlayerReplacement(dialogTrack.id),
            hasException = viewModel.hasException(dialogTrack.id),
            remotePriority = viewModel.localReplacementPriority(dialogTrack.id),
            onException = {
                viewModel.setException(dialogTrack.id)
                // Не закрываем диалог — пользователь может продолжить настройку
            },
            onTogglePriority = {
                viewModel.togglePriority(dialogTrack.id)
                // Не закрываем диалог
            },
            onRemove = {
                viewModel.removeReplacement(dialogTrack.id)
                // Не закрываем диалог
            },
            onImport = { audioPicker.launch(arrayOf("audio/*")) },
            onDismiss = { showCensorDialog = false },
            coverTrack = dialogTrack,
        )
    }
}

/** Человекочитаемое имя выбранной папки загрузок. */
private fun folderLabel(path: String): String {
    if (path.isBlank()) return "внутренняя папка приложения"
    return runCatching {
        val uri = Uri.parse(path)
        DocumentsContract.getTreeDocumentId(uri)
            ?.substringAfter(':')
            ?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment
            ?: path
    }.getOrDefault(path)
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.primary,
    )
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun SectionGap() {
    Spacer(Modifier.height(16.dp))
}

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassSurface(shape = RoundedCornerShape(20.dp))
            .padding(14.dp),
        content = content,
    )
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
            )
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SliderRow(
    title: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Text(valueText, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            steps = steps,
        )
    }
}

@Composable
private fun <T> OptionRow(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { (value, label) ->
                FilterChip(
                    selected = value == selected,
                    onClick = { onSelect(value) },
                    label = { Text(label) },
                )
            }
        }
    }
}

@Composable
private fun CensorTrackDialog(
    trackId: Long,
    title: String,
    hasReplacement: Boolean,
    hasException: Boolean,
    remotePriority: Boolean,
    onException: () -> Unit,
    onTogglePriority: () -> Unit,
    onRemove: () -> Unit,
    onImport: () -> Unit,
    onDismiss: () -> Unit,
    coverTrack: com.ymusicfree.data.model.Track,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, maxLines = 2) },
        text = {
            Column(modifier = Modifier.width(280.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CoverArt(track = coverTrack, boxSize = 48.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("id $trackId")
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    "Локальная подмена: ${if (hasReplacement) "есть" else "нет"}\n" +
                        "Приоритет: ${if (remotePriority) "интернет" else "локальный файл"}\n" +
                        "Исключение: ${if (hasException) "да — подмены отключены" else "нет"}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(16.dp))
                Column {
                    TextButton(
                        onClick = { onImport() },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Импорт аудио-файла") }
                    TextButton(
                        onClick = { onTogglePriority() },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Сменить приоритет") }
                    TextButton(
                        onClick = { onException() },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (hasException) "Убрать исключение" else "Сделать исключением") }
                    TextButton(
                        onClick = { onRemove() },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Удалить подмену") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Закрыть") }
        },
    )
}
