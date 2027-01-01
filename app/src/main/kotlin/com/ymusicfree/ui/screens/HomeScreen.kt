package com.ymusicfree.ui.screens

import com.ymusicfree.ui.theme.LocalReduceMotion
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.ymusicfree.data.AppSettings
import com.ymusicfree.data.ReplacementPrioritySetting
import com.ymusicfree.data.model.QueueKind
import com.ymusicfree.data.model.QueueSource
import com.ymusicfree.ui.PlayerViewModel
import com.ymusicfree.ui.components.AppMenuOverlay
import com.ymusicfree.ui.components.MenuAction
import com.ymusicfree.ui.components.MenuDivider
import com.ymusicfree.ui.components.TrackRow
import com.ymusicfree.ui.components.appMenuBottomPadding
import com.ymusicfree.ui.components.VibeWave
import com.ymusicfree.ui.components.bottomInsetPadding
import com.ymusicfree.ui.components.glassSurface
import com.ymusicfree.ui.components.rememberCoverPaletteForTrack
import com.ymusicfree.ui.components.toWaveColorOptions
import com.ymusicfree.ui.theme.TextSecondary
import java.io.File

/**
 * Главная: большая аудио-реактивная волна вместо «окна текущего трека»,
 * фильтры волны, подпись источника очереди и очередь.
 */
