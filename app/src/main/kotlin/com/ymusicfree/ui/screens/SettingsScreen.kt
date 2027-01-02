package com.ymusicfree.ui.screens

import com.ymusicfree.ui.theme.LocalReduceMotion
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.ymusicfree.data.OfflineBehaviour
import com.ymusicfree.data.QueueEndBehaviour
import com.ymusicfree.data.ReplacementPrioritySetting
import com.ymusicfree.data.WaveStyle
import com.ymusicfree.data.model.Artist
import com.ymusicfree.data.model.Track
import com.ymusicfree.ui.PlayerViewModel
import com.ymusicfree.ui.WizardState
import com.ymusicfree.ui.YandexSettingsState
import com.ymusicfree.ui.components.CoverArt
import com.ymusicfree.ui.components.LocalBottomBarInset
import com.ymusicfree.ui.components.rememberBluetoothAudioActive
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
    val yandexSettings by viewModel.yandexSettings.collectAsStateWithLifecycle()
    val wizard by viewModel.wizard.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // Настройки Яндекс Музыки подтягиваются при входе в раздел (если есть токен).
    LaunchedEffect(auth.hasToken) {
        if (auth.hasToken) viewModel.loadYandexSettings()
    }

    if (wizard.open) {
        WizardDialog(
            state = wizard,
            onClose = viewModel::closeWizard,
            onSelectGenre = viewModel::selectWizardGenre,
            onBackToGenres = viewModel::wizardBackToGenres,
            onLoadMore = viewModel::loadMoreWizardArtists,
            onLike = viewModel::toggleWizardLiked,
            onUnlike = viewModel::toggleWizardUnliked,
            onFinish = viewModel::finishWizard,
        )
    }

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
    val contentScroll = rememberScrollState()
    var settingsTab by rememberSaveable { mutableStateOf(SettingsTab.GENERAL) }
    LaunchedEffect(settingsTab) { contentScroll.scrollTo(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
            Text("Настройки", style = MaterialTheme.typography.displaySmall)
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SettingsTab.entries.forEach { item ->
                    FilterChip(
                        selected = settingsTab == item,
                        onClick = { settingsTab = item },
                        label = { Text(item.title) },
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(contentScroll)
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp + bottomBarInset),
        ) {
        error?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(vertical = 6.dp),
            )
        }

        if (settingsTab == SettingsTab.GENERAL) {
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
            SwitchRow(
                title = "Компактное окно входа",
                subtitle = "Показывать вход небольшой плашкой внизу вместо полноразмерного окна: когда код уже получен и идёт автоматический вход, она не мешает приложению. Тап по плашке разворачивает полное окно",
                checked = settings.compactLogin,
                onChange = viewModel::setCompactLogin,
            )
        }
        }

        if (settingsTab == SettingsTab.GENERAL) {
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
                defaultValue = 2f,
                onChange = { viewModel.setGlassAlpha(it.roundToInt()) },
                onReset = { viewModel.setGlassAlpha(2) },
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
                title = "Вкладка «Тренды»",
                subtitle = "Показывать вкладку «Тренды» (коллекция: «Для вас», «Тренды», «Новые релизы», «В стиле …», «Премьера», «Настроили для вас») между «Плейлистами» и «Поиском». По умолчанию включена",
                checked = settings.showTrendsTab,
                onChange = viewModel::setShowTrendsTab,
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
        }

        if (settingsTab == SettingsTab.GENERAL) {
        SettingsSection(
            title = "Списки треков",
            id = "track_lists",
            collapsedSections = settings.collapsedSettingsSections,
            onToggle = viewModel::toggleSettingsSection,
        ) {
            SwitchRow(
                title = "Названия альбомов в списках",
                subtitle = "Показывать альбом рядом с исполнителем в строках треков (по умолчанию скрыто)",
                checked = settings.showAlbumNames,
                onChange = viewModel::setShowAlbumNames,
            )
            SwitchRow(
                title = "Показывать состояние кэша",
                subtitle = "Облачко слева от «трёх точек» у треков, которые уже есть в дисковом кэше",
                checked = settings.showCacheState,
                onChange = viewModel::setShowCacheState,
            )
            SwitchRow(
                title = "Показывать значок загрузки",
                subtitle = "Кнопка «Скачать / Скачано» слева от «трёх точек» в строках треков",
                checked = settings.showDownloadIcon,
                onChange = viewModel::setShowDownloadIcon,
            )
        }
        }

        if (settingsTab == SettingsTab.GENERAL) {
        SettingsSection(
            title = "Яндекс Музыка",
            id = "yandex",
            collapsedSections = settings.collapsedSettingsSections,
            onToggle = viewModel::toggleSettingsSection,
        ) {
            YandexMusicSettingsContent(
                hasToken = auth.hasToken,
                state = yandexSettings,
                onRetry = { viewModel.loadYandexSettings(force = true) },
                onAiReduction = viewModel::setYandexAiReduction,
                onChildMode = viewModel::setYandexChildMode,
                onOpenWizard = viewModel::openWizard,
            )
        }
        }

        if (settingsTab == SettingsTab.WAVE) {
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
        }

        if (settingsTab == SettingsTab.WAVE) {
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
                defaultValue = 100f,
                onChange = { viewModel.setWaveIntensity(it.roundToInt()) },
                onReset = { viewModel.setWaveIntensity(100) },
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
                defaultValue = 130f,
                onChange = { viewModel.setWaveMotionSpeed(it.roundToInt()) },
                onReset = { viewModel.setWaveMotionSpeed(130) },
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
                steps = 9,
                defaultValue = 60f,
                onChange = { viewModel.setWaveFps(it.roundToInt()) },
                onReset = { viewModel.setWaveFps(60) },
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
        }

        if (settingsTab == SettingsTab.PLAYER) {
        SettingsSection(
            title = "Очередь и воспроизведение",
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
            SwitchRow(
                title = "Экран всегда включён",
                subtitle = "Экран не гаснет во время воспроизведения",
                checked = settings.keepScreenOn,
                onChange = viewModel::setKeepScreenOn,
            )
            OptionRow(
                title = "Эффект при паузе/продолжении",
                options = listOf(
                    "none" to "Ничего",
                    "fade" to "Затухание громкости",
                    "slowdown" to "Замедление трека",
                    "underwater" to "Как под водой",
                ),
                selected = settings.pauseResumeEffect,
                onSelect = viewModel::setPauseResumeEffect,
            )
        }
        }

        if (settingsTab == SettingsTab.PLAYER) {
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
        }

        if (settingsTab == SettingsTab.LYRICS) {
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
                defaultValue = 500f,
                onChange = { viewModel.setPlaylistSearchDebounce(it.toInt()) },
                onReset = { viewModel.setPlaylistSearchDebounce(500) },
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
        }

        if (settingsTab == SettingsTab.OFFLINE) {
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
        }

        if (settingsTab == SettingsTab.LYRICS) {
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
                    "zvonko" to "Zvonko Digital",
                    "yandex" to "Яндекс",
                    "genius" to "Genius",
                ),
                selected = settings.lyricsSource,
                onSelect = viewModel::setLyricsSource,
            )
            Text(
                "LRCLIB отдаёт пословно-синхронизированный текст (подсветка слов по мере пения), " +
                    "если он есть; Musixmatch и Zvonko Digital приходят через Яндекс.Музыку " +
                    "(по правообладателю текста).",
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
            val bluetoothAudioActive = rememberBluetoothAudioActive()
            val bluetoothDelayActive = settings.lyricsBluetoothDelayMs > 0 &&
                (!settings.lyricsBluetoothAuto || bluetoothAudioActive)
            SwitchRow(
                title = "Задержка только через Bluetooth",
                subtitle = "Применять задержку из слайдера только при выводе звука на Bluetooth-устройство. " +
                    "Если выключено — задержка действует на любом выходе",
                checked = settings.lyricsBluetoothAuto,
                onChange = viewModel::setLyricsBluetoothAuto,
                statusText = if (bluetoothDelayActive) "активно" else "неактивно",
                statusColor = if (bluetoothDelayActive) Color(0xFF4CAF50) else Color(0xFFF44336),
            )
            SliderRow(
                title = "Задержка текста по Bluetooth",
                valueText = if (settings.lyricsBluetoothDelayMs == 0) {
                    "выкл"
                } else {
                    "${settings.lyricsBluetoothDelayMs} мс"
                },
                value = settings.lyricsBluetoothDelayMs.toFloat(),
                range = 0f..2000f,
                steps = 39,
                defaultValue = 150f,
                onChange = { viewModel.setLyricsBluetoothDelayMs(it.roundToInt()) },
                onReset = { viewModel.setLyricsBluetoothDelayMs(150) },
            )
            Text(
                "Компенсирует задержку звука: текст и подсветка строк/слов сдвигаются на выбранное время " +
                    "(шаг 50 мс). При включённом переключателе выше задержка действует только пока активен " +
                    "Bluetooth-выход; если он выключен — задержка применяется всегда.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
            )
        }

        SettingsSection(
            title = "Оформление текста",
            id = "lyrics_appearance",
            collapsedSections = settings.collapsedSettingsSections,
            onToggle = viewModel::toggleSettingsSection,
        ) {
            SwitchRow(
                title = "Размытие строк текста",
                subtitle = "Строки выше и ниже текущей плавно размываются по мере удаления от неё",
                checked = settings.lyricsBlurEnabled,
                onChange = viewModel::setLyricsBlurEnabled,
            )
            if (settings.lyricsBlurEnabled) {
                SliderRow(
                    title = "Сила размытия",
                    valueText = "${settings.lyricsBlurStrength}%",
                    value = settings.lyricsBlurStrength.toFloat(),
                    range = 50f..200f,
                    steps = 14,
                    defaultValue = 100f,
                    onChange = { viewModel.setLyricsBlurStrength(it.roundToInt()) },
                    onReset = { viewModel.setLyricsBlurStrength(100) },
                )
                OptionRow(
                    title = "Тип нарастания размытия",
                    options = listOf(
                        "linear" to "Линейный",
                        "smooth" to "Плавный",
                        "stepped" to "Ступенчатый",
                    ),
                    selected = settings.lyricsBlurCurve,
                    onSelect = viewModel::setLyricsBlurCurve,
                )
                SliderRow(
                    title = "Глубина размытия",
                    valueText = "${settings.lyricsBlurDepth} " + when (settings.lyricsBlurDepth) {
                        1 -> "строка"
                        2, 3, 4 -> "строки"
                        else -> "строк"
                    },
                    value = settings.lyricsBlurDepth.toFloat(),
                    range = 1f..6f,
                    steps = 4,
                    defaultValue = 5f,
                    onChange = { viewModel.setLyricsBlurDepth(it.roundToInt()) },
                    onReset = { viewModel.setLyricsBlurDepth(5) },
                )
            }
        }
        }

        if (settingsTab == SettingsTab.CENSOR) {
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
        }

        Spacer(Modifier.height(20.dp))

        // Версия приложения и разработчик.
        Text(
            text = "Версия ${viewModel.currentVersionCode} (1.3.2)",
            style = MaterialTheme.typography.labelMedium,
            color = TextSecondary,
        )
        Text(
            text = "Разработчик: BackUndoTap",
            style = MaterialTheme.typography.labelMedium,
            color = TextSecondary,
        )
        Spacer(Modifier.height(8.dp))

        // Кнопка проверки обновлений.
        val updateInfoState by viewModel.updateInfo.collectAsStateWithLifecycle(null)
        val updateInfo = updateInfoState
        Button(
            onClick = { viewModel.checkForUpdates() },
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (updateInfo == null) {
                Text("Проверить обновления")
            } else {
                Text("Доступна версия ${updateInfo.versionName}")
            }
        }
        Spacer(Modifier.height(24.dp))
        }
    }

}

/** Вкладки экрана настроек: распределяют разделы по смыслу. */
private enum class SettingsTab(val title: String) {
    GENERAL("Основное"),
    PLAYER("Плеер"),
    WAVE("Волна"),
    LYRICS("Тексты и поиск"),
    OFFLINE("Офлайн"),
    CENSOR("Цензура"),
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
    val reduceMotion = LocalReduceMotion.current
    // Стрелка плавно поворачивается при сворачивании/разворачивании раздела.
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 0f else 180f,
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 260, easing = FastOutSlowInEasing),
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
        enter = if (reduceMotion) {
            fadeIn(tween(0))
        } else {
            expandVertically(
                animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
                expandFrom = Alignment.Top,
            ) + fadeIn(animationSpec = tween(durationMillis = 200))
        },
        exit = if (reduceMotion) {
            fadeOut(tween(0))
        } else {
            shrinkVertically(
                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                shrinkTowards = Alignment.Top,
            ) + fadeOut(animationSpec = tween(durationMillis = 140))
        },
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
    statusText: String? = null,
    statusColor: Color = Color.Unspecified,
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
            if (statusText != null) {
                Text(
                    statusText,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = statusColor,
                )
            }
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
// ── Настройки Яндекс Музыки ────────────────────────────────────────────

/** Содержимое раздела «Яндекс Музыка»: тумблеры аккаунта и вход в мастер предпочтений. */
@Composable
private fun YandexMusicSettingsContent(
    hasToken: Boolean,
    state: YandexSettingsState,
    onRetry: () -> Unit,
    onAiReduction: (Boolean) -> Unit,
    onChildMode: (Boolean) -> Unit,
    onOpenWizard: () -> Unit,
) {
    if (!hasToken) {
        Text(
            text = "Войдите в аккаунт, чтобы менять настройки Яндекс Музыки: «Меньше ИИ», детский режим и предпочтения.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
        )
        return
    }
    val accountSettings = state.settings
    if (accountSettings == null) {
        if (state.loading) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "Загружаем настройки…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = state.error ?: "Настройки не загружены",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onRetry) { Text("Повторить") }
            }
        }
        return
    }
    SwitchRow(
        title = "Меньше ИИ",
        subtitle = "Меньше сгенерированных ИИ треков и рекомендаций в Яндекс Музыке",
        checked = accountSettings.aiContentReductionEnabled,
        onChange = onAiReduction,
    )
    SwitchRow(
        title = "Детский режим",
        subtitle = "Включает детский режим Яндекс Музыки для этого аккаунта",
        checked = accountSettings.childModEnabled,
        onChange = onChildMode,
    )
    Spacer(Modifier.height(4.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onOpenWizard() }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Уточнить предпочтения", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "Выбрать жанр и отметить любимых и нелюбимых исполнителей — рекомендации станут точнее",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
            )
        }
        Icon(
            imageVector = Icons.Filled.Tune,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
    }
    if (state.saving) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Сохраняем…",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
        }
    } else {
        Text(
            text = "Применяется к аккаунту Яндекс Музыки и синхронизируется с другими устройствами",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
        )
    }
}

/**
 * Полноэкранный мастер «Уточнить предпочтения»: выбор жанра, затем разметка
 * исполнителей «нравится» / «не нравится» и отправка в Яндекс.
 */
@Composable
private fun WizardDialog(
    state: WizardState,
    onClose: () -> Unit,
    onSelectGenre: (String) -> Unit,
    onBackToGenres: () -> Unit,
    onLoadMore: () -> Unit,
    onLike: (Long) -> Unit,
    onUnlike: (Long) -> Unit,
    onFinish: () -> Unit,
) {
    Dialog(
        onDismissRequest = { if (!state.finishing) onClose() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .systemBarsPadding()
                .padding(horizontal = 16.dp),
        ) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { if (state.step == 1) onBackToGenres() else onClose() },
                    enabled = !state.finishing,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = if (state.step == 1) "К выбору жанра" else "Закрыть",
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("Уточнить предпочтения", style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = if (state.step == 0) {
                            "Шаг 1 из 2 · выберите жанр"
                        } else {
                            "Шаг 2 из 2 · отметьте исполнителей"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                    )
                }
                IconButton(onClick = onClose, enabled = !state.finishing) {
                    Icon(Icons.Filled.Close, contentDescription = "Закрыть")
                }
            }

            if (state.step == 0) {
                when {
                    state.genresLoading -> Box(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
                    }

                    state.genres.isEmpty() -> Column(modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
                        Text(
                            text = state.error ?: "Жанры не загрузились",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = onClose) { Text("Закрыть") }
                    }

                    else -> LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentPadding = PaddingValues(vertical = 8.dp),
                    ) {
                        items(state.genres, key = { it.id }) { genre ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onSelectGenre(genre.id) }
                                    .padding(horizontal = 4.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = genre.title.ifBlank { genre.id },
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(
                                    imageVector = Icons.Filled.ExpandMore,
                                    contentDescription = null,
                                    tint = TextSecondary,
                                    modifier = Modifier.rotate(-90f),
                                )
                            }
                        }
                    }
                }
            } else {
                val genreTitle = state.genres.firstOrNull { it.id == state.genre }?.title
                    ?: "Микс"
                Text(
                    text = "Жанр: $genreTitle",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
                Text(
                    text = "Лайк — нравится, дизлайк — не нравится. Отмеченные исполнители " +
                        "попадут в рекомендации, остальные можно пропустить.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
                state.error?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
                when {
                    state.artists.isEmpty() && state.artistsLoading -> Box(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
                    }

                    state.artists.isEmpty() -> Spacer(Modifier.weight(1f))

                    else -> LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentPadding = PaddingValues(vertical = 4.dp),
                    ) {
                        items(state.artists, key = { it.id }) { artist ->
                            WizardArtistRow(
                                artist = artist,
                                liked = artist.id in state.liked,
                                unliked = artist.id in state.unliked,
                                enabled = !state.finishing,
                                onLike = { onLike(artist.id) },
                                onUnlike = { onUnlike(artist.id) },
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onLoadMore,
                        enabled = !state.artistsLoading && !state.finishing,
                        modifier = Modifier.weight(1f),
                    ) {
                        if (state.artistsLoading) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Text("Показать ещё")
                        }
                    }
                    Button(
                        onClick = onFinish,
                        enabled = !state.finishing && !state.artistsLoading,
                        modifier = Modifier.weight(1f),
                    ) {
                        if (state.finishing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        } else {
                            Text("Готово")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WizardArtistRow(
    artist: Artist,
    liked: Boolean,
    unliked: Boolean,
    enabled: Boolean,
    onLike: () -> Unit,
    onUnlike: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverArt(
            track = Track(id = "wizard_${artist.id}", title = artist.name, coverUri = artist.coverUri),
            boxSize = 48.dp,
            corner = 24.dp,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = artist.name,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onLike, enabled = enabled) {
            Icon(
                imageVector = Icons.Filled.ThumbUp,
                contentDescription = "Нравится",
                tint = if (liked) MaterialTheme.colorScheme.primary else TextSecondary,
            )
        }
        IconButton(onClick = onUnlike, enabled = enabled) {
            Icon(
                imageVector = Icons.Filled.ThumbDown,
                contentDescription = "Не нравится",
                tint = if (unliked) MaterialTheme.colorScheme.error else TextSecondary,
            )
        }
    }
}
