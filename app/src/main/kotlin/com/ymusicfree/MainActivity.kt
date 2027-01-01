package com.ymusicfree

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import java.io.File
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.ymusicfree.AppContainer
import com.ymusicfree.ui.PlayerViewModel
import com.ymusicfree.data.ReplacementPrioritySetting
import com.ymusicfree.data.model.Track
import com.ymusicfree.ui.PlaylistPickerItem
import com.ymusicfree.ui.PlaylistPickerState
import com.ymusicfree.ui.RatingConfirmationAction
import com.ymusicfree.ui.components.AppMenuHost
import com.ymusicfree.ui.components.AppMenuHostOverlay
import com.ymusicfree.ui.components.AppMenuPanel
import com.ymusicfree.ui.components.CompactLoginBar
import com.ymusicfree.ui.components.CoverArt
import com.ymusicfree.ui.components.FullscreenPlayer
import com.ymusicfree.ui.components.FullScreenImageOverlay
import com.ymusicfree.ui.components.GlassBackdrop
import com.ymusicfree.ui.components.GlassBackdropSource
import com.ymusicfree.ui.components.GlassBackdropState
import com.ymusicfree.ui.components.LocalAppMenuHost
import com.ymusicfree.ui.components.LocalBottomBarInset
import com.ymusicfree.ui.components.LocalGlassBackdropState
import com.ymusicfree.ui.components.LocalImagePreview
import com.ymusicfree.ui.components.LocalShowCacheState
import com.ymusicfree.ui.components.LocalShowDownloadIcon
import com.ymusicfree.ui.components.LocalTrackMenuOpener
import com.ymusicfree.ui.components.LoginSheet
import com.ymusicfree.ui.components.MenuAction
import com.ymusicfree.ui.components.MenuDivider
import com.ymusicfree.ui.components.MiniPlayer
import com.ymusicfree.ui.components.OverlayScrim
import com.ymusicfree.ui.components.PlaylistPickerOverlay
import com.ymusicfree.ui.components.ReplacementsOverlay
import com.ymusicfree.ui.components.TrackInfoOverlay
import com.ymusicfree.ui.components.TrackMenuOverlay
import com.ymusicfree.ui.components.glassBackdropBlur
import com.ymusicfree.ui.components.glassShape
import com.ymusicfree.ui.components.glassSurface
import com.ymusicfree.ui.components.rememberGlassBackdropState
import com.ymusicfree.ui.screens.DetailScreen
import com.ymusicfree.ui.screens.HomeScreen
import com.ymusicfree.ui.screens.PlaylistsScreen
import com.ymusicfree.ui.screens.SearchScreen
import com.ymusicfree.ui.screens.SettingsScreen
import com.ymusicfree.ui.screens.TrendsScreen
import com.ymusicfree.ui.theme.GlassStyle
import com.ymusicfree.ui.theme.LocalGlassStyle
import com.ymusicfree.ui.theme.LocalReduceMotion
import com.ymusicfree.ui.theme.TextSecondary
import com.ymusicfree.ui.theme.YMusicFreeTheme
import kotlinx.coroutines.delay

@UnstableApi
class MainActivity : ComponentActivity() {

    private val viewModel: PlayerViewModel by viewModels()

    private val permissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        if (grants[Manifest.permission.RECORD_AUDIO] == true) {
            runCatching { (application as App).container.audioEnergy.start() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val wanted = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) wanted += Manifest.permission.POST_NOTIFICATIONS
        permissions.launch(wanted.toTypedArray())

        setContent {
            AppRoot(viewModel)
        }
    }
}

private enum class Tab(val label: String, val icon: ImageVector) {
    Home("Главная", Icons.Filled.Home),
    Playlists("Плейлисты", Icons.AutoMirrored.Filled.QueueMusic),
    Trends("Тренды", Icons.Filled.TrendingUp),
    Search("Поиск", Icons.Filled.Search),
    Settings("Настройки", Icons.Filled.Settings),
}

@UnstableApi
@Composable
fun AppRoot(viewModel: PlayerViewModel) {
    var tab by remember { mutableStateOf(Tab.Home) }
    var loginDismissed by remember { mutableStateOf(false) }
    // Развёрнуто ли полное окно входа, если включена компактная плашка.
    var loginExpanded by remember { mutableStateOf(false) }

    val fullscreen by viewModel.fullscreen.collectAsStateWithLifecycle()
    val detail by viewModel.detail.collectAsStateWithLifecycle()
    val openedPlaylist by viewModel.openedPlaylist.collectAsStateWithLifecycle()

    val menuTrack by viewModel.menuTrack.collectAsStateWithLifecycle()
    val playlistPickerState by viewModel.playlistPicker.collectAsStateWithLifecycle()
    val infoTrack by viewModel.infoTrack.collectAsStateWithLifecycle()
    val infoFromMenu by viewModel.infoFromMenu.collectAsStateWithLifecycle()
    val onlineSpoofDialog by viewModel.onlineSpoofDialog.collectAsStateWithLifecycle()
    val onlineSpoofFromMenu by viewModel.onlineSpoofFromMenu.collectAsStateWithLifecycle()
    val replacementsFromMenu by viewModel.replacementsFromMenu.collectAsStateWithLifecycle()

    BackHandler(
        enabled = fullscreen || detail.route != null || openedPlaylist != null || tab != Tab.Home,
    ) {
        when {
            fullscreen -> viewModel.closeFullscreen()
            detail.route != null -> viewModel.closeDetail()
            openedPlaylist != null -> viewModel.closePlaylist()
            tab != Tab.Home -> tab = Tab.Home
        }
    }

    val current by viewModel.currentTrack.collectAsStateWithLifecycle()
    val auth by viewModel.auth.collectAsStateWithLifecycle()
    val isPlaying by viewModel.isPlaying.collectAsStateWithLifecycle()
    val position by viewModel.positionMs.collectAsStateWithLifecycle()
    val duration by viewModel.durationMs.collectAsStateWithLifecycle()
    val liked by viewModel.likedIds.collectAsStateWithLifecycle()
    val disliked by viewModel.dislikedIds.collectAsStateWithLifecycle()
    val downloadedIds by viewModel.downloadedIds.collectAsStateWithLifecycle()
    val cacheIds by viewModel.cachedIds.collectAsStateWithLifecycle()
    val source by viewModel.queueSource.collectAsStateWithLifecycle()
    val settings by viewModel.settingsState.collectAsStateWithLifecycle()
    val banner by viewModel.banner.collectAsStateWithLifecycle()
    val ratingConfirmation by viewModel.ratingConfirmation.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val musicLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val playlistsLoading by viewModel.playlistsLoading.collectAsStateWithLifecycle()
    val playlistLoading by viewModel.playlistLoading.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val density = LocalDensity.current

    val replacementsOpen by viewModel.replacementsOpen.collectAsStateWithLifecycle()
    val replacementFocus by viewModel.replacementFocus.collectAsStateWithLifecycle()
    val replacementEntries by viewModel.replacementEntries.collectAsStateWithLifecycle()

    // Импорт конфига идёт через выбор папки: Samsung My Files не показывает
    // .json в файловом пикере. Приложение само находит fckcensor-config.json.
    val configPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        viewModel.importConfigFromFolder(uri)
    }

    var exportIncludeAudio by remember { mutableStateOf(false) }
    val exportPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        viewModel.exportCensorConfigToFolder(uri, exportIncludeAudio)
    }

    // Пикеры для замены аудио/обложки из центра подмен. Требуют要知道 целевой трек.
    var replaceTrackId by remember { mutableStateOf<String?>(null) }

    val audioPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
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
            viewModel.replaceTrackAudio(
                id,
                copied,
                settings.censorshipPriority == ReplacementPrioritySetting.REMOTE,
            )
        }
        replaceTrackId = null
    }

    val coverPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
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

    // Реальная высота мини-плеера и нижней навигации. Меняется при включении/
    // выключении прогресса в мини-плеере, поэтому меню нельзя сдвигать фиксированным отступом.
    var bottomBarContentHeightPx by remember { mutableStateOf(0) }
    val glassBackdrop = rememberGlassBackdropState()
    // Хост контекстных меню экранов (волна, «⋮» плейлиста/исполнителя):
    // меню рисуются поверх всего приложения, вне размываемого слоя.
    val appMenuHost = remember { AppMenuHost() }
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomBarHeight = with(density) { bottomBarContentHeightPx.toDp() }
    val contentBottomInset = bottomBarHeight + navBarBottom

    val showLoading = musicLoading || playlistsLoading || playlistLoading || detail.loading
    val showMenu = menuTrack != null
    val showPicker = playlistPickerState.track != null
    val showInfo = infoTrack != null

    // Окно входа (OAuth Device Flow): пока кода нет — полноразмерная карточка;
    // когда код уже получен и идёт автоматический вход, при включённой
    // настройке «Компактное окно входа» показываем небольшую плашку внизу.
    // Волна при этом продолжает рисоваться — окно входа её больше не скрывает;
    // карточка входа сама размывает только фон под собой (как мини-плеер), не весь экран.
    val showLogin = auth.deviceCode != null || (!auth.hasToken && !loginDismissed)
    // Компактная плашка уместна, когда код ещё не запрошен или уже получен и
    // идёт автоматический вход; при ошибке показываем полное окно с текстом.
    val canCompactLogin = (auth.deviceCode == null && auth.error == null) ||
        (auth.deviceCode != null && auth.waiting)
    val compactLoginActive = showLogin && settings.compactLogin && !loginExpanded && canCompactLogin
    LaunchedEffect(auth.deviceCode) { loginExpanded = false }
    // Вкладка «Тренды» отключается в настройках (по умолчанию включена).
    val visibleTabs = remember(settings.showTrendsTab) {
        Tab.entries.filter { it != Tab.Trends || settings.showTrendsTab }
    }
    LaunchedEffect(settings.showTrendsTab) {
        if (!settings.showTrendsTab && tab == Tab.Trends) tab = Tab.Home
    }
    val glassEnabled = settings.themeGlass
    val reduceMotion = settings.reduceMotion

    // Полноэкранный просмотр картинок (обложки альбомов, аватарки и т.п.).
    // Данные держим до окончания анимации закрытия, затем очищаем.
    var imagePreview by remember { mutableStateOf<Pair<String?, String?>?>(null) }
    var imagePreviewVisible by remember { mutableStateOf(false) }
    val imagePreviewOpener: (String?, String?) -> Unit = remember {
        { url, title ->
            imagePreview = url to title
            imagePreviewVisible = true
        }
    }
    LaunchedEffect(imagePreviewVisible) {
        if (!imagePreviewVisible && imagePreview != null) {
            delay(if (reduceMotion) 0 else 320)
            if (!imagePreviewVisible) imagePreview = null
        }
    }

    val overlayOpen = showMenu || showPicker || showInfo || replacementsOpen ||
        onlineSpoofDialog != null || appMenuHost.visible || imagePreviewVisible
    val backdropActive = glassEnabled && !fullscreen && !overlayOpen
    SideEffect { glassBackdrop.enabled = backdropActive }

    // Последние данные меню/шторки: нужны, чтобы панели доиграли exit-анимацию,
    // когда ViewModel уже сбросила menuTrack / playlistPickerState в null.
    var lastMenuTrack by remember { mutableStateOf<Track?>(null) }
    LaunchedEffect(menuTrack) {
        if (menuTrack != null) lastMenuTrack = menuTrack
    }
    var lastPickerState by remember { mutableStateOf<PlaylistPickerState?>(null) }
    LaunchedEffect(playlistPickerState) {
        if (playlistPickerState.track != null) lastPickerState = playlistPickerState
    }

    // Постепенное размытие фона под открытым меню/шторкой: радиус плавно
    // растёт 0 → 18 dp при открытии и гаснет 18 → 0 dp при закрытии.
    val overlayBlur by animateDpAsState(
        targetValue = if (imagePreviewVisible || (glassEnabled && overlayOpen)) 18.dp else 0.dp,
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 240, easing = FastOutSlowInEasing),
        label = "overlayBlur",
    )

    LaunchedEffect(banner) {
        if (banner != null) {
            delay(4000)
            viewModel.dismissBanner()
        }
    }

    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            runCatching { viewModel.container.audioEnergy.start() }
        }
    }

    // Сброс флага "вход закрыт", когда токен пропадает (выход из аккаунта),
    // чтобы окно входа показалось снова на главной странице листа.
    LaunchedEffect(auth.hasToken) {
        if (!auth.hasToken) {
            loginDismissed = false
        }
    }

    // Закрываем контекстное меню, если текущий трек сменился пока оно открыто.
    // Реагируем только на смену current, а не на открытие меню для другого трека:
    // иначе меню для неиграющего трека закрывалось бы сразу после открытия.
    LaunchedEffect(current?.id) {
        if (menuTrack != null && current != null && current?.id != menuTrack?.id) {
            viewModel.closeTrackMenu()
        }
    }

    // Переход на страницу исполнителя/альбома или в плейлист автоматически
    // сворачивает открытые контекстные меню и шторки.
    LaunchedEffect(detail.route, openedPlaylist?.kind) {
        if (detail.route != null || openedPlaylist != null) {
            if (menuTrack != null) viewModel.closeTrackMenu()
            if (playlistPickerState.track != null) viewModel.closePlaylistPicker()
            if (infoTrack != null) viewModel.dismissTrackInfo()
            if (replacementsOpen) viewModel.closeReplacements()
        }
    }

    val activity = context as? ComponentActivity
    DisposableEffect(settings.keepScreenOn) {
        if (settings.keepScreenOn) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    val glassStyle = GlassStyle(
        enabled = settings.themeGlass,
        alpha = (settings.glassAlpha / 100f).coerceIn(0.02f, 0.45f),
        corner = settings.cornerRadius.dp,
    )

    YMusicFreeTheme(
        darkTheme = !settings.themeLight,
    ) {
        val bgColor = MaterialTheme.colorScheme.background
        val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val menuBottomPadding = if (fullscreen) 0.dp else bottomBarHeight
        CompositionLocalProvider(LocalTrackMenuOpener provides { track ->
            viewModel.openTrackMenu(track)
        }) {
            CompositionLocalProvider(
                LocalGlassStyle provides glassStyle,
                LocalReduceMotion provides reduceMotion,
                LocalImagePreview provides imagePreviewOpener,
                LocalAppMenuHost provides appMenuHost,
                LocalGlassBackdropState provides glassBackdrop,
                LocalShowCacheState provides settings.showCacheState,
                LocalShowDownloadIcon provides settings.showDownloadIcon,
            ) {
                Box(modifier = Modifier.fillMaxSize().background(bgColor)) {
                    // Основной экран: источник размытого фона для стеклянных
                    // панелей. При открытой шторке/меню весь блок размывается.
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .glassBackdropBlur(radius = overlayBlur),
                    ) {
                        GlassBackdropSource(
                            state = glassBackdrop,
                            modifier = Modifier.fillMaxSize().background(bgColor),
                        ) {
                            CompositionLocalProvider(LocalBottomBarInset provides contentBottomInset) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(top = topInset),
                                ) {
                                    // Плавное скольжение между разделами: новый экран
                                    // въезжает с той стороны, куда переместилась вкладка,
                                    // старый одновременно уезжает в противоположную.
                                    AnimatedContent(
                                        targetState = tab,
                                        transitionSpec = {
                                            if (reduceMotion) {
                                                fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                                            } else {
                                                val forward = targetState.ordinal > initialState.ordinal
                                                val direction = if (forward) 1 else -1
                                                (
                                                    slideInHorizontally(
                                                        animationSpec = tween(
                                                            durationMillis = 280,
                                                            easing = FastOutSlowInEasing,
                                                        ),
                                                    ) { width -> direction * width / 4 } +
                                                        fadeIn(
                                                            animationSpec = tween(
                                                                durationMillis = 200,
                                                                easing = FastOutSlowInEasing,
                                                            ),
                                                        )
                                                    ).togetherWith(
                                                    slideOutHorizontally(
                                                        animationSpec = tween(
                                                            durationMillis = 240,
                                                            easing = FastOutSlowInEasing,
                                                        ),
                                                    ) { width -> -direction * width / 4 } +
                                                        fadeOut(
                                                            animationSpec = tween(
                                                                durationMillis = 180,
                                                                easing = FastOutSlowInEasing,
                                                            ),
                                                        ),
                                                )
                                            }
                                        },
                                        modifier = Modifier.fillMaxSize(),
                                        label = "tabSlide",
                                    ) { currentTab ->
                                        when (currentTab) {
                                            Tab.Home -> HomeScreen(
                                                viewModel = viewModel,
                                                onOpenFullscreen = viewModel::openFullscreen,
                                                onOpenPlaylists = { tab = Tab.Playlists },
                                                // Открытый плейлист живёт только на вкладке «Плейлисты»
                                                // и не должен скрывать волну на главной. Раньше после
                                                // запуска трека из плейлиста волна оставалась выключенной
                                                // до перезапуска приложения.
                                                // Волна не останавливается под контекстным
                                                // меню и полноэкранным плеером: при
                                                // разворачивании/свайпе вниз/сворачивании
                                                // плеера она уже видна и продолжает двигаться.
                                                waveVisible = detail.route == null &&
                                                    ratingConfirmation == null,
                                            )
                                            Tab.Playlists -> PlaylistsScreen(viewModel = viewModel)
                                            Tab.Trends -> TrendsScreen(
                                                viewModel = viewModel,
                                                // Плейлист из коллекции открывается на вкладке
                                                // «Плейлисты»: там живёт экран плейлиста.
                                                onOpenPlaylist = { tab = Tab.Playlists },
                                            )
                                            Tab.Search -> SearchScreen(
                                                viewModel = viewModel,
                                                onOpenPlaylist = { tab = Tab.Playlists },
                                            )
                                            Tab.Settings -> SettingsScreen(viewModel = viewModel)
                                        }
                                    }
                                    if (detail.route != null) {
                                        DetailScreen(
                                            viewModel = viewModel,
                                            onClose = viewModel::closeDetail,
                                        )
                                    }
                                }
                            }
                        }

                        // Плавающие панели плеера и навигации. Контент экрана
                        // продолжается под ними, поэтому стекло размывает списки.
                        if (!fullscreen) {
                            Column(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .navigationBarsPadding(),
                            ) {
                                Column(
                                    modifier = Modifier.onSizeChanged {
                                        bottomBarContentHeightPx = it.height
                                    },
                                ) {
                                    current?.let { track ->
                                        MiniPlayer(
                                            track = track,
                                            isPlaying = isPlaying,
                                            positionMs = position,
                                            durationMs = duration,
                                            isLiked = liked.contains(track.id),
                                            sourceTitle = source.title.ifBlank { source.kind.name },
                                            showProgress = settings.showMiniProgress,
                                            onToggle = viewModel::toggle,
                                            onNext = viewModel::next,
                                            onPrevious = viewModel::previous,
                                            canPrevious = position > 5000 || viewModel.hasPreviousTrack(),
                                            onExpand = viewModel::openFullscreen,
                                            onLike = viewModel::toggleLike,
                                            onDownload = { viewModel.download(track) },
                                            onSeek = viewModel::seekTo,
                                            downloadsInProgress = viewModel.downloadsInProgress.value,
                                            downloadProgress = viewModel.downloadProgress.value,
                                            isDownloaded = track.id in downloadedIds,
                                            backdrop = glassBackdrop,
                                        )
                                    }
                                    GlassNavBar(
                                        current = tab,
                                        tabs = visibleTabs,
                                        backdrop = glassBackdrop,
                                        onSelect = {
                                            viewModel.closeDetail()
                                            tab = it
                                        },
                                    )
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = showLoading,
                            enter = fadeIn(animationSpec = tween(if (reduceMotion) 0 else 150)),
                            exit = fadeOut(animationSpec = tween(if (reduceMotion) 0 else 300)),
                            modifier = Modifier.align(Alignment.TopCenter),
                        ) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.dp)
                                    .statusBarsPadding(),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = Color.Transparent,
                            )
                        }

                        AnimatedVisibility(
                            visible = banner != null,
                            enter = if (reduceMotion) fadeIn(tween(0)) else slideInVertically { -it } + fadeIn(),
                            exit = if (reduceMotion) fadeOut(tween(0)) else slideOutVertically { -it } + fadeOut(),
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .statusBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            val message = banner
                            if (message != null) {
                                BannerCard(
                                    message = message,
                                    isError = error != null,
                                    onDismiss = viewModel::dismissBanner,
                                    backdrop = glassBackdrop,
                                )
                            }
                        }
                    }

                    // Полноэкранный плеер выезжает снизу вверх, как очередь
                    // треков внутри него, и плавно уезжает обратно при закрытии.
                    AnimatedVisibility(
                        visible = fullscreen,
                        enter = if (reduceMotion) {
                            fadeIn(tween(0))
                        } else {
                            slideInVertically(
                                initialOffsetY = { it },
                                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
                            ) + fadeIn(animationSpec = tween(durationMillis = 160))
                        },
                        exit = if (reduceMotion) {
                            fadeOut(tween(0))
                        } else {
                            slideOutVertically(
                                targetOffsetY = { it },
                                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                            ) + fadeOut(animationSpec = tween(durationMillis = 160))
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .glassBackdropBlur(radius = if (fullscreen) overlayBlur else 0.dp),
                    ) {
                        FullscreenPlayer(
                            viewModel = viewModel,
                            onClose = viewModel::closeFullscreen,
                        )
                    }

                    if (showLogin) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(horizontal = 16.dp)
                                .padding(bottom = if (compactLoginActive) bottomBarHeight + 8.dp else 16.dp)
                                .widthIn(max = 520.dp),
                        ) {
                            if (compactLoginActive) {
                                CompactLoginBar(
                                    state = auth,
                                    onExpand = { loginExpanded = true },
                                    onCancelWaiting = {
                                        loginDismissed = false
                                        viewModel.dismissLogin()
                                    },
                                )
                            } else {
                                LoginSheet(
                                    state = auth,
                                    onStart = viewModel::startLogin,
                                    onToken = viewModel::loginWithToken,
                                    onDismiss = {
                                        loginDismissed = true
                                        viewModel.dismissLogin()
                                    },
                                    onCancelWaiting = {
                                        loginDismissed = false
                                        viewModel.dismissLogin()
                                    },
                                )
                            }
                        }
                    }

                    // Контекстные меню экранов (волна, «⋮» плейлиста и
                    // исполнителя), поднятые через AppMenuHost: тоже вне
                    // размываемого блока, поэтому фон под ними размыт, а панель чёткая.
                    AppMenuHostOverlay(host = appMenuHost)

                    // Меню и шторки — вне размываемого блока, чтобы сами панели
                    // оставались чёткими поверх размытого фона.
                    // Меню открывается плавно: затемнение и размытие фона
                    // нарастают, панель выезжает снизу; при закрытии всё
                    // проигрывается в обратном порядке, поэтому последний
                    // track/state держим до окончания exit-анимации.
                    val menuTrackShown = menuTrack ?: lastMenuTrack
                    AnimatedVisibility(
                        visible = showMenu,
                        enter = fadeIn(animationSpec = tween(durationMillis = if (reduceMotion) 0 else 180)),
                        exit = fadeOut(animationSpec = tween(durationMillis = if (reduceMotion) 0 else 220)),
                    ) {
                        menuTrackShown?.let { track ->
                            val isLiked = liked.contains(track.id)
                            val isDisliked = disliked.contains(track.id)
                            val isDownloaded = downloadedIds.contains(track.id)
                            val progress = viewModel.downloadProgress.value[track.id] ?: 0f
                            TrackMenuOverlay(
                                track = track,
                                isLiked = isLiked,
                                isDisliked = isDisliked,
                                isDownloaded = isDownloaded,
                                downloadProgress = if (progress > 0f) progress else null,
                                isSpoofed = viewModel.hasPlayerReplacement(track.id),
                                bottomPadding = menuBottomPadding,
                                visible = showMenu,
                                onDismiss = viewModel::closeTrackMenu,
                                onPlayNext = { viewModel.playNext(track) },
                                onAddToQueue = { viewModel.addToQueue(track) },
                                onAddToPlaylist = { viewModel.openPlaylistPicker(track) },
                                onToggleLike = { viewModel.toggleLike(track) },
                                onToggleDislike = { viewModel.toggleDislike(track) },
                                onDownload = { viewModel.download(track) },
                                onDeleteDownload = { viewModel.deleteDownload(track.id) },
                                onRedownload = { viewModel.redownload(track) },
                                isCached = track.id in cacheIds,
                                onDownloadToCache = {
                                    viewModel.closeTrackMenu()
                                    viewModel.downloadToCache(track)
                                },
                                onShare = { viewModel.shareTrack(track) },
                                onCopyLink = { viewModel.copyTrackLink(track) },
                                onInfo = {
                                    viewModel.closeTrackMenu()
                                    viewModel.showTrackInfo(track, returnToMenu = true)
                                },
                                onOpenAlbum = { viewModel.openAlbumForTrack(track) },
                                onOpenArtist = { artist -> viewModel.openArtistForTrack(track, artist) },
                                onPlayOriginal = { viewModel.playTrackOriginal(track) },
                                onPlayWaveFromTrack = { viewModel.playWaveFromTrack(track.id, track.title, track.cover) },
                                onOpenReplacements = {
                                    viewModel.closeTrackMenu()
                                    viewModel.openReplacements(track, returnToMenu = true)
                                },
                                onSaveCover = { viewModel.saveCoverToGallery(track) },
                                onlineSpoofInfo = viewModel.onlineSpoofInfo(track.id),
                                onShowOnlineSpoofInfo = {
                                    viewModel.closeTrackMenu()
                                    viewModel.showOnlineSpoofInfo(track, returnToMenu = true)
                                },
                                canReportCensor = viewModel.canReportCensor(track),
                                onReportCensor = {
                                    viewModel.closeTrackMenu()
                                    viewModel.reportCensorTrack(track)
                                },
                                isSpoofDisabled = viewModel.isSpoofDisabled(track.id),
                                onToggleSpoofDisabled = {
                                    viewModel.closeTrackMenu()
                                    viewModel.toggleTrackSpoofDisabled(track.id)
                                },
                            )
                        }
                    }
                    val pickerShown = if (showPicker) playlistPickerState else lastPickerState
                    AnimatedVisibility(
                        visible = showPicker,
                        enter = fadeIn(animationSpec = tween(durationMillis = if (reduceMotion) 0 else 180)),
                        exit = fadeOut(animationSpec = tween(durationMillis = if (reduceMotion) 0 else 220)),
                    ) {
                        pickerShown?.let { state ->
                            PlaylistPickerOverlay(
                                state = state,
                                onDismiss = viewModel::closePlaylistPicker,
                                onToggle = viewModel::togglePlaylistMembership,
                                bottomPadding = menuBottomPadding,
                                visible = showPicker,
                            )
                        }
                    }
                    if (showInfo) {
                        infoTrack?.let { track ->
                            TrackInfoOverlay(
                                track = track,
                                isDownloaded = downloadedIds.contains(track.id),
                                onDismiss = viewModel::dismissTrackInfo,
                                onOpenAlbum = { viewModel.openAlbumForTrack(track) },
                                onOpenArtist = { artist -> viewModel.openArtistForTrack(track, artist) },
                                onBack = if (infoFromMenu != null) {
                                    viewModel::backFromTrackInfo
                                } else {
                                    null
                                },
                            )
                        }
                    }

                    // Диалог «Информация об онлайн-подмене» в стиле контекстных меню.
                    onlineSpoofDialog?.let { (track, info) ->
                        OnlineSpoofInfoOverlay(
                            track = track,
                            info = info,
                            onDismiss = { viewModel.dismissOnlineSpoofInfo() },
                            onBack = if (onlineSpoofFromMenu != null) {
                                viewModel::backFromOnlineSpoofInfo
                            } else {
                                null
                            },
                        )
                    }

                    val focusedEntry = replacementEntries.firstOrNull {
                        it.track.id == replacementFocus?.id
                    }
                    if (replacementsOpen) {
                        ReplacementsOverlay(
                            focused = focusedEntry,
                            focusedTrack = replacementFocus,
                            entries = replacementEntries,
                            bottomPadding = menuBottomPadding,
                            onDismiss = { viewModel.closeReplacements() },
                            onBack = if (replacementsFromMenu != null) {
                                viewModel::backFromReplacements
                            } else {
                                null
                            },
                            onSelect = {
                                viewModel.openReplacements(it, returnToMenu = replacementsFromMenu != null)
                            },
                            onReplaceAudio = { track ->
                                viewModel.closeReplacements()
                                replaceTrackId = track.id
                                audioPicker.launch(arrayOf("audio/*"))
                            },
                            onReplaceCover = { track ->
                                viewModel.closeReplacements()
                                replaceTrackId = track.id
                                coverPicker.launch(arrayOf("image/*"))
                            },
                            onSaveTitle = { track, title ->
                                viewModel.closeReplacements()
                                viewModel.replaceTrackTitle(track.id, title)
                            },
                            onClearTitle = { track ->
                                viewModel.closeReplacements()
                                viewModel.clearTrackTitle(track.id)
                            },
                            onClearCover = { track ->
                                viewModel.closeReplacements()
                                viewModel.clearTrackCover(track.id)
                            },
                            onRemoveAll = { track ->
                                viewModel.closeReplacements()
                                viewModel.removeTrackReplacement(track.id)
                            },
                            onTogglePriority = { track ->
                                viewModel.closeReplacements()
                                viewModel.togglePriority(track.id)
                            },
                            onImportConfig = { configPicker.launch(null) },
                            onExportConfig = { includeAudio ->
                                exportIncludeAudio = includeAudio
                                exportPicker.launch(null)
                            },
                        )
                    }

                    // Подтверждение снятия лайка / постановки дизлайка.
                    ratingConfirmation?.let { pending ->
                        val unlike = pending.action == RatingConfirmationAction.UNLIKE
                        AlertDialog(
                            onDismissRequest = viewModel::dismissRatingConfirmation,
                            title = {
                                Text(if (unlike) "Снять лайк?" else "Поставить дизлайк?")
                            },
                            text = {
                                Text(
                                    if (unlike) {
                                        "Убрать трек «${pending.track.title}» из понравившихся?"
                                    } else {
                                        "Добавить трек «${pending.track.title}» в дизлайки?"
                                    },
                                )
                            },
                            confirmButton = {
                                TextButton(onClick = viewModel::confirmRatingAction) {
                                    Text(if (unlike) "Снять" else "Поставить")
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = viewModel::dismissRatingConfirmation) {
                                    Text("Отмена")
                                }
                            },
                        )
                    }

                    // Полноэкранный просмотр картинки поверх всего; фон под ним
                    // размывается тем же механизмом, что и под меню.
                    imagePreview?.let { (url, title) ->
                        FullScreenImageOverlay(
                            imageUrl = url,
                            title = title,
                            visible = imagePreviewVisible,
                            onDismiss = { imagePreviewVisible = false },
                        )
                    }
                }
            }
        }
    }
}

