package com.ymusicfree.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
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
import com.ymusicfree.ui.components.LocalBottomBarInset
import com.ymusicfree.ui.components.glassSurface
import com.ymusicfree.ui.theme.TextSecondary
import kotlin.math.roundToInt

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

    val desktopRulesPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val text = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
        }.getOrNull()
        if (text != null) viewModel.importDesktopRules(text)
    }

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

    val bottomBarInset = LocalBottomBarInset.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp + bottomBarInset),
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

        SettingsSection(
            title = "Аккаунт",
            id = "account",
            collapsedSections = settings.collapsedSettingsSections,
            onToggle = viewModel::toggleSettingsSection,
        ) {
            if (auth.hasToken) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = auth.accountName?.let { "Вы вошли как $it" } ?: "Вы вошли",
                        modifier = Modifier.weight(1f),
                    )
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
                        "Вход не выполнен. Для доступа к плейлистам, лайкам и скачиванию нужно войти в аккаунт Яндекса.",
                        color = TextSecondary,
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = { viewModel.startLogin() }) {
                        Text("Войти в аккаунт")
                    }
                }
            }
        }

        SettingsSection(
            title = "Оформление",
            id = "look",
            collapsedSections = settings.collapsedSettingsSections,
            onToggle = viewModel::toggleSettingsSection,
        ) {
            SwitchRow(
                title = "Liquid glass",
                subtitle = "Прозрачные панели с размытием фона на главном экране и в плеере",
                checked = settings.themeGlass,
                onChange = viewModel::setThemeGlass,
            )
            SwitchRow(
                title = "Светлая тема",
                subtitle = "Переключить оформление с тёмного на светлое и обратно",
                checked = settings.themeLight,
                onChange = viewModel::setThemeLight,
            )
            SliderRow(
                title = "Прозрачность стекла",
                valueText = "${settings.glassAlpha}%",
                value = settings.glassAlpha.toFloat(),
                range = 2f..35f,
                steps = 32,
                defaultValue = 10f,
                onChange = { viewModel.setGlassAlpha(it.roundToInt()) },
                onReset = { viewModel.setGlassAlpha(10) },
            )
            SliderRow(
                title = "Закругление углов",
                valueText = "${settings.cornerRadius} dp",
                value = settings.cornerRadius.toFloat(),
                range = 4f..32f,
                steps = 27,
                defaultValue = 18f,
                onChange = { viewModel.setCornerRadius(it.roundToInt()) },
                onReset = { viewModel.setCornerRadius(18) },
            )
            SwitchRow(
                title = "Снижение движения",
                subtitle = "Отключает анимации переходов и плавное появление элементов",
                checked = settings.reduceMotion,
                onChange = viewModel::setReduceMotion,
            )
            SwitchRow(
                title = "Экран всегда включён",
                subtitle = "Экран не гаснет во время воспроизведения",
                checked = settings.keepScreenOn,
                onChange = viewModel::setKeepScreenOn,
            )
            SwitchRow(
                title = "Названия альбомов в списках",
                subtitle = "Показывать альбом рядом с исполнителем в строках треков (по умолчанию скрыто)",
                checked = settings.showAlbumNames,
                onChange = viewModel::setShowAlbumNames,
            )
            OptionRow(
                title = "Фон плеера без аппаратного размытия",
                options = listOf(
                    "color" to "Только цвет",
                    "cover" to "Цвет + размытая обложка",
                ),
                selected = settings.fullscreenBgFallback,
                onSelect = viewModel::setFullscreenBgFallback,
            )
        }

        SettingsSection(
            title = "Волна",
            id = "wave",
            collapsedSections = settings.collapsedSettingsSections,
            onToggle = viewModel::toggleSettingsSection,
        ) {
            SwitchRow(
                title = "Волна звука",
                subtitle = "Визуализация амплитуды трека в мини-плеере и полном экране",
                checked = settings.waveEnabled,
                onChange = viewModel::setWaveEnabled,
            )
            OptionRow(
                title = "Стиль волны",
                options = listOf(
                    WaveStyle.BARS to "Столбцы",
                    WaveStyle.LINE to "Линия",
                    WaveStyle.BOTH to "Оба",
                ),
                selected = settings.waveStyle,
                onSelect = viewModel::setWaveStyle,
            )
            OptionRow(
                title = "Источник цвета",
                options = listOf(
                    "cover" to "Из обложки трека",
                    "accent" to "Акцентный цвет темы",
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
                defaultValue = 100f,
                onChange = { viewModel.setWaveSensitivity(it.toInt()) },
                onReset = { viewModel.setWaveSensitivity(100) },
            )
            SliderRow(
                title = "Энергия",
                valueText = "${(settings.waveEnergy * 100).toInt()}%",
                value = settings.waveEnergy * 100f,
                range = 0f..200f,
                steps = 20,
                defaultValue = 100f,
                onChange = { viewModel.setWaveEnergy(it.toInt()) },
                onReset = { viewModel.setWaveEnergy(100) },
            )
            OptionRow(
                title = "Настроение станции",
                options = listOf(
                    "active" to "Активное",
                    "fun" to "Весёлое",
                    "calm" to "Спокойное",
                    "sad" to "Грустное",
                    "all" to "Все",
                ),
                selected = settings.waveMood,
                onSelect = viewModel::setWaveMood,
            )
            OptionRow(
                title = "Язык текстов станции",
                options = listOf(
                    "any" to "Любой",
                    "russian" to "Русский",
                    "not-russian" to "Не русский",
                    "without-words" to "Без слов",
                ),
                selected = settings.waveLanguage,
                onSelect = viewModel::setWaveLanguage,
            )
            Text(
                "Радиостанция: ${settings.station}",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
            )
        }

        SettingsSection(
            title = "Анимация волны",
            id = "wave_animation",
            collapsedSections = settings.collapsedSettingsSections,
            onToggle = viewModel::toggleSettingsSection,
        ) {
            OptionRow(
                title = "Режим окрашивания",
                options = listOf(
                    "multi" to "Палитра обложки",
                    "single" to "Один цвет",
                    "rainbow" to "Радуга",
                ),
                selected = settings.waveColorMode,
                onSelect = viewModel::setWaveColorMode,
            )
            SliderRow(
                title = "Яркость цвета",
                valueText = "${settings.waveColorBrightness}%",
                value = settings.waveColorBrightness.toFloat(),
                range = 0f..200f,
                steps = 39,
                defaultValue = 100f,
                onChange = { viewModel.setWaveColorBrightness(it.roundToInt()) },
                onReset = { viewModel.setWaveColorBrightness(100) },
            )
            SliderRow(
                title = "Контраст цвета",
                valueText = "${settings.waveColorContrast}%",
                value = settings.waveColorContrast.toFloat(),
                range = 50f..200f,
                steps = 29,
                defaultValue = 100f,
                onChange = { viewModel.setWaveColorContrast(it.roundToInt()) },
                onReset = { viewModel.setWaveColorContrast(100) },
            )
            SliderRow(
                title = "Насыщенность цвета",
                valueText = "${settings.waveColorSaturation}%",
                value = settings.waveColorSaturation.toFloat(),
                range = 0f..200f,
                steps = 39,
                defaultValue = 100f,
                onChange = { viewModel.setWaveColorSaturation(it.roundToInt()) },
                onReset = { viewModel.setWaveColorSaturation(100) },
            )
            SliderRow(
                title = "Сдвиг оттенка",
                valueText = "${settings.waveColorHueShift}°",
                value = settings.waveColorHueShift.toFloat(),
                range = -180f..180f,
                steps = 71,
                defaultValue = 0f,
                onChange = { viewModel.setWaveColorHueShift(it.roundToInt()) },
                onReset = { viewModel.setWaveColorHueShift(0) },
            )
            SliderRow(
                title = "Порог насыщенности обложки",
                valueText = "${settings.waveColorMinSaturation}%",
                value = settings.waveColorMinSaturation.toFloat(),
                range = 0f..100f,
                steps = 19,
                defaultValue = 5f,
                onChange = { viewModel.setWaveColorMinSaturation(it.roundToInt()) },
                onReset = { viewModel.setWaveColorMinSaturation(5) },
            )
            SliderRow(
                title = "Минимальная светлота обложки",
                valueText = "${settings.waveColorMinLightness}%",
                value = settings.waveColorMinLightness.toFloat(),
                range = 0f..100f,
                steps = 19,
                defaultValue = 3f,
                onChange = { viewModel.setWaveColorMinLightness(it.roundToInt()) },
                onReset = { viewModel.setWaveColorMinLightness(3) },
            )
            SliderRow(
                title = "Максимальная светлота обложки",
                valueText = "${settings.waveColorMaxLightness}%",
                value = settings.waveColorMaxLightness.toFloat(),
                range = 0f..100f,
                steps = 19,
                defaultValue = 98f,
                onChange = { viewModel.setWaveColorMaxLightness(it.roundToInt()) },
                onReset = { viewModel.setWaveColorMaxLightness(98) },
            )
            SliderRow(
                title = "Минимальная светлота цвета волны",
                valueText = "${settings.waveColorLightnessMin}%",
                value = settings.waveColorLightnessMin.toFloat(),
                range = 0f..100f,
                steps = 19,
                defaultValue = 0f,
                onChange = { viewModel.setWaveColorLightnessMin(it.roundToInt()) },
                onReset = { viewModel.setWaveColorLightnessMin(0) },
            )
            SliderRow(
                title = "Максимальная светлота цвета волны",
                valueText = "${settings.waveColorLightnessMax}%",
                value = settings.waveColorLightnessMax.toFloat(),
                range = 0f..100f,
                steps = 19,
                defaultValue = 100f,
                onChange = { viewModel.setWaveColorLightnessMax(it.roundToInt()) },
                onReset = { viewModel.setWaveColorLightnessMax(100) },
            )
            SliderRow(
                title = "Интенсивность отклика",
                valueText = "${settings.waveIntensity}%",
                value = settings.waveIntensity.toFloat(),
                range = 0f..250f,
                steps = 49,
                defaultValue = 130f,
                onChange = { viewModel.setWaveIntensity(it.roundToInt()) },
                onReset = { viewModel.setWaveIntensity(130) },
            )
            SwitchRow(
                title = "Динамическая энергия",
                subtitle = "Автоматически усиливать тихие участки трека",
                checked = settings.waveDynamicEnergy,
                onChange = viewModel::setWaveDynamicEnergy,
            )
            SwitchRow(
                title = "Плавное сглаживание",
                subtitle = "Плавная атака и затухание вместо мгновенной реакции",
                checked = settings.waveSmoothDynamics,
                onChange = viewModel::setWaveSmoothDynamics,
            )
            SliderRow(
                title = "Сила сглаживания",
                valueText = "${settings.waveSmoothing}%",
                value = settings.waveSmoothing.toFloat(),
                range = 0f..90f,
                steps = 17,
                defaultValue = 20f,
                onChange = { viewModel.setWaveSmoothing(it.roundToInt()) },
                onReset = { viewModel.setWaveSmoothing(20) },
            )
            SliderRow(
                title = "Размер волны",
                valueText = "${settings.waveSize.toInt()}%",
                value = settings.waveSize,
                range = 30f..300f,
                steps = 26,
                defaultValue = 100f,
                onChange = { viewModel.setWaveSize(it.roundToInt()) },
                onReset = { viewModel.setWaveSize(100) },
            )
            SliderRow(
                title = "Скорость движения",
                valueText = "${settings.waveMotionSpeed}%",
                value = settings.waveMotionSpeed.toFloat(),
                range = 30f..300f,
                steps = 26,
                defaultValue = 100f,
                onChange = { viewModel.setWaveMotionSpeed(it.roundToInt()) },
                onReset = { viewModel.setWaveMotionSpeed(100) },
            )
            SwitchRow(
                title = "Волна без отступов",
                subtitle = "Фон волны на всю ширину экрана, без боковых полей 16 dp (по умолчанию включено)",
                checked = settings.waveFullBleed,
                onChange = viewModel::setWaveFullBleed,
            )
            SliderRow(
                title = "Частота обновления волны",
                valueText = "${settings.waveFps} к/с",
                value = settings.waveFps.toFloat(),
                range = 15f..60f,
                steps = 8,
                defaultValue = 30f,
                onChange = { viewModel.setWaveFps(it.roundToInt()) },
                onReset = { viewModel.setWaveFps(30) },
            )
            OptionRow(
                title = "Разрешение волны",
                options = listOf(
                    "540" to "540p",
                    "720" to "720p",
                    "1080" to "1080p",
                ),
                selected = settings.waveResolution,
                onSelect = viewModel::setWaveResolution,
            )
        }

        SettingsSection(
            title = "Очередь",
            id = "queue",
            collapsedSections = settings.collapsedSettingsSections,
            onToggle = viewModel::toggleSettingsSection,
        ) {
            OptionRow(
                title = "Действие в конце очереди",
                options = listOf(
                    QueueEndBehaviour.WAVE to "Радиостанция",
                    QueueEndBehaviour.OFFLINE to "Скачанное офлайн",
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
                defaultValue = 10f,
                onChange = { viewModel.setSeekStep(it.toInt()) },
                onReset = { viewModel.setSeekStep(10) },
            )
            SwitchRow(
                title = "Шкала перемотки в мини-плеере",
                subtitle = "Показывать тонкую шкалу прогресса в компактном мини-плеере поверх навигации",
                checked = settings.showMiniProgress,
                onChange = viewModel::setShowMiniProgress,
            )
            SwitchRow(
                title = "Автоплей в конце очереди",
                subtitle = "Автоматически включать радиостанцию или офлайн, когда очередь закончится",
                checked = settings.autoplayOnLaunch,
                onChange = viewModel::setAutoplayOnLaunch,
            )
        }

        SettingsSection(
            title = "Лайки и дизлайки",
            id = "ratings",
            collapsedSections = settings.collapsedSettingsSections,
            onToggle = viewModel::toggleSettingsSection,
        ) {
            SwitchRow(
                title = "Подтверждать действия",
                subtitle = "Спрашивать перед снятием лайка или установкой дизлайка",
                checked = settings.confirmLikeDislike,
                onChange = viewModel::setConfirmLikeDislike,
            )
        }

        SettingsSection(
            title = "Поиск",
            id = "search",
            collapsedSections = settings.collapsedSettingsSections,
            onToggle = viewModel::toggleSettingsSection,
        ) {
            SliderRow(
                title = "Задержка поиска в плейлисте",
                valueText = if (settings.playlistSearchDebounceMs == 0) {
                    "Без задержки"
                } else {
                    "${settings.playlistSearchDebounceMs} мс"
                },
                value = settings.playlistSearchDebounceMs.toFloat(),
                range = 0f..1000f,
                steps = 19,
                defaultValue = 300f,
                onChange = { viewModel.setPlaylistSearchDebounce(it.toInt()) },
                onReset = { viewModel.setPlaylistSearchDebounce(300) },
            )
            Text(
                "Поиск запускается после того, как ввод текста остановится на указанное время",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
            )
            Spacer(Modifier.height(10.dp))
            TextFieldRow(
                title = "Знаки объединения (ИЛИ)",
                value = settings.searchUnionSeparators,
                hint = "Слитно, например: /,|",
                description = "Если в запросе есть такой знак, части запроса объединяются: " +
                    "«a / b» найдёт треки, где есть «a» или «b». По умолчанию «/». " +
                    "Знаки пишутся слитно; буквы, цифры и пробелы не допускаются. " +
                    "Пустая строка — весь запрос всегда пересечение.",
                onValueChange = viewModel::setSearchUnionSeparators,
            )
            TextFieldRow(
                title = "Знаки пересечения (И)",
                value = settings.searchIntersectionSeparators,
                hint = "Слитно, например: ,;+ (можно оставить пустым)",
                description = "Весь запрос по умолчанию — пересечение (И): слова через пробел, " +
                    "запятую, дефис, тире и другие знаки ищутся все вместе, порядок не важен. " +
                    "«автор - трек», «трек - автор» и без знаков находят одно и то же. " +
                    "Здесь можно указать дополнительные знаки-разделители (слитно; " +
                    "буквы и цифры не допускаются).",
                onValueChange = viewModel::setSearchIntersectionSeparators,
            )
        }

        SettingsSection(
            title = "Офлайн",
            id = "offline",
            collapsedSections = settings.collapsedSettingsSections,
            onToggle = viewModel::toggleSettingsSection,
        ) {
            Text(
                "Скачано: ${downloads.size} треков, ${downloadsSize / 1024 / 1024} МБ",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { viewModel.playDownloaded() }) {
                    Text("Воспроизвести скачанное")
                }
                OutlinedButton(onClick = { viewModel.deleteAllDownloads() }) {
                    Text("Удалить всё скачанное")
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Папка для скачиваний: ${folderLabel(settings.downloadPath)}",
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
                title = "Качество скачивания",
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
                title = "Только по Wi-Fi",
                subtitle = "Скачивать только при подключении к Wi-Fi, не использовать мобильный интернет",
                checked = settings.downloadWifiOnly,
                onChange = viewModel::setDownloadWifiOnly,
            )
            OptionRow(
                title = "Поведение офлайн",
                options = listOf(
                    OfflineBehaviour.RANDOM_DOWNLOADED to "Случайное из скачанного",
                    OfflineBehaviour.PAUSE to "Пауза",
                    OfflineBehaviour.ONLY_DOWNLOADED to "Только скачанное",
                ),
                selected = settings.offlineBehaviour,
                onSelect = viewModel::setOfflineBehaviour,
            )
            SwitchRow(
                title = "Предзагрузка треков",
                subtitle = "Загружать заранее несколько следующих треков для плавного переключения",
                checked = settings.preloadEnabled,
                onChange = viewModel::setPreloadEnabled,
            )
            SliderRow(
                title = "Количество на предзагрузку",
                valueText = "${settings.preloadCount}",
                value = settings.preloadCount.toFloat(),
                range = 1f..10f,
                steps = 9,
                defaultValue = 3f,
                onChange = { viewModel.setPreloadCount(it.toInt()) },
                onReset = { viewModel.setPreloadCount(3) },
            )
            SliderRow(
                title = "Максимум одновременных скачиваний",
                valueText = "${settings.maxConcurrentDownloads}",
                value = settings.maxConcurrentDownloads.toFloat(),
                range = 1f..8f,
                steps = 7,
                defaultValue = 3f,
                onChange = { viewModel.setMaxConcurrentDownloads(it.toInt()) },
                onReset = { viewModel.setMaxConcurrentDownloads(3) },
            )
            Spacer(Modifier.height(8.dp))
            SwitchRow(
                title = "Ручной офлайн",
                subtitle = "Показывать только скачанное в офлайн-режиме, скрывать треки из интернета",
                checked = settings.manualOffline,
                onChange = viewModel::setManualOffline,
            )
        }

        SettingsSection(
            title = "Тексты песен",
            id = "lyrics",
            collapsedSections = settings.collapsedSettingsSections,
            onToggle = viewModel::toggleSettingsSection,
        ) {
            SwitchRow(
                title = "Автозагрузка текста",
                subtitle = "Загружать текст при смене трека",
                checked = settings.autoLoadLyrics,
                onChange = viewModel::setAutoLoadLyrics,
            )
            SwitchRow(
                title = "Синхронизированный текст",
                subtitle = "Подсветка активной строки по времени",
                checked = settings.syncLyrics,
                onChange = viewModel::setSyncLyrics,
            )
            OptionRow(
                title = "Источник текста",
                options = listOf(
                    "auto" to "Авто",
                    "lrclib" to "LRCLIB",
                    "musixmatch" to "Musixmatch",
                    "yandex" to "Яндекс",
                    "genius" to "Genius",
                ),
                selected = settings.lyricsSource,
                onSelect = viewModel::setLyricsSource,
            )
            Text(
                "LRCLIB отдаёт пословно-синхронизированный текст (подсветка слов по мере пения), " +
                    "если он есть; Musixmatch приходит через Яндекс.Музыку.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
            )
            SwitchRow(
                title = "Текст в проигрывателе",
                subtitle = "Показывать несколько строчек текста под названием трека в полноэкранном плеере (вне режима лирики)",
                checked = settings.showTrackTextInPlayer,
                onChange = viewModel::setShowTrackTextInPlayer,
            )
            SwitchRow(
                title = "Источник текста",
                subtitle = "Показывать в конце текста сервис, из которого он взят",
                checked = settings.showLyricsSource,
                onChange = viewModel::setShowLyricsSource,
            )
            SliderRow(
                title = "Возврат автопрокрутки после листания",
                valueText = if (settings.lyricsScrollResetMs == 0) {
                    "сразу"
                } else if (settings.lyricsScrollResetMs % 1000 == 0) {
                    "${settings.lyricsScrollResetMs / 1000} с"
                } else {
                    "${settings.lyricsScrollResetMs / 1000.0} с"
                },
                value = settings.lyricsScrollResetMs.toFloat(),
                range = 0f..10000f,
                steps = 19,
                defaultValue = 3000f,
                onChange = { viewModel.setLyricsScrollResetMs(it.roundToInt()) },
                onReset = { viewModel.setLyricsScrollResetMs(3000) },
            )
        }

        SettingsSection(
            title = "Цензура / FckCensor",
            id = "censor",
            collapsedSections = settings.collapsedSettingsSections,
            onToggle = viewModel::toggleSettingsSection,
        ) {
            SwitchRow(
                title = "Обход цензуры",
                subtitle = "Подменять недоступные треки на альтернативные версии",
                checked = settings.censorshipBypassEnabled,
                onChange = viewModel::setCensorBypass,
            )
            SwitchRow(
                title = "Удалённые подмены",
                subtitle = "Онлайн-список подмен из Hazzz895/FckCensorData",
                checked = settings.censorshipRemoteEnabled,
                onChange = viewModel::setCensorRemote,
            )
            SwitchRow(
                title = "Локальные подмены",
                subtitle = "Замена аудио, названия и обложки для конкретных треков",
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
                title = "Индикатор подмены",
                subtitle = "Показывать иконку sync на треках с заменой аудио",
                checked = settings.censorshipShowIndicator,
                onChange = viewModel::setCensorShowIndicator,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(onClick = { viewModel.openReplacements(null) }) {
                    Icon(Icons.Filled.Tune, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Центр подмен")
                }
                OutlinedButton(onClick = { desktopRulesPicker.launch(arrayOf("application/json", "*/*")) }) {
                    Icon(Icons.Filled.FileUpload, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Импорт правил (desktop)")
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
private fun SettingsSection(
    title: String,
    id: String,
    collapsedSections: Set<String>,
    onToggle: (String) -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val expanded = id !in collapsedSections
    // Стрелка плавно поворачивается при сворачивании/разворачивании раздела.
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 0f else 180f,
        animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
        label = "settingsSectionArrow",
    )
    Spacer(Modifier.height(16.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onToggle(id) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = Icons.Filled.ExpandMore,
            contentDescription = if (expanded) "Свернуть раздел" else "Развернуть раздел",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.rotate(arrowRotation),
        )
    }
    // Содержимое раздела раскрывается и сворачивается по высоте с плавным
    // появлением/растворением; сама карточка остаётся в дереве, пока играет
    // анимация сворачивания.
    AnimatedVisibility(
        visible = expanded,
        enter = expandVertically(
            animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
            expandFrom = Alignment.Top,
        ) + fadeIn(animationSpec = tween(durationMillis = 200)),
        exit = shrinkVertically(
            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
            shrinkTowards = Alignment.Top,
        ) + fadeOut(animationSpec = tween(durationMillis = 140)),
    ) {
        Column(modifier = Modifier.padding(top = 6.dp)) {
            SettingsCard(content = content)
        }
    }
    if (!expanded) {
        // Небольшой отступ снизу, чтобы заголовок свёрнутого раздела не
        // прилипал к следующему (раньше его давал Spacer перед карточкой).
        Spacer(Modifier.height(6.dp))
    }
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
            .glassSurface()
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
    defaultValue: Float,
    onChange: (Float) -> Unit,
    onReset: (() -> Unit)? = null,
) {
    // Слайдер живёт локально во время перетаскивания: значение в настройках
    // сохраняется асинхронно, и без локального состояния ползунок дёргался бы
    // и запаздывал при каждом шаге.
    var dragging by remember { mutableStateOf(false) }
    var localValue by remember { mutableStateOf(value) }
    LaunchedEffect(value, dragging) {
        if (!dragging) localValue = value
    }
    Column(modifier = Modifier.padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Text(valueText, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            if (onReset != null && value != defaultValue) {
                TextButton(
                    onClick = onReset,
                    modifier = Modifier.padding(horizontal = 4.dp),
                ) {
                    Text(
                        text = "Сбросить",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        Slider(
            value = localValue.coerceIn(range.start, range.endInclusive),
            onValueChange = {
                dragging = true
                localValue = it
                onChange(it)
            },
            onValueChangeFinished = {
                dragging = false
                onChange(localValue)
            },
            valueRange = range,
            steps = steps,
        )
    }
}

/** Строка настроек с текстовым полем (знаки поискового запроса и т. п.). */
@Composable
private fun TextFieldRow(
    title: String,
    value: String,
    hint: String,
    description: String,
    onValueChange: (String) -> Unit,
) {
    Column(modifier = Modifier.padding(vertical = 6.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        // Во время ввода держим локальный черновик, чтобы поле не «прыгало»
        // из-за асинхронного сохранения в DataStore.
        var draft by remember { mutableStateOf(value) }
        var editing by remember { mutableStateOf(false) }
        LaunchedEffect(value, editing) {
            if (!editing) draft = value
        }
        OutlinedTextField(
            value = draft,
            onValueChange = {
                editing = true
                draft = it
                onValueChange(it)
            },
            singleLine = true,
            placeholder = { Text(hint) },
            modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.32f),
            ),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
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