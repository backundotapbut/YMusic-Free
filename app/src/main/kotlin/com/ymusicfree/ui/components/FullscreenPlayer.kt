package com.ymusicfree.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.repeatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOn
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.ymusicfree.R
import com.ymusicfree.data.AppSettings
import com.ymusicfree.data.model.Track
import com.ymusicfree.lyrics.Lyrics
import com.ymusicfree.lyrics.lyricsSourceLabel
import com.ymusicfree.ui.PlayerViewModel
import com.ymusicfree.ui.theme.LocalReduceMotion
import com.ymusicfree.ui.theme.ForceDarkTheme
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Полноэкранный плеер: обложка, волна, перемотка, управление, текст и очередь.
 *
 * Раскладка снизу вверх:
 *  - ряд управления: перемешать, назад, play/pause по центру, вперёд, повтор;
 *  - над ним шкала перемотки и время;
 *  - выше — обложка, волна, название, лайк/дизлайк и превью текста.
 * Кнопки загрузки, текста, очереди и меню остаются в правом верхнем углу.
 */
@UnstableApi
@Composable
fun FullscreenPlayer(
    viewModel: PlayerViewModel,
    onClose: () -> Unit,
) {
    val track by viewModel.currentTrack.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val isPlaying by viewModel.isPlaying.collectAsStateWithLifecycle()
    val position by viewModel.positionMs.collectAsStateWithLifecycle()
    val duration by viewModel.durationMs.collectAsStateWithLifecycle()
    val queue by viewModel.queue.collectAsStateWithLifecycle()
    val lyrics by viewModel.lyrics.collectAsStateWithLifecycle()
    val liked by viewModel.likedIds.collectAsStateWithLifecycle()
    val disliked by viewModel.dislikedIds.collectAsStateWithLifecycle()
    val offline by viewModel.isOffline.collectAsStateWithLifecycle()
    val shuffle by viewModel.shuffleEnabled.collectAsStateWithLifecycle()
    val repeatMode by viewModel.repeatMode.collectAsStateWithLifecycle()
    val source by viewModel.queueSource.collectAsStateWithLifecycle()
    val settings by viewModel.settingsState.collectAsStateWithLifecycle()
    val reduceMotion = LocalReduceMotion.current
    val downloadsInProgress by viewModel.downloadsInProgress.collectAsStateWithLifecycle()
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val downloadedIds by viewModel.downloadedIds.collectAsStateWithLifecycle()
    val loading by viewModel.isLoading.collectAsStateWithLifecycle()
    val lyricsLoading by viewModel.lyricsLoading.collectAsStateWithLifecycle()
    // Задержка текста: величина задаётся слайдером, а переключатель
    // «Задержка только через Bluetooth» ограничивает её применение
    // Bluetooth-выходом. Если переключатель выключен — задержка действует
    // всегда (в том числе на динамике и проводных наушниках).
    val bluetoothAudioActive = rememberBluetoothAudioActive()
    val lyricsDelayMs = if (settings.lyricsBluetoothAuto && !bluetoothAudioActive) {
        0L
    } else {
        settings.lyricsBluetoothDelayMs.toLong().coerceAtLeast(0L)
    }
    val currentIndex by viewModel.currentIndex.collectAsStateWithLifecycle()
    var coverDirection by remember { mutableIntStateOf(1) }
    var lastCoverIndex by remember { mutableIntStateOf(currentIndex) }
    LaunchedEffect(currentIndex) {
        if (currentIndex != lastCoverIndex) {
            coverDirection = if (currentIndex > lastCoverIndex) 1 else -1
            lastCoverIndex = currentIndex
        }
    }
    // Позиция для подсветки текста: никогда не уходит в минус на начале трека.
    fun lyricPositionAt(playerPositionMs: Long): Long =
        (playerPositionMs - lyricsDelayMs).coerceAtLeast(0L)
    val lyricPosition = lyricPositionAt(position)

    var showQueue by remember { mutableStateOf(false) }
    var showLyricsFull by remember { mutableStateOf(false) }
    // Превью времени при перемотке: показывается целевой таймкод, а не текущий.
    var previewMs by remember { mutableStateOf<Long?>(null) }
    val palette = rememberCoverPaletteForTrack(track, context, settings.toWaveColorOptions())

    // Если у нового трека текста нет, закрываем режим текста, чтобы не
    // оставлять пользователя на пустом экране.
    LaunchedEffect(showLyricsFull, lyrics, lyricsLoading) {
        if (showLyricsFull && lyrics == null && !lyricsLoading) {
            showLyricsFull = false
        }
    }

    val interaction = remember { MutableInteractionSource() }
    // Свайп вниз сворачивает плеер: карточка следует за пальцем, при
    // достаточном смещении/скорости закрывается, иначе плавно возвращается.
    val dragOffset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dismissThreshold = with(density) { 96.dp.toPx() }

    // Плеер и экран текста лежат на тёмном размытом фоне обложки, поэтому
    // внутри всегда используем тёмную палитру — иначе в светлой теме белый
    // текст и иконки становятся нечитаемыми.
    ForceDarkTheme {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { translationY = dragOffset.value }
            .background(MaterialTheme.colorScheme.surface)
            // Без серой ряби при нажатии в любом месте плеера; клик по фону
            // по-прежнему сворачивает полноэкранный плеер.
            .clickable(
                interactionSource = interaction,
                indication = null,
            ) {
                viewModel.closeFullscreen()
            }
            .draggable(
                orientation = Orientation.Vertical,
                state = rememberDraggableState { delta ->
                    val next = (dragOffset.value + delta).coerceAtLeast(0f)
                    scope.launch { dragOffset.snapTo(next) }
                },
                onDragStopped = { velocity ->
                    if (dragOffset.value > dismissThreshold || velocity > 1400f) {
                        onClose()
                    } else {
                        dragOffset.animateTo(
                            targetValue = 0f,
                            animationSpec = tween(durationMillis = if (reduceMotion) 0 else 220, easing = FastOutSlowInEasing),
                        )
                    }
                },
            ),
    ) {
        BlurredCoverBackground(
            track = track,
            modifier = Modifier.fillMaxSize(),
            fallback = settings.fullscreenBgFallback,
        )

        // Экран текста плавно появляется и исчезает (лёгкое масштабирование
        // и растворение), а не переключается мгновенно.
        AnimatedContent(
            targetState = showLyricsFull,
            transitionSpec = {
                if (reduceMotion) {
                    fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                } else {
                    (
                        fadeIn(animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing)) +
                            scaleIn(
                                initialScale = 0.94f,
                                animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
                            )
                        ).togetherWith(
                        fadeOut(animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing)) +
                            scaleOut(
                                targetScale = 1.04f,
                                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                            ),
                    )
                }
            },
            modifier = Modifier.fillMaxSize(),
            label = "lyricsFullscreen",
        ) { lyricsVisible ->
        if (lyricsVisible) {
            // Текст занимает весь экран поверх размытой обложки: без чёрной
            // панели, без обложки, названия и исполнителя.
            LyricsFullScreen(
                lyrics = lyrics,
                lyricsLoading = lyricsLoading,
                positionMs = lyricPosition,
                onClose = { showLyricsFull = false },
                // Переход к строке тоже с поправкой: на Bluetooth нужный момент
                // прозвучит позже, поэтому плеер уходит вперёд на задержку.
                onSeekTo = { viewModel.seekTo(it + lyricsDelayMs) },
                showSource = settings.showLyricsSource,
                scrollResetDelayMs = settings.lyricsScrollResetMs.toLong(),
                blurEnabled = settings.lyricsBlurEnabled,
                blurStrength = settings.lyricsBlurStrength,
                blurCurve = settings.lyricsBlurCurve,
                blurDepth = settings.lyricsBlurDepth,
                // Для пословной подсветки позиция нужна чаще, чем тик positionMs.
                positionProvider = { lyricPositionAt(viewModel.currentPositionNow()) },
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
            ) {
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
                        val downloadProg = if (downloadsInProgress.contains(track?.id ?: "")) {
                            downloadProgress[track?.id ?: ""] ?: 0f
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
                            val isDownloaded = (track?.id ?: "") in downloadedIds
                            Icon(
                                imageVector = if (isDownloaded) Icons.Filled.DownloadDone else Icons.Filled.Download,
                                contentDescription = if (isDownloaded) "Скачано" else "Скачать",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    // Кнопка текста всегда видна.
                    if (lyrics != null) {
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

                // Основной плеер и очередь лежат в одном Box: очередь уезжает
                // вниз, и только после завершения её exit-анимации проявляется
                // интерфейс плеера — иначе они накладывались друг на друга.
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = !showQueue,
                        modifier = Modifier.fillMaxSize(),
                        enter = if (reduceMotion) {
                            fadeIn(tween(0))
                        } else {
                            fadeIn(
                                animationSpec = tween(durationMillis = 180, delayMillis = 180),
                            ) + slideInVertically(
                                initialOffsetY = { it / 12 },
                                animationSpec = tween(
                                    durationMillis = 200,
                                    delayMillis = 180,
                                    easing = FastOutSlowInEasing,
                                ),
                            )
                        },
                        exit = fadeOut(animationSpec = tween(durationMillis = if (reduceMotion) 0 else 90)),
                    ) {
                        BoxWithConstraints(
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            // Обложка подстраивается под высоту экрана, чтобы на
                            // невысоких телефонах управление снизу не перекрывалось.
                            // Если текст трека показывается в проигрывателе, обложка
                            // отдаёт чуть больше места.
                            val coverSize = minOf(maxWidth * 0.66f, maxHeight * 0.42f)
                                .coerceIn(132.dp, 300.dp)
                            val showLyricsPreview = settings.showTrackTextInPlayer && lyrics != null
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Box(modifier = Modifier.size(coverSize)) {
                                    // Смена трека: старая обложка уезжает в сторону,
                                    // противоположную направлению переключения, новая
                                    // приезжает с другой стороны (next — влево/справа,
                                    // prev — вправо/слева).
                                    AnimatedContent(
                                        targetState = track,
                                        contentKey = { it?.id },
                                        transitionSpec = {
                                            if (reduceMotion) {
                                                fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                                            } else {
                                                val dir = coverDirection
                                                (
                                                    slideInHorizontally(
                                                        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
                                                    ) { width -> dir * width } +
                                                        fadeIn(animationSpec = tween(durationMillis = 220))
                                                    ) togetherWith (
                                                    slideOutHorizontally(
                                                        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
                                                    ) { width -> -dir * width } +
                                                        fadeOut(animationSpec = tween(durationMillis = 180))
                                                    ) using SizeTransform(clip = false)
                                            }
                                        },
                                        modifier = Modifier.fillMaxSize(),
                                        label = "fullscreenCover",
                                    ) { shown ->
                                        CoverArt(
                                            track = shown,
                                            boxSize = coverSize,
                                            corner = 26.dp,
                                        )
                                    }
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
                                Spacer(Modifier.height(10.dp))
                                FullscreenWaveView(
                                    viewModel = viewModel,
                                    track = track,
                                    playing = isPlaying,
                                    colors = palette,
                                    settings = settings,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(56.dp),
                                )
                                Spacer(Modifier.height(10.dp))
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
                                Spacer(Modifier.height(8.dp))
                                // Лайк и дизлайк — отдельными кнопками, как в Яндекс.Музыке.
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    IconButton(
                                        onClick = viewModel::toggleLike,
                                        modifier = Modifier.size(44.dp),
                                    ) {
                                        val isLiked = liked.contains(track?.id ?: "")
                                        Icon(
                                            painter = painterResource(
                                                if (isLiked) R.drawable.ic_heart_filled else R.drawable.ic_heart_outline,
                                            ),
                                            contentDescription = if (isLiked) "Убрать лайк" else "Лайк",
                                            tint = if (isLiked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(24.dp),
                                        )
                                    }
                                    Spacer(Modifier.width(20.dp))
                                    IconButton(
                                        onClick = viewModel::toggleDislike,
                                        modifier = Modifier.size(44.dp),
                                    ) {
                                        val isDisliked = disliked.contains(track?.id ?: "")
                                        Icon(
                                            painter = painterResource(
                                                if (isDisliked) {
                                                    R.drawable.ic_heart_crossed_filled
                                                } else {
                                                    R.drawable.ic_heart_crossed_outline
                                                },
                                            ),
                                            contentDescription = if (isDisliked) "Убрать дизлайк" else "Дизлайк",
                                            tint = if (isDisliked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(24.dp),
                                        )
                                    }
                                }
                                // Превью текста трека в проигрывателе (вне режима лирики).
                                // Показываем несколько строк под названием, когда включено
                                // в настройках. Элементы интерфейса выше, обложка — больше.
                                // Превью текста плавно проявляется и исчезает
                                // вместе с появлением/сменой текста трека.
                                AnimatedVisibility(
                                    visible = showLyricsPreview,
                                    enter = fadeIn(
                                        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 320, easing = FastOutSlowInEasing),
                                    ),
                                    exit = fadeOut(animationSpec = tween(durationMillis = if (reduceMotion) 0 else 220)),
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Spacer(Modifier.height(8.dp))
                                        val activeLine = lyrics?.activeLine(lyricPosition) ?: -1
                                        LyricsBlock(
                                            lyrics = lyrics,
                                            activeLine = activeLine,
                                            lyricsLoading = lyricsLoading,
                                            showSource = settings.showLyricsSource,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(72.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = showQueue,
                        modifier = Modifier.fillMaxSize(),
                        enter = if (reduceMotion) {
                            fadeIn(tween(0))
                        } else {
                            slideInVertically(
                                initialOffsetY = { it },
                                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                            )
                        },
                        exit = if (reduceMotion) {
                            fadeOut(tween(0))
                        } else {
                            slideOutVertically(
                                targetOffsetY = { it },
                                animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                            )
                        },
                    ) {
                        // Заголовок и список — в отдельной колонке: иначе
                        // AnimatedVisibility накладывает их друг на друга.
                        Column(modifier = Modifier.fillMaxSize()) {
                            Text(
                                "Очередь · ${queue.size}",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                            QueueList(
                                queue = queue,
                                currentId = track?.id ?: "",
                                onSelect = { selected -> viewModel.playTrackFromQueue(selected) },
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                            )
                        }
                    }
                }

                // Перемотка — при драге слайдера показывается целевой таймкод.
                ProgressSlider(
                    positionMs = position,
                    durationMs = duration,
                    onSeek = { viewModel.seekTo(it) },
                    onDragStarted = { previewMs = null },
                    onDragEnded = { previewMs = null },
                    onSeekPreview = { previewMs = it },
                    // Акцент берём из темы, а не из палитры обложки: у ч/б обложек
                    // палитра серая, и залитая часть полосы сливалась с фоном.
                    accent = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        formatTime(previewMs ?: position),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Text(formatTime(duration), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f), style = MaterialTheme.typography.labelMedium)
                }

                // Управление: play/pause строго по центру, остальные кнопки рядом.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 4.dp),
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
                        Icon(
                            Icons.Filled.SkipPrevious,
                            contentDescription = "Назад",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .background(MaterialTheme.colorScheme.primary, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        IconButton(onClick = viewModel::toggle, modifier = Modifier.fillMaxSize()) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (isPlaying) "Пауза" else "Играть",
                                tint = MaterialTheme.colorScheme.surface,
                                modifier = Modifier.size(32.dp),
                            )
                        }
                    }
                    IconButton(onClick = viewModel::next) {
                        Icon(
                            Icons.Filled.SkipNext,
                            contentDescription = "Вперёд",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                    IconButton(onClick = viewModel::toggleRepeat) {
                        val icon: androidx.compose.ui.graphics.vector.ImageVector
                        val desc: String
                        val tint: androidx.compose.ui.graphics.Color
                        when (repeatMode) {
                            0 -> {
                                icon = Icons.Filled.Repeat
                                desc = "Повтор"
                                tint = MaterialTheme.colorScheme.onSurface
                            }
                            1 -> {
                                icon = Icons.Filled.RepeatOn
                                desc = "Повтор очереди"
                                tint = MaterialTheme.colorScheme.primary
                            }
                            else -> {
                                icon = Icons.Filled.RepeatOne
                                desc = "Повтор трека"
                                tint = MaterialTheme.colorScheme.primary
                            }
                        }
                        Icon(icon, contentDescription = desc, tint = tint)
                    }
                }
            }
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
    lyricsLoading: Boolean = false,
    showSource: Boolean = true,
    modifier: Modifier = Modifier,
) {
    if (lyricsLoading) {
        // Не показываем ничего, пока грузятся слова
        Box(modifier = modifier) {}
        return
    }
    if (lyrics == null) {
        // Слова не найдены — показываем пустое место, не "Текст не найден"
        Box(modifier = modifier) {}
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
            if (showSource) {
                item(key = "lyrics_source") {
                    Text(
                        text = "Источник текста: ${lyricsSourceLabel(lyrics.source)}",
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
                }
            }
        }
        return
    }
    val listState = rememberLazyListState()
    // Автопрокрутка к активной строке, но только когда она реально изменилась.
    LaunchedEffect(activeLine) {
        if (activeLine in lyrics.lines.indices) {
            listState.animateScrollToItem(activeLine)
        }
    }
    LazyColumn(
        modifier = modifier,
        state = listState,
    ) {
        itemsIndexed(lyrics.lines) { index, line ->
            // Один стиль для всех строк: при смене активной строки текст не
            // переразбивается на другое число строк и не дёргается по высоте.
            Text(
                text = line.text,
                color = if (index == activeLine) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                textAlign = TextAlign.Center,
            )
        }
        if (showSource) {
            item(key = "lyrics_source") {
                Text(
                    text = "Источник текста: ${lyricsSourceLabel(lyrics.source)}",
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/**
 * Волна в полноэкранном плеере: подписка на аудио-потоки изолирована здесь,
 * чтобы кадры Visualizer не перекомпоновывали весь экран плеера.
 */
@Composable
private fun FullscreenWaveView(
    viewModel: PlayerViewModel,
    track: Track?,
    playing: Boolean,
    colors: List<Color>,
    settings: AppSettings,
    modifier: Modifier = Modifier,
) {
    val level by viewModel.audioLevel.collectAsStateWithLifecycle()
    val bands by viewModel.audioBands.collectAsStateWithLifecycle()
    val low by viewModel.audioLow.collectAsStateWithLifecycle()
    val mid by viewModel.audioMid.collectAsStateWithLifecycle()
    val high by viewModel.audioHigh.collectAsStateWithLifecycle()
    AudioWave(
        track = track,
        playing = playing,
        modifier = modifier,
        colors = colors,
        bands = bands,
        level = level,
        low = low,
        mid = mid,
        high = high,
        intensity = settings.waveIntensity / 100f,
        dynamicEnergy = settings.waveDynamicEnergy,
        smoothDynamics = settings.waveSmoothDynamics,
        smoothing = settings.waveSmoothing / 100f,
        style = settings.waveStyle,
        sensitivity = settings.waveSensitivity,
        reduceMotion = settings.reduceMotion,
    )
}

/** Очередь треков. */
@Composable
fun QueueList(
    queue: List<Track>,
    currentId: String,
    onSelect: (Track) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier = modifier) {
        // В очереди один и тот же трек может встречаться несколько раз
        // (плейлист с дублями). Ключ только по id тогда повторяется, и
        // Compose падает с "Key ... was already used". Индекс делает ключ
        // уникальным и не ломает порядок очереди.
        itemsIndexed(queue, key = { index, track -> "$index:${track.id}" }) { _, track ->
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

/**
 * Текст песни на весь экран поверх размытой обложки.
 *
 * Фон не заливается сплошным цветом: остаётся размытая обложка плеера.
 * Активная строка крупнее и ярче остальных, автопрокрутка плавная.
 */
@Composable
fun LyricsFullScreen(
    lyrics: Lyrics?,
    lyricsLoading: Boolean,
    positionMs: Long,
    onClose: () -> Unit,
    onSeekTo: (Long) -> Unit,
    showSource: Boolean = true,
    scrollResetDelayMs: Long = 3000L,
    blurEnabled: Boolean = true,
    blurStrength: Int = 100,
    blurCurve: String = "linear",
    blurDepth: Int = 3,
    /** Свежая позиция плеера для пословной подсветки (по умолчанию — positionMs). */
    positionProvider: () -> Long = { positionMs },
) {
    val reduceMotion = LocalReduceMotion.current
    // Съедаем клики по пустому месту, чтобы они не закрывали плеер.
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = {},
            ),
    ) {
        // Текст появляется и исчезает плавно: при загрузке, смене трека и
        // переключении между построчным и пословным режимом — с растворением.
        val contentKey = when {
            lyrics == null && lyricsLoading -> "loading"
            lyrics == null -> "empty"
            lyrics.synced && lyrics.lines.isNotEmpty() -> "synced:${lyrics.trackId}"
            else -> "plain:${lyrics.trackId}"
        }
        AnimatedContent(
            targetState = contentKey,
            transitionSpec = {
                if (reduceMotion) {
                    fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                } else {
                    fadeIn(
                        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
                    ).togetherWith(
                        fadeOut(animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)),
                    )
                }
            },
            modifier = Modifier.fillMaxSize(),
            label = "lyricsContent",
        ) { key ->
            when {
                key == "loading" -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(32.dp),
                            color = MaterialTheme.colorScheme.onSurface,
                            strokeWidth = 3.dp,
                        )
                    }
                }

                key == "empty" -> {
                    // Пусто: экран закроется автоматически, когда загрузка закончится.
                    Box(modifier = Modifier.fillMaxSize())
                }

                key.startsWith("synced") && lyrics != null -> {
                    SyncedLyricsFullScreen(
                        lyrics = lyrics,
                        positionMs = positionMs,
                        onSeekTo = onSeekTo,
                        showSource = showSource,
                        scrollResetDelayMs = scrollResetDelayMs,
                        blurEnabled = blurEnabled,
                        blurStrength = blurStrength,
                        blurCurve = blurCurve,
                        blurDepth = blurDepth,
                        positionProvider = positionProvider,
                    )
                }

                lyrics != null -> {
                    PlainLyricsFullScreen(
                        lyrics = lyrics,
                        showSource = showSource,
                        blurEnabled = blurEnabled,
                        blurStrength = blurStrength,
                        blurCurve = blurCurve,
                        blurDepth = blurDepth,
                    )
                }

                else -> Box(modifier = Modifier.fillMaxSize())
            }
        }

        IconButton(
            onClick = onClose,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp)
                .background(Color.Black.copy(alpha = 0.35f), CircleShape),
        ) {
            Icon(
                Icons.Filled.Close,
                contentDescription = "Закрыть текст",
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/** Единый размер строк текста: смена размера ломает переносы слов. */
private val LyricsFontSize = 26.sp
private val LyricsLineHeight = 34.sp

/** Автоматическая задержка текста при выводе звука на Bluetooth-устройство, мс. */

/** Длительность плавного «загорания» слова в пословной синхронизации. */
private const val WordFadeMs = 360f
/** Прозрачность ещё не спетого слова относительно уже прозвучавшего. */
private const val WordDimAlpha = 0.42f

@Composable
private fun SyncedLyricsFullScreen(
    lyrics: Lyrics,
    positionMs: Long,
    onSeekTo: (Long) -> Unit,
    showSource: Boolean = true,
    scrollResetDelayMs: Long = 3000L,
    blurEnabled: Boolean = true,
    blurStrength: Int = 100,
    blurCurve: String = "linear",
    blurDepth: Int = 3,
    positionProvider: () -> Long = { positionMs },
) {
    val reduceMotion = LocalReduceMotion.current
    val active = remember(lyrics, positionMs) { lyrics.activeLine(positionMs) }
    // До начала первой строки считаем текущей первую, после последней — последнюю:
    // размытие всегда нарастает от «текущей» строки к краям экрана.
    val blurAnchor = active.coerceIn(0, (lyrics.lines.size - 1).coerceAtLeast(0))
    // Быстрая позиция для пословной подсветки: обновляется 20 раз в секунду,
    // пока открыт текст с пословной синхронизацией. Читается только внутри
    // активной строки, поэтому остальные строки не перерисовываются.
    val wordPosition by produceState(
        initialValue = positionMs,
        lyrics.trackId,
        lyrics.wordSynced,
    ) {
        if (!lyrics.wordSynced) return@produceState
        while (true) {
            value = positionProvider()
            delay(50L)
        }
    }
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val listState = rememberLazyListState()
        val density = LocalDensity.current
        // Ставим активную строку примерно на треть экрана — так видно и
        // предыдущую, и следующую строки.
        val centerOffsetPx = with(density) { (maxHeight * 0.30f).toPx().roundToInt() }
        var firstScroll by remember(lyrics.trackId) { mutableStateOf(true) }
        // Состояние ручной прокрутки: пока пользователь листает текст,
        // автопрокрутка приостановлена и возвращается через заданную задержку.
        var userPaused by remember(lyrics.trackId) { mutableStateOf(false) }
        // Размытие строк отключено, пока пользователь листает текст, и
        // возвращается только после того, как автопрокрутка доведёт список
        // обратно к текущей строке.
        var blurSuspended by remember(lyrics.trackId) { mutableStateOf(false) }
        var resumeToken by remember(lyrics.trackId) { mutableIntStateOf(0) }
        var lastUserActivityAt by remember(lyrics.trackId) { mutableLongStateOf(0L) }

        // Любое касание списка (в том числе перетаскивание и флинг) — ручная прокрутка.
        val touchModifier = Modifier.pointerInput(lyrics.trackId) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                userPaused = true
                blurSuspended = true
                lastUserActivityAt = System.currentTimeMillis()
                resumeToken++
                // Ждём отпускания пальца; инерцию отследит isScrollInProgress.
                do {
                    val event = awaitPointerEvent()
                } while (event.changes.any { it.pressed })
            }
        }

        LaunchedEffect(listState, lyrics.trackId) {
            snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
                // Остановка списка (конец перетаскивания/флинга) продлевает паузу.
                if (!scrolling && userPaused) {
                    lastUserActivityAt = System.currentTimeMillis()
                    resumeToken++
                }
            }
        }

        // Таймер возврата к автопрокрутке после последней ручной активности.
        LaunchedEffect(userPaused, resumeToken, scrollResetDelayMs, lyrics.trackId) {
            if (!userPaused) return@LaunchedEffect
            while (true) {
                val elapsed = System.currentTimeMillis() - lastUserActivityAt
                val remaining = scrollResetDelayMs - elapsed
                if (!listState.isScrollInProgress && remaining <= 0L) break
                delay(minOf(40L, maxOf(remaining, 16L)))
            }
            userPaused = false
            if (active in lyrics.lines.indices) {
                runCatching {
                    listState.animateScrollToItem(active + 1, -centerOffsetPx)
                }
            }
            // Возвращаем размытие синхронно с возвратом к текущей строке.
            blurSuspended = false
        }

        LaunchedEffect(active, lyrics.trackId) {
            if (active !in lyrics.lines.indices) return@LaunchedEffect
            if (userPaused) return@LaunchedEffect
            if (firstScroll) {
                // При открытии не анимируем путь от начала списка.
                listState.scrollToItem(active + 1, -centerOffsetPx)
                firstScroll = false
            } else {
                listState.animateScrollToItem(active + 1, -centerOffsetPx)
            }
        }

        val currentTextStyle = LocalTextStyle.current
        val baseStyle = remember(currentTextStyle) {
            currentTextStyle.copy(
                shadow = Shadow(
                    color = Color.Black.copy(alpha = 0.55f),
                    blurRadius = 12f,
                ),
            )
        }
        val lineColor = MaterialTheme.colorScheme.onSurface

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().then(touchModifier),
            contentPadding = PaddingValues(
                start = 24.dp,
                end = 24.dp,
                top = 96.dp,
                bottom = 140.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Интро до первой строки: плавная волна из 4 точек, а за 3 секунды
            // до старта первой строки — таймер 3-2-1. Строка интро остаётся
            // в списке всегда, чтобы при старте текста успеть плавно
            // раствориться (AnimatedVisibility внутри LyricsIntro), а не
            // исчезнуть скачком.
            val firstLineMs = lyrics.lines.firstOrNull()?.timeMs
            if (firstLineMs != null) {
                item(key = "lyrics_intro") {
                    LyricsIntro(firstLineMs = firstLineMs, positionMs = positionMs)
                }
            }
            itemsIndexed(
                items = lyrics.lines,
                key = { index, line -> line.timeMs * 31L + index },
            ) { index, line ->
                val isActive = index == active
                // Прозрачность анимируется только на уровне слоя отрисовки:
                // соседние строки не перекомпоновываются при смене активной.
                val alpha by animateFloatAsState(
                    targetValue = if (isActive) 1f else 0.34f,
                    animationSpec = tween(durationMillis = if (reduceMotion) 0 else 350, easing = FastOutSlowInEasing),
                    label = "lyricsLineAlpha",
                )
                // Размер и начертание одинаковые у всех строк. Если менять
                // fontSize/weight, слова при анимации переносятся по-другому,
                // а высота строки скачет — переключение выглядит дёргано.
                // Активную строку выделяем только плавной прозрачностью.
                // Размытие растёт с расстоянием до текущей строки.
                // Пока пользователь сам листает текст, размытие плавно
                // отключается; после возврата автопрокрутки к текущей строке —
                // так же плавно включается обратно.
                val blurTarget = remember(index, blurAnchor, blurEnabled, blurStrength, blurCurve, blurDepth, userPaused, blurSuspended) {
                    lyricsLineBlur(
                        distance = kotlin.math.abs(index - blurAnchor),
                        enabled = blurEnabled && !userPaused && !blurSuspended,
                        strengthPercent = blurStrength,
                        curve = blurCurve,
                        depth = blurDepth,
                    )
                }
                val blurRadius by animateDpAsState(
                    targetValue = blurTarget,
                    animationSpec = tween(
                        durationMillis = if (reduceMotion) 0 else 350,
                        easing = FastOutSlowInEasing,
                    ),
                    label = "lyricsLineBlur",
                )
                val lineModifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { this.alpha = alpha }
                    .then(
                        if (blurRadius.value > 0.05f) {
                            Modifier.blur(blurRadius)
                        } else {
                            Modifier
                        },
                    )
                    // Без серой ряби при нажатии на строку текста.
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onSeekTo(line.timeMs) }
                    .padding(vertical = 4.dp)
                if (isActive && line.words.isNotEmpty()) {
                    // Пословная синхронизация: прозвучавшие слова — яркие,
                    // ещё не спетые — приглушённые. Каждое слово плавно
                    // «загорается» до белого за WordFadeMs от своей метки
                    // времени, а не переключается скачком.
                    val now = wordPosition
                    val highlighted = buildAnnotatedString {
                        line.words.forEach { word ->
                            val elapsed = (now - word.startMs).toFloat()
                            val progress = (elapsed / WordFadeMs).coerceIn(0f, 1f)
                            val eased = FastOutSlowInEasing.transform(progress)
                            val alpha = WordDimAlpha + (1f - WordDimAlpha) * eased
                            withStyle(SpanStyle(color = lineColor.copy(alpha = alpha))) {
                                append(word.text)
                            }
                        }
                    }
                    Text(
                        text = highlighted,
                        color = lineColor,
                        fontSize = LyricsFontSize,
                        lineHeight = LyricsLineHeight,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        style = baseStyle,
                        modifier = lineModifier,
                    )
                } else {
                    Text(
                        text = line.text,
                        color = lineColor,
                        fontSize = LyricsFontSize,
                        lineHeight = LyricsLineHeight,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        style = baseStyle,
                        modifier = lineModifier,
                    )
                }
            }
            if (showSource) {
                item(key = "lyrics_source") {
                    Text(
                        text = "Источник текста: ${lyricsSourceLabel(lyrics.source)}",
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        textAlign = TextAlign.Center,
                        style = LocalTextStyle.current.copy(
                            shadow = Shadow(
                                color = Color.Black.copy(alpha = 0.55f),
                                blurRadius = 8f,
                            ),
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                    )
                }
            }
        }
    }
}

/**
 * Интро перед первой строкой синхронизированного текста.
 * Пока до первой строки больше 3 секунд — плавная «волна» из четырёх точек;
 * в последние 3 секунды точки сменяются таймером 3-2-1.
 */
@Composable
private fun LyricsIntro(firstLineMs: Long, positionMs: Long) {
    val remaining = firstLineMs - positionMs
    val introVisible = remaining > 0L
    val showCountdown = remaining in 1L..3000L
    val seconds = if (showCountdown) ((remaining + 999L) / 1000L).toInt().coerceIn(1, 3) else 1

    val reduceMotion = LocalReduceMotion.current
    // При старте первой строки интро плавно растворяется и схлопывается по
    // высоте — без резкого исчезновения счётчика/точек и скачка текста.
    AnimatedVisibility(
        visible = introVisible,
        enter = fadeIn(
            animationSpec = tween(durationMillis = if (reduceMotion) 0 else 320, easing = FastOutSlowInEasing),
        ),
        exit = fadeOut(
            animationSpec = tween(durationMillis = if (reduceMotion) 0 else 420, easing = FastOutSlowInEasing),
        ) + shrinkVertically(
            animationSpec = tween(durationMillis = if (reduceMotion) 0 else 420, easing = FastOutSlowInEasing),
            shrinkTowards = Alignment.Top,
        ),
    ) {
        androidx.compose.animation.Crossfade(
            targetState = showCountdown,
            animationSpec = tween(durationMillis = if (reduceMotion) 0 else 320, easing = FastOutSlowInEasing),
        ) { isCountdown ->
            if (isCountdown) {
                // Смена цифр 3 → 2 → 1 тоже плавная: старая цифра
                // растворяется, новая проявляется с лёгким масштабированием.
                androidx.compose.animation.AnimatedContent(
                    targetState = seconds,
                    transitionSpec = {
                        if (reduceMotion) {
                            fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                        } else {
                            (
                                fadeIn(tween(durationMillis = 280, easing = FastOutSlowInEasing)) +
                                    scaleIn(
                                        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
                                        initialScale = 0.82f,
                                    )
                                ) togetherWith (
                                fadeOut(tween(durationMillis = 200, easing = FastOutSlowInEasing)) +
                                    scaleOut(
                                        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                                        targetScale = 1.12f,
                                    )
                                )
                        }
                    },
                    label = "lyricsIntroCountdown",
                ) { value ->
                    Text(
                        text = value.toString(),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.95f),
                        fontSize = 48.sp,
                        lineHeight = 56.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    )
                }
            } else {
                val phase = if (reduceMotion) {
                    0f
                } else {
                    val infinite = rememberInfiniteTransition(label = "lyricsIntroDots")
                    val animated by infinite.animateFloat(
                        initialValue = 0f,
                        targetValue = 1f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 1200, easing = LinearEasing),
                            repeatMode = RepeatMode.Restart,
                        ),
                        label = "lyricsIntroPhase",
                    )
                    animated
                }
                val dotColor = MaterialTheme.colorScheme.onSurface
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    repeat(4) { index ->
                        val wave = ((sin(2.0 * PI * (phase - index * 0.14)) + 1.0) / 2.0).toFloat()
                        val scale = 0.7f + 0.55f * wave
                        val alpha = 0.3f + 0.7f * wave
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 6.dp)
                                .size(12.dp)
                                .graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                    this.alpha = alpha
                                }
                                .background(dotColor, CircleShape),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Радиус размытия строки текста по расстоянию до текущей строки.
 * [curve]: linear — равномерно, smooth — мягко в начале и сильнее у края,
 * stepped — ступенями (каждая следующая строка заметно размытее).
 */
private fun lyricsLineBlur(
    distance: Int,
    enabled: Boolean,
    strengthPercent: Int,
    curve: String,
    depth: Int,
): androidx.compose.ui.unit.Dp {
    if (!enabled || distance <= 0) return 0.dp
    val maxDepth = depth.coerceAtLeast(1)
    val ratio = (distance.toFloat() / maxDepth).coerceIn(0f, 1f)
    val factor = when (curve) {
        "smooth" -> ratio * ratio
        "stepped" -> when {
            distance >= maxDepth -> 1f
            distance * 3 >= maxDepth * 2 -> 0.85f
            distance * 3 >= maxDepth -> 0.55f
            else -> 0.25f
        }
        else -> ratio
    }
    val maxRadius = 6f * (strengthPercent.coerceIn(50, 200) / 100f)
    return (maxRadius * factor).dp
}

@Composable
private fun PlainLyricsFullScreen(
    lyrics: Lyrics,
    showSource: Boolean = true,
    blurEnabled: Boolean = true,
    blurStrength: Int = 100,
    blurCurve: String = "linear",
    blurDepth: Int = 3,
) {
    val reduceMotion = LocalReduceMotion.current
    val lines = remember(lyrics.plain) { lyrics.plain.split('\n') }
    val listState = rememberLazyListState()
    // Для несинхронизированного текста «текущей» считаем строку в центре экрана:
    // размытие нарастает от неё вверх и вниз.
    // Во время ручной прокрутки обычного текста размытие отключается,
    // после остановки — плавно возвращается.
    val isUserScrolling by remember {
        derivedStateOf { listState.isScrollInProgress }
    }
    val centerLine by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val visible = info.visibleItemsInfo
            if (visible.isEmpty()) {
                0
            } else {
                val viewportCenter = (info.viewportStartOffset + info.viewportEndOffset) / 2
                visible.minByOrNull { kotlin.math.abs((it.offset + it.size / 2) - viewportCenter) }
                    ?.index ?: 0
            }
        }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 24.dp,
            end = 24.dp,
            top = 96.dp,
            bottom = 140.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        itemsIndexed(
            items = lines,
            key = { index, line -> "plain_${index}_${line.hashCode()}" },
        ) { index, line ->
            if (line.isBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
            } else {
                val distance = kotlin.math.abs(index - centerLine)
                val blurTarget = remember(index, centerLine, blurEnabled, blurStrength, blurCurve, blurDepth, isUserScrolling) {
                    lyricsLineBlur(
                        distance = distance,
                        enabled = blurEnabled && !isUserScrolling,
                        strengthPercent = blurStrength,
                        curve = blurCurve,
                        depth = blurDepth,
                    )
                }
                val blurRadius by animateDpAsState(
                    targetValue = blurTarget,
                    animationSpec = tween(
                        durationMillis = if (reduceMotion) 0 else 250,
                        easing = FastOutSlowInEasing,
                    ),
                    label = "plainLyricsBlur",
                )
                val alpha = if (distance <= 1) 0.9f else 0.6f
                Text(
                    text = line,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha),
                    fontSize = 22.sp,
                    lineHeight = 32.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    style = LocalTextStyle.current.copy(
                        shadow = Shadow(
                            color = Color.Black.copy(alpha = 0.55f),
                            blurRadius = 12f,
                        ),
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (blurRadius.value > 0.05f) Modifier.blur(blurRadius) else Modifier,
                        ),
                )
            }
        }
        if (showSource) {
            item(key = "lyrics_source") {
                Text(
                    text = "Источник текста: ${lyricsSourceLabel(lyrics.source)}",
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    textAlign = TextAlign.Center,
                    style = LocalTextStyle.current.copy(
                        shadow = Shadow(
                            color = Color.Black.copy(alpha = 0.55f),
                            blurRadius = 8f,
                        ),
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 20.dp, bottom = 8.dp),
                )
            }
        }
    }
}