/** «Информация об онлайн-подмене» в стиле контекстных меню (стеклянная панель). */
@Composable
private fun OnlineSpoofInfoOverlay(
    track: Track,
    info: com.ymusicfree.spoof.FckCensorEngine.OnlineSpoofInfo,
    onDismiss: () -> Unit,
    onBack: (() -> Unit)? = null,
) {
    OverlayScrim(onDismiss = onDismiss) {
        AppMenuPanel(
            onDismiss = onDismiss,
            maxHeight = 600.dp,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 2.dp, bottom = 10.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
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
                Spacer(Modifier.width(4.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Информация об онлайн-подмене",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                        maxLines = 1,
                    )
                }
            }
            Text(
                text = track.artistNames,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 2.dp),
            )
            MenuDivider()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 8.dp),
            ) {
                info.audioUrl?.let { url ->
                    Text(
                        text = "Аудио-подмена",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = url.take(100),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                        maxLines = 2,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                info.title?.let { title ->
                    Text(
                        text = "Заголовок: $title",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(4.dp))
                }
                info.artists?.let { artists ->
                    Text(
                        text = "Исполнители: $artists",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(4.dp))
                }
                info.coverUri?.let { cover ->
                    Text(
                        text = "Обложка: $cover",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(4.dp))
                }
                if (info.markedUnavailable) {
                    Text(
                        text = "Трек отмечен как недоступный в Яндекс Музыке.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.height(4.dp))
                }
                info.error?.let { error ->
                    Text(
                        text = "Ошибка: $error",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.height(4.dp))
                }
                Text(
                    text = "Источник: удалённые списки FckCensor (${if (info.listLoaded) "загружены" else "не загружены"})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                )
            }
        }
    }
}

/** Стеклянная нижняя навигация. */
@Composable
private fun GlassNavBar(
    current: Tab,
    tabs: List<Tab>,
    backdrop: GlassBackdropState?,
    onSelect: (Tab) -> Unit,
) {
    val panelShape = glassShape()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        GlassBackdrop(
            state = backdrop,
            shape = panelShape,
            modifier = Modifier.matchParentSize(),
            blurRadius = 22.dp,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .glassSurface(shape = panelShape, strength = 1.7f)
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEach { entry ->
                val selected = entry == current
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable { onSelect(entry) }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = entry.icon,
                        contentDescription = entry.label,
                        tint = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            TextSecondary
                        },
                    )
                    Text(
                        text = entry.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            TextSecondary
                        },
                    )
                }
            }
        }
    }
}

/** Всплывающая стеклянная плашка с сообщением. */
@Composable
private fun BannerCard(
    message: String,
    isError: Boolean,
    onDismiss: () -> Unit,
    backdrop: GlassBackdropState?,
) {
    val panelShape = glassShape()
    Box(modifier = Modifier.fillMaxWidth()) {
        GlassBackdrop(
            state = backdrop,
            shape = panelShape,
            modifier = Modifier.matchParentSize(),
            blurRadius = 22.dp,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .glassSurface(shape = panelShape, strength = 1.6f)
                .clickable { onDismiss() }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Start,
            )
        }
    }
}