@UnstableApi
@Composable
fun HomeScreen(
    viewModel: PlayerViewModel,
    onOpenFullscreen: () -> Unit,
    onOpenPlaylists: () -> Unit,
    waveVisible: Boolean = true,
) {
    val current by viewModel.currentTrack.collectAsStateWithLifecycle()
    val isPlaying by viewModel.isPlaying.collectAsStateWithLifecycle()
    val loading by viewModel.isLoading.collectAsStateWithLifecycle()
    val queue by viewModel.queue.collectAsStateWithLifecycle()
    val offline by viewModel.isOffline.collectAsStateWithLifecycle()
    val liked by viewModel.likedIds.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val source by viewModel.queueSource.collectAsStateWithLifecycle()
    val settings by viewModel.settingsState.collectAsStateWithLifecycle()
    val downloadsInProgress by viewModel.downloadsInProgress.collectAsStateWithLifecycle()
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val downloadedIds by viewModel.downloadedIds.collectAsStateWithLifecycle()
    val cacheIds by viewModel.cachedIds.collectAsStateWithLifecycle()
    val waveRooms by viewModel.waveRooms.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val detail by viewModel.detail.collectAsStateWithLifecycle()
    var waveMenuOpen by remember { mutableStateOf(false) }

    // Переход на страницу исполнителя/альбома закрывает открытое меню волны.
    LaunchedEffect(detail.route) {
        if (detail.route != null) waveMenuOpen = false
    }

    LaunchedEffect(Unit) {
        viewModel.loadWaveRooms()
    }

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

    val colorOptions = settings.toWaveColorOptions()
    val palette = rememberCoverPaletteForTrack(current, context, colorOptions)

    // Волна занимает всю доступную ширину: по умолчанию ширину экрана минус
    // поля 16 dp, а с настройкой «Волна без отступов» — от края до края.
    // Высота подстраивается под ширину, но не раздувается на планшетах и в
    // горизонтальной ориентации: волна рисуется по меньшей стороне и не
    // растягивается, а фон заполняет весь прямоугольник.
    val cfg = LocalConfiguration.current
    val waveSideInset = if (settings.waveFullBleed) 0 else 32
    val waveWidthDp = (cfg.screenWidthDp - waveSideInset).coerceAtLeast(240)
    val waveHeightDp = minOf(waveWidthDp.toFloat(), 520f, cfg.screenHeightDp * 0.7f)
        .coerceAtLeast(220f)
    val waveInteraction = remember { MutableInteractionSource() }
    val itemPadding = Modifier.padding(horizontal = 16.dp)

    Box(modifier = Modifier.fillMaxSize()) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = bottomInsetPadding(24.dp),
    ) {
        item {
            // Заголовок, волна и настройки волны — один блок, а волна лежит
            // его фоном на всю высоту: она может заходить под кнопки настроек
            // и запуска, и сверху под заголовок, без искусственной рамки.
            Box(modifier = Modifier.fillMaxWidth()) {
                HomeWaveView(
                    viewModel = viewModel,
                    playing = isPlaying,
                    colors = palette,
                    energy = current?.energy ?: 0.5f,
                    trackId = current?.id ?: "",
                    liked = current?.id?.let { it in liked } == true,
                    active = waveVisible,
                    settings = settings,
                    modifier = Modifier
                        .matchParentSize()
                        .padding(horizontal = if (settings.waveFullBleed) 0.dp else 16.dp),
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                ) {
                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Моя волна",
                            style = MaterialTheme.typography.displaySmall,
                            modifier = Modifier.weight(1f),
                        )
                        if (offline) {
                            Icon(
                                Icons.Filled.CloudOff,
                                contentDescription = "нет связи",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    Text(
                        text = when {
                            offline -> "нет связи · ${queueLabel(source)}"
                            current != null -> "сейчас играет · ${queueLabel(source)}"
                            else -> "запустите волну, чтобы начать"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    error?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .padding(vertical = 6.dp)
                                .clickable { viewModel.clearError() },
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    // Зона волны: нажатие открывает полноэкранный плеер, без
                    // серой волны-ряби. Сама волна рисуется фоном под ней.
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(waveHeightDp.dp)
                            .clickable(
                                interactionSource = waveInteraction,
                                indication = null,
                                onClick = { onOpenFullscreen() },
                            ),
                    )
                    Spacer(Modifier.height(4.dp))
                    WaveControls(
                        loading = loading,
                        onOpenMenu = { waveMenuOpen = true },
                        onStartWave = viewModel::playWave,
                    )
                    Spacer(Modifier.height(16.dp))
                }
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(itemPadding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Сейчас в очереди",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                if (queue.isNotEmpty()) {
                    Text(
                        "${queue.size}",
                        style = MaterialTheme.typography.labelLarge,
                        color = TextSecondary,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
        }

        if (queue.isEmpty()) {
            item {
                Text(
                    "Очередь пуста. Запустите волну кнопкой выше.",
                    color = TextSecondary,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        } else {
            // Индекс в ключе: в очереди возможны дубли одного и того же трека.
            itemsIndexed(queue, key = { index, track -> "$index:${track.id}" }) { index, track ->
                TrackRow(
                    track = track,
                    playing = track.id == current?.id,
                    downloaded = track.id in downloadedIds,
                    cached = track.id in cacheIds,
                    showAlbum = settings.showAlbumNames,
                    isSpoofed = viewModel.hasPlayerReplacement(track.id),
                    showSpoofIndicator = settings.censorshipShowIndicator,
                    downloadProgress = if (downloadsInProgress.contains(track.id)) {
                        downloadProgress[track.id] ?: 0f
                    } else {
                        null
                    },
                    isLiked = liked.contains(track.id),
                    onClick = {
                        if (track.id == current?.id) {
                            viewModel.toggle()
                        } else {
                            viewModel.playTrackFromQueue(track)
                        }
                    },
                    onDownload = { viewModel.download(track) },
                    onDeleteDownload = { viewModel.deleteDownload(track.id) },
                    onArtistClick = { artist ->
                        viewModel.openArtistForTrack(track, artist)
                    },
                    onAlbumClick = {
                        viewModel.openAlbumForTrack(track)
                    },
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
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                if (index == queue.lastIndex) {
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }

        AppMenuOverlay(
            expanded = waveMenuOpen,
            onDismiss = { waveMenuOpen = false },
            bottomPadding = appMenuBottomPadding(),
        ) {
            WaveMenuContent(
                mood = settings.waveMood,
                diversity = settings.waveDiversity,
                language = settings.waveLanguage,
                loading = loading,
                onMood = viewModel::setWaveMood,
                onDiversity = viewModel::setWaveDiversity,
                onLanguage = viewModel::setWaveLanguage,
                onStartWave = viewModel::playWave,
                onClose = { waveMenuOpen = false },
                rooms = waveRooms,
                onPlayRoom = { room ->
                    waveMenuOpen = false
                    viewModel.playWaveRoom(room)
                },
            )
        }
    }
}

/** Подпись источника очереди: волна / плейлист / альбом / исполнитель. */
private fun queueLabel(source: QueueSource): String {
    if (source.kind == QueueKind.WAVE) return source.title.ifBlank { "Моя волна" }
    val prefix = when (source.kind) {
        QueueKind.WAVE -> "Волна"
        QueueKind.LIKED -> "Мне нравится"
        QueueKind.DISLIKED -> "Мои дизлайки"
        QueueKind.PLAYLIST -> "Плейлист"
        QueueKind.ALBUM -> "Альбом"
        QueueKind.ARTIST -> "Исполнитель"
        QueueKind.SEARCH -> "Поиск"
        QueueKind.DOWNLOADED -> "Скачанные"
        QueueKind.OTHER -> "Очередь"
    }
    return when {
        source.title.isBlank() -> prefix
        source.title.equals(prefix, ignoreCase = true) -> prefix
        else -> "$prefix · ${source.title}"
    }
}

/** Кнопка открытия меню настроек волны + отдельная кнопка запуска. */
@Composable
private fun WaveControls(
    loading: Boolean,
    onOpenMenu: () -> Unit,
    onStartWave: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(18.dp))
                .glassSurface(strength = 1.3f)
                .clickable(onClick = onOpenMenu)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Настройка волны",
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                Icons.Filled.ArrowDropDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(18.dp))
                .background(MaterialTheme.colorScheme.primary)
                .clickable(enabled = !loading, onClick = onStartWave)
                .padding(horizontal = 8.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (loading) {
                androidx.compose.material3.CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.surface,
                )
            } else {
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "Запустить волну",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.surface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Содержимое меню настроек волны: список параметров, выбор значения
 * и запуск волны. Панель — [AppMenuOverlay] в стиле приложения.
 */
@Composable
private fun WaveMenuContent(
    mood: String,
    diversity: String,
    language: String,
    loading: Boolean,
    onMood: (String) -> Unit,
    onDiversity: (String) -> Unit,
    onLanguage: (String) -> Unit,
    onStartWave: () -> Unit,
    onClose: () -> Unit,
    rooms: List<com.ymusicfree.data.YandexApi.WaveRoom>,
    onPlayRoom: (com.ymusicfree.data.YandexApi.WaveRoom) -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    var editing by remember { mutableStateOf<WaveSetting?>(null) }

    // Плавный переход между основным списком настроек и подменю (в т. ч.
    // «Волны на двоих»): вперёд — подменю выезжает справа, назад — вправо.
    AnimatedContent(
        targetState = editing,
        transitionSpec = {
            if (reduceMotion) {
                fadeIn(tween(0)) togetherWith fadeOut(tween(0))
            } else {
            val forward = initialState == null && targetState != null
            val backward = initialState != null && targetState == null
            if (forward) {
                (
                    slideInHorizontally(tween(240)) { it } +
                        fadeIn(tween(180))
                    ) togetherWith (
                    slideOutHorizontally(tween(240)) { -it / 3 } +
                        fadeOut(tween(140))
                    )
            } else if (backward) {
                (
                    slideInHorizontally(tween(240)) { -it / 3 } +
                        fadeIn(tween(180))
                    ) togetherWith (
                    slideOutHorizontally(tween(240)) { it } +
                        fadeOut(tween(140))
                    )
            } else {
                fadeIn(tween(180)) togetherWith fadeOut(tween(140))
            }.using(SizeTransform(clip = false))
            }
        },
        label = "waveMenuContent",
    ) { current ->
    when (current) {
        null -> {
            // AnimatedContent кладёт содержимое в Box, поэтому элементы
            // списка обязательно собираем в Column — иначе они накладываются.
            Column(modifier = Modifier.fillMaxWidth()) {
                WaveSettingRow(
                    title = "Настроение",
                    value = waveLabel(mood, WAVE_MOODS),
                    onClick = { editing = WaveSetting.MOOD },
                )
                WaveSettingRow(
                    title = "Характер",
                    value = waveLabel(diversity, WAVE_DIVERSITY),
                    onClick = { editing = WaveSetting.DIVERSITY },
                )
                WaveSettingRow(
                    title = "Язык",
                    value = waveLabel(language, WAVE_LANGUAGES),
                    onClick = { editing = WaveSetting.LANGUAGE },
                )
                if (rooms.isNotEmpty()) {
                    WaveSettingRow(
                        title = "Волны на двоих",
                        value = rooms.first().name + if (rooms.size > 1) " и ещё ${rooms.size - 1}" else "",
                        onClick = { editing = WaveSetting.ROOMS },
                    )
                }
                MenuDivider()
                MenuAction(
                    icon = Icons.Filled.PlayArrow,
                    label = "Запустить волну",
                    tint = MaterialTheme.colorScheme.primary,
                    enabled = !loading,
                    onClick = {
                        onClose()
                        onStartWave()
                    },
                )
            }
        }

        WaveSetting.MOOD -> WaveOptionList(
            title = "Настроение",
            options = WAVE_MOODS,
            selected = mood,
            onBack = { editing = null },
            onSelect = {
                onMood(it)
                editing = null
            },
        )

        WaveSetting.DIVERSITY -> WaveOptionList(
            title = "Характер",
            options = WAVE_DIVERSITY,
            selected = diversity,
            onBack = { editing = null },
            onSelect = {
                onDiversity(it)
                editing = null
            },
        )

        WaveSetting.LANGUAGE -> WaveOptionList(
            title = "Язык",
            options = WAVE_LANGUAGES,
            selected = language,
            onBack = { editing = null },
            onSelect = {
                onLanguage(it)
                editing = null
            },
        )

        WaveSetting.ROOMS -> {
            Column(modifier = Modifier.fillMaxWidth()) {
                MenuAction(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    label = "Волны на двоих",
                    onClick = { editing = null },
                )
                MenuDivider()
                rooms.forEach { room ->
                    MenuAction(
                        icon = Icons.Filled.PlayArrow,
                        label = room.name,
                        tint = MaterialTheme.colorScheme.primary,
                        onClick = { onPlayRoom(room) },
                    )
                }
            }
        }
    }
    }
}

private enum class WaveSetting { MOOD, DIVERSITY, LANGUAGE, ROOMS }

private val WAVE_MOODS = listOf(
    "active" to "Бодрое",
    "fun" to "Весёлое",
    "calm" to "Спокойное",
    "sad" to "Грустное",
    "all" to "Любое",
)

private val WAVE_DIVERSITY = listOf(
    "favorite" to "Любимое",
    "discover" to "Незнакомое",
    "popular" to "Популярное",
    "default" to "Любое",
)

private val WAVE_LANGUAGES = listOf(
    "any" to "Любой",
    "russian" to "Русский",
    "not-russian" to "Иностранный",
    "without-words" to "Без слов",
)

private fun waveLabel(value: String, options: List<Pair<String, String>>): String =
    options.firstOrNull { it.first == value }?.second ?: value

@Composable
private fun WaveSettingRow(
    title: String,
    value: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = TextSecondary,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        Icon(
            Icons.Filled.ArrowDropDown,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun WaveOptionList(
    title: String,
    options: List<Pair<String, String>>,
    selected: String,
    onBack: () -> Unit,
    onSelect: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        MenuAction(
            icon = Icons.AutoMirrored.Filled.ArrowBack,
            label = title,
            onClick = onBack,
        )
        MenuDivider()
        options.forEach { (value, label) ->
            MenuAction(
                icon = if (selected == value) Icons.Filled.Check else Icons.Filled.MusicNote,
                label = label,
                tint = if (selected == value) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                onClick = { onSelect(value) },
            )
        }
    }
}

/** Волна главного экрана: обёртка над VibeWave с настройками из AppSettings. */
@Composable
private fun HomeWaveView(
    viewModel: PlayerViewModel,
    playing: Boolean,
    colors: List<Color>,
    energy: Float,
    trackId: String,
    liked: Boolean,
    active: Boolean,
    settings: AppSettings,
    modifier: Modifier = Modifier,
) {
    val level by viewModel.audioLevel.collectAsStateWithLifecycle()
    val bands by viewModel.audioBands.collectAsStateWithLifecycle()
    val low by viewModel.audioLow.collectAsStateWithLifecycle()
    val mid by viewModel.audioMid.collectAsStateWithLifecycle()
    val high by viewModel.audioHigh.collectAsStateWithLifecycle()
    val realAudio by viewModel.audioEnergyActive.collectAsStateWithLifecycle()
    VibeWave(
        playing = playing,
        colors = colors,
        bands = bands,
        level = level,
        low = low,
        mid = mid,
        high = high,
        realAudio = realAudio,
        liked = liked,
        sensitivity = settings.waveSensitivity,
        energy = energy,
        energyStrength = settings.waveEnergy,
        size = settings.waveSize / 100f,
        reduceMotion = settings.reduceMotion,
        active = active,
        trackId = trackId,
        intensity = settings.waveIntensity / 100f,
        dynamicEnergy = settings.waveDynamicEnergy,
        smoothDynamics = settings.waveSmoothDynamics,
        smoothing = settings.waveSmoothing / 100f,
        motionSpeed = settings.waveMotionSpeed / 100f,
        fps = settings.waveFps,
        resolution = settings.waveResolution.toIntOrNull() ?: 720,
        modifier = modifier,
    )
}
