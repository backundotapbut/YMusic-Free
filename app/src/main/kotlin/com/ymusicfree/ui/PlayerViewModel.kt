package com.ymusicfree.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import com.ymusicfree.BuildConfig
import okhttp3.Request
import android.os.Environment
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import com.ymusicfree.AppContainer
import com.ymusicfree.data.AppSettings
import com.ymusicfree.data.DeviceAuth
import com.ymusicfree.data.MusicRepository
import com.ymusicfree.data.OfflineBehaviour
import com.ymusicfree.data.QueueEndBehaviour
import com.ymusicfree.data.ReplacementPrioritySetting
import com.ymusicfree.data.SearchMatcher
import com.ymusicfree.data.CensorshipReporter
import com.ymusicfree.data.Http
import com.ymusicfree.data.SettingsStore
import com.ymusicfree.data.YandexApi
import com.ymusicfree.data.TokenStore
import com.ymusicfree.data.WaveStyle
import com.ymusicfree.data.model.Album
import com.ymusicfree.data.model.Artist
import com.ymusicfree.data.model.ArtistStats
import com.ymusicfree.data.model.Cover
import com.ymusicfree.data.model.MusicAccountSettings
import com.ymusicfree.data.model.WizardGenre
import com.ymusicfree.data.model.HistoryDay
import com.ymusicfree.data.model.HistorySession
import com.ymusicfree.data.model.LandingCategory
import com.ymusicfree.data.model.LandingSection
import com.ymusicfree.data.model.LandingSectionStyle
import com.ymusicfree.data.model.LandingTab
import com.ymusicfree.data.model.Playlist
import com.ymusicfree.data.model.QueueKind
import com.ymusicfree.data.model.QueueSource
import com.ymusicfree.data.model.SearchBundle
import com.ymusicfree.data.model.Track
import com.ymusicfree.lyrics.Lyrics
import com.ymusicfree.offline.DownloadedTrack
import com.ymusicfree.spoof.LocalConfigResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import android.util.Log
import java.io.File

/** Действие оценки трека, требующее подтверждения (если включено в настройках). */
enum class RatingConfirmationAction { UNLIKE, DISLIKE }

/** Отложенное действие лайка/дизлайка, ожидающее подтверждения пользователя. */
data class RatingConfirmation(
    val track: Track,
    val action: RatingConfirmationAction,
)

/** Состояние входа: код или готовый токен. */
data class AuthState(
    val hasToken: Boolean = false,
    val accountName: String? = null,
    val deviceCode: DeviceAuth.DeviceCode? = null,
    val waiting: Boolean = false,
    val error: String? = null,
)

private const val TAG = "PlayerViewModel"

/** Сколько треков исполнителя запрашивать за одну страницу. */
private const val ARTIST_TRACKS_PAGE_SIZE = 50

/** Куда ведёт переход из списка треков. */
sealed interface DetailRoute {
    data class Artist(val id: Long, val name: String) : DetailRoute
    data class Album(val id: Long, val title: String) : DetailRoute
}

/** Загруженная страница исполнителя/альбома. */
data class DetailState(
    val route: DetailRoute? = null,
    val title: String = "",
    val subtitle: String? = null,
    val coverUri: String? = null,
    val tracks: List<Track> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val artist: Artist? = null,
    val album: Album? = null,
    // ── Только для страницы исполнителя ──
    /** Слушатели за месяц и их прирост/убыль. */
    val stats: ArtistStats? = null,
    /** Популярные альбомы исполнителя. */
    val albums: List<Album> = emptyList(),
    /** Похожие исполнители. */
    val similarArtists: List<Artist> = emptyList(),
    /** «Знакомое нам»: треки из коллекции и волны. */
    val familiarTracks: List<Track> = emptyList(),
    /** «Знакомое нам»: альбомы из коллекции. */
    val familiarAlbums: List<Album> = emptyList(),
    /** Всего треков у исполнителя (из pager), 0 — неизвестно. */
    val tracksTotal: Int = 0,
    /** Есть ли ещё страницы треков исполнителя. */
    val tracksHasMore: Boolean = false,
    /** Идёт ли догрузка следующей страницы треков. */
    val tracksLoadingMore: Boolean = false,
    /** Номер последней загруженной страницы треков. */
    val tracksPage: Int = 0,
)

/** Настройки аккаунта Яндекс Музыки (раздел «Яндекс Музыка» в настройках). */
data class YandexSettingsState(
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val saving: Boolean = false,
    val error: String? = null,
    val settings: MusicAccountSettings? = null,
)

/** Мастер «Уточнить предпочтения»: выбор жанра и любимых исполнителей. */
data class WizardState(
    val open: Boolean = false,
    /** 0 — выбор жанра, 1 — выбор исполнителей. */
    val step: Int = 0,
    val genres: List<WizardGenre> = emptyList(),
    val genresLoading: Boolean = false,
    val genre: String = "all",
    val artists: List<Artist> = emptyList(),
    val artistsLoading: Boolean = false,
    val liked: Set<Long> = emptySet(),
    val unliked: Set<Long> = emptySet(),
    val finishing: Boolean = false,
    val error: String? = null,
)

/** Состояние экрана истории прослушиваний. */
data class HistoryState(
    val open: Boolean = false,
    val days: List<HistoryDay> = emptyList(),
    val selectedDate: String? = null,
    val loading: Boolean = false,
    /** Дата, для которой сейчас догружаются треки. */
    val resolvingDate: String? = null,
    val error: String? = null,
)

/** Состояние одной категории страницы «Коллекция» (вкладка «Тренды»). */
data class CollectionCategoryState(
    val sections: List<LandingSection> = emptyList(),
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null,
)

/** Состояние коллекции: категории и подпись «В стиле {авторы}». */
data class TrendsState(
    val categories: Map<String, CollectionCategoryState> = emptyMap(),
    val inStyleLabel: String = "В стиле",
)

/** Строка в центре подмен: трек и какие именно замены у него есть. */
data class LocalReplacementEntry(
    val track: Track,
    val hasAudio: Boolean,
    val hasTitle: Boolean,
    val hasCover: Boolean,
    val hasException: Boolean,
    val remotePriority: Boolean,
    val originalTitle: String? = null,
    val originalCoverUri: String? = null,
    val unknown: Boolean = false,
)

/**
 * ViewModel плеера. Держит состояние UI и вызывает репозиторий.
 */
@UnstableApi
class PlayerViewModel(application: Application) : AndroidViewModel(application) {

    val container: AppContainer = (application as com.ymusicfree.App).container
    val music: MusicRepository = container.music
    val settings: SettingsStore = container.settingsStore
    val tokenStore: TokenStore = container.tokenStore

    private val _auth = MutableStateFlow(AuthState())
    val auth: StateFlow<AuthState> = _auth.asStateFlow()

    val settingsState: StateFlow<AppSettings> = settings.flow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings(),
    )

    val currentTrack: StateFlow<Track?> = music.currentTrack
    val queue: StateFlow<List<Track>> = music.tracks
    val queueSource: StateFlow<QueueSource> = music.queueSource
    val isPlaying: StateFlow<Boolean> = music.isPlaying
    val positionMs: StateFlow<Long> = music.positionMs
    val durationMs: StateFlow<Long> = music.durationMs
    val isLoading: StateFlow<Boolean> = music.isLoading
    val isOffline: StateFlow<Boolean> = music.realOffline
    val manualOffline: StateFlow<Boolean> = music.manualOffline
    val likedIds: StateFlow<Set<String>> = music.likedIds
    val dislikedIds: StateFlow<Set<String>> = music.dislikedIds
    val lyrics: StateFlow<Lyrics?> = music.lyrics
    val lyricsLoading: StateFlow<Boolean> = music.lyricsLoading
    val error: StateFlow<String?> = music.error
    val shuffleEnabled: StateFlow<Boolean> = music.shuffleEnabled
    val repeatMode: StateFlow<Int> = music.repeatMode

    /** Реальная громкость/спектр для аудио-реактивной волны. */
    val audioLevel: StateFlow<Float> = container.audioEnergy.level
    val audioBands: StateFlow<FloatArray> = container.audioEnergy.bands
    /** Три частотных входа волны: низ 20–250 Гц, середина 250–2500 Гц, верх 2500–12000 Гц. */
    val audioLow: StateFlow<Float> = container.audioEnergy.low
    val audioMid: StateFlow<Float> = container.audioEnergy.mid
    val audioHigh: StateFlow<Float> = container.audioEnergy.high
    val audioEnergyActive: StateFlow<Boolean> = container.audioEnergy.active

    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    /** Лайкнутые чужие плейлисты («Вам понравилось» из коллекции Яндекс Музыки). */
    private val _likedPlaylists = MutableStateFlow<List<Playlist>>(emptyList())
    val likedPlaylists: StateFlow<List<Playlist>> = _likedPlaylists.asStateFlow()

    /** UID текущего аккаунта (0 — ещё не известен): нужен для проверки «свой плейлист». */
    private val _accountUid = MutableStateFlow(0L)
    val accountUid: StateFlow<Long> = _accountUid.asStateFlow()

    /** Лайкнутые альбомы и исполнители текущего пользователя (id из коллекции). */
    private val _likedAlbumIds = MutableStateFlow<Set<Long>>(emptySet())
    val likedAlbumIds: StateFlow<Set<Long>> = _likedAlbumIds.asStateFlow()
    private val _likedArtistIds = MutableStateFlow<Set<Long>>(emptySet())
    val likedArtistIds: StateFlow<Set<Long>> = _likedArtistIds.asStateFlow()
    private var collectionLikesLoaded = false

    private val _playlistsLoading = MutableStateFlow(false)
    val playlistsLoading: StateFlow<Boolean> = _playlistsLoading.asStateFlow()

    private val _history = MutableStateFlow(HistoryState())
    val history: StateFlow<HistoryState> = _history.asStateFlow()

    private val _openedPlaylist = MutableStateFlow<Playlist?>(null)
    val openedPlaylist: StateFlow<Playlist?> = _openedPlaylist.asStateFlow()

    private val _playlistTracks = MutableStateFlow<List<Track>>(emptyList())
    val playlistTracks: StateFlow<List<Track>> = _playlistTracks.asStateFlow()

    /** Все загруженные треки открытого плейлиста (для поиска внутри плейлиста). */
    private val _playlistAllTracksFlow = MutableStateFlow<List<Track>>(emptyList())
    val playlistAllTracksFlow: StateFlow<List<Track>> = _playlistAllTracksFlow.asStateFlow()

    /** Флаг: все треки плейлиста загружены для поиска. Защита от повторных вызовов. */
    private var allTracksLoaded = false

    private val _playlistLoading = MutableStateFlow(false)
    val playlistLoading: StateFlow<Boolean> = _playlistLoading.asStateFlow()

    private val _playlistHasMore = MutableStateFlow(false)
    val playlistHasMore: StateFlow<Boolean> = _playlistHasMore.asStateFlow()

    private val _playlistLoadingMore = MutableStateFlow(false)
    val playlistLoadingMore: StateFlow<Boolean> = _playlistLoadingMore.asStateFlow()

    private val _likedTracks = MutableStateFlow<List<Track>>(emptyList())
    val likedTracks: StateFlow<List<Track>> = _likedTracks.asStateFlow()

    private val _dislikedTracks = MutableStateFlow<List<Track>>(emptyList())
    val dislikedTracks: StateFlow<List<Track>> = _dislikedTracks.asStateFlow()

    private val _searchTracks = MutableStateFlow<List<Track>>(emptyList())
    val searchTracks: StateFlow<List<Track>> = _searchTracks.asStateFlow()

    private val _searchArtists = MutableStateFlow<List<Artist>>(emptyList())
    val searchArtists: StateFlow<List<Artist>> = _searchArtists.asStateFlow()

    private val _searchAlbums = MutableStateFlow<List<Album>>(emptyList())
    val searchAlbums: StateFlow<List<Album>> = _searchAlbums.asStateFlow()

    private val _searchTotals = MutableStateFlow(Triple(0, 0, 0))
    val searchTotals: StateFlow<Triple<Int, Int, Int>> = _searchTotals.asStateFlow()

    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    /** Загруженные секции лендинга для стартовой страницы поиска («Популярное»). */
    private val _searchLanding = MutableStateFlow<List<LandingSection>>(emptyList())
    val searchLanding: StateFlow<List<LandingSection>> = _searchLanding.asStateFlow()

    /** История поиска (вкладка «История» на стартовой странице поиска). */
    private val _searchHistory = MutableStateFlow<List<Track>>(emptyList())
    val searchHistory: StateFlow<List<Track>> = _searchHistory.asStateFlow()
    private var searchLandingRequested = false

    /** Информация о доступном обновлении с GitHub (если есть более новая версия). */
    private val _updateInfo = MutableStateFlow<UpdateInfo?>(null)
    val updateInfo: StateFlow<UpdateInfo?> = _updateInfo.asStateFlow()

    /** Текущая версия приложения (versionCode). */
    val currentVersionCode: Int
        get() = BuildConfig.VERSION_CODE

    /** Информация о доступном обновлении. */
    data class UpdateInfo(
        val versionName: String,
        val versionCode: Int,
        val releaseNotes: String?,
        val downloadUrl: String?,
    )

    private val _downloads = MutableStateFlow<List<DownloadedTrack>>(emptyList())
    val downloads: StateFlow<List<DownloadedTrack>> = _downloads.asStateFlow()

    /** id треков в дисковом кэше аудио (для иконки «в кэше» в строках треков). */
    val cachedIds: StateFlow<Set<String>> = music.cachedIds

    /** Индекс текущего трека в очереди: нужен для направления анимации обложки. */
    val currentIndex: StateFlow<Int> = music.currentIndex

    /** id скачанных треков: UI подписывается на множество и обновляет иконки сам. */
    val downloadedIds: StateFlow<Set<String>> = _downloads
        .map { list -> list.mapTo(HashSet(list.size)) { it.id } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    private val _downloadsSize = MutableStateFlow(0L)
    val downloadsSize: StateFlow<Long> = _downloadsSize.asStateFlow()

    private val _downloadProgress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val downloadProgress: StateFlow<Map<String, Float>> = _downloadProgress.asStateFlow()
    private var lastProgressMirrorAt = 0L

    private val _downloadsInProgress = MutableStateFlow<Set<String>>(emptySet())
    val downloadsInProgress: StateFlow<Set<String>> = _downloadsInProgress.asStateFlow()

    private val _fullscreen = MutableStateFlow(false)
    val fullscreen: StateFlow<Boolean> = _fullscreen.asStateFlow()

    private val _banner = MutableStateFlow<String?>(null)
    val banner: StateFlow<String?> = _banner.asStateFlow()

    /** Подтверждение снятия лайка / установки дизлайка (диалог в UI). */
    private val _ratingConfirmation = MutableStateFlow<RatingConfirmation?>(null)
    val ratingConfirmation: StateFlow<RatingConfirmation?> = _ratingConfirmation.asStateFlow()

    private val _detail = MutableStateFlow(DetailState())
    val detail: StateFlow<DetailState> = _detail.asStateFlow()

    private val _yandexSettings = MutableStateFlow(YandexSettingsState())
    val yandexSettings: StateFlow<YandexSettingsState> = _yandexSettings.asStateFlow()

    private val _wizard = MutableStateFlow(WizardState())
    val wizard: StateFlow<WizardState> = _wizard.asStateFlow()

    private val _trends = MutableStateFlow(TrendsState())
    val trends: StateFlow<TrendsState> = _trends.asStateFlow()

    /** Комнаты «волны на двоих» из /wave/rooms. */
    private val _waveRooms = MutableStateFlow<List<com.ymusicfree.data.YandexApi.WaveRoom>>(emptyList())
    val waveRooms: StateFlow<List<com.ymusicfree.data.YandexApi.WaveRoom>> = _waveRooms.asStateFlow()

    /** Загружает комнаты волны на двоих. */
    fun loadWaveRooms() = viewModelScope.launch {
        try {
            _waveRooms.value = runCatching { container.api.waveRooms() }.getOrDefault(emptyList())
        } catch (_: Exception) {
            _waveRooms.value = emptyList()
        }
    }

    /** Кэш вкладок /landing/skeleton/main на время жизни ViewModel. */
    private var trendsMainTabs: List<LandingTab>? = null

    /** Текущий трек для контекстного меню (⋮). */
    private val _menuTrack = MutableStateFlow<Track?>(null)
    val menuTrack: StateFlow<Track?> = _menuTrack.asStateFlow()

    /** Состояние пикера плейлистов. */
    private val _playlistPicker = MutableStateFlow(PlaylistPickerState())
    val playlistPicker: StateFlow<PlaylistPickerState> = _playlistPicker.asStateFlow()

    /** Трек для информационной карточки. */
    private val _infoTrack = MutableStateFlow<Track?>(null)
    val infoTrack: StateFlow<Track?> = _infoTrack.asStateFlow()

    /** Трек, из контекстного меню которого открыта «Информация о треке». */
    private val _infoFromMenu = MutableStateFlow<Track?>(null)
    val infoFromMenu: StateFlow<Track?> = _infoFromMenu.asStateFlow()

    // ── Центр подмен ────────────────────────────────────────────────────

    private val _replacementsOpen = MutableStateFlow(false)
    val replacementsOpen: StateFlow<Boolean> = _replacementsOpen.asStateFlow()

    private val _replacementFocus = MutableStateFlow<Track?>(null)
    val replacementFocus: StateFlow<Track?> = _replacementFocus.asStateFlow()

    /** Трек, из меню которого открыт центр подмен (для возврата назад). */
    private val _replacementsFromMenu = MutableStateFlow<Track?>(null)
    val replacementsFromMenu: StateFlow<Track?> = _replacementsFromMenu.asStateFlow()

    fun openReplacements(track: Track? = null, returnToMenu: Boolean = false) {
        _replacementFocus.value = track
        _replacementsFromMenu.value = if (returnToMenu) track else null
        _replacementsOpen.value = true
    }

    fun closeReplacements() {
        _replacementsOpen.value = false
        _replacementFocus.value = null
        _replacementsFromMenu.value = null
    }

    /** Назад из центра подмен: в контекстное меню трека, если он был открыт из него. */
    fun backFromReplacements() {
        val track = _replacementsFromMenu.value
        closeReplacements()
        if (track != null) openTrackMenu(track)
    }

    /** Все известные треки из очереди и загруженных списков. */
    private val replacementCatalog = combine(
        music.tracks,
        _playlistAllTracksFlow,
        _likedTracks,
        _dislikedTracks,
        _searchTracks,
        _detail,
        container.downloads.tracks,
    ) { values ->
        val map = LinkedHashMap<String, Track>()
        fun add(list: List<Track>) {
            for (track in list) map.putIfAbsent(track.id, track)
        }
        add(values[0] as List<Track>)
        add(values[1] as List<Track>)
        add(values[2] as List<Track>)
        add(values[3] as List<Track>)
        add(values[4] as List<Track>)
        add((values[5] as DetailState).tracks)
        for (record in values[6] as List<DownloadedTrack>) {
            map.putIfAbsent(
                record.id,
                Track(
                    id = record.id,
                    title = record.title,
                    durationMs = record.durationMs,
                    coverUri = record.coverUri,
                    artists = listOf(Artist(name = record.artists)),
                ),
            )
        }
        map
    }

    /** Список всех локальных подмен для центра подмен. */
    val replacementEntries: StateFlow<List<LocalReplacementEntry>> = combine(
        container.censor.tables,
        replacementCatalog,
    ) { tables, catalog ->
        val ids = LinkedHashSet<String>()
        ids += tables.track_spoofs.filterValues { it.hasReplacement }.keys
        ids += tables.tracks.map { it.id }
        ids.mapNotNull { idText ->
            val spoof = tables.track_spoofs[idText]
            val record = tables.tracks.firstOrNull { it.id == idText }
            val hasAudio = record?.hasAudio == true
            val hasException = record != null && !record.hasAudio
            if (!hasAudio && !hasException && spoof?.hasReplacement != true) return@mapNotNull null
            val base = catalog[idText] ?: Track(
                id = idText,
                title = spoof?.originalTitle ?: spoof?.title ?: "Трек $idText",
                artists = spoof?.originalArtists ?: spoof?.artists ?: emptyList(),
                coverUri = spoof?.originalCoverUri ?: spoof?.coverUri,
                available = true,
            )
            LocalReplacementEntry(
                track = music.spoofed(base) ?: base,
                hasAudio = hasAudio,
                hasTitle = spoof?.title != null,
                hasCover = spoof?.coverUri != null,
                hasException = hasException,
                remotePriority = record?.remoteFirst == true,
                originalTitle = spoof?.originalTitle,
                originalCoverUri = spoof?.originalCoverUri,
                unknown = catalog[idText] == null,
            )
        }.sortedBy { it.track.title.lowercase() }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private var searchJob: Job? = null

    /** Полный список треков открытого обычного плейлиста (для локальной пагинации). */
    private var playlistAllTracks: List<Track> = emptyList()
    /** Фоновая задача подгрузки обложек для плейлистов без собственной обложки. */
    private var coverFetchJob: Job? = null
    /** Упорядоченный список id лайков/дизлайков и сколько из них уже показано. */
    private var likedIdsOrdered: List<String> = emptyList()
    private var likedLoadedCount = 0
    private var dislikedIdsOrdered: List<String> = emptyList()
    private var dislikedLoadedCount = 0
    /** Защита от параллельного запуска полной догрузки лайков/дизлайков. */
    private var allTracksLoading = false

    init {
        viewModelScope.launch {
            music.init()
            refreshAuth()
            container.downloads.tracks.collectLatest { list ->
                _downloads.value = list
                _downloadsSize.value = container.downloads.totalSizeBytes()
            }
        }
        viewModelScope.launch {
            container.downloads.inProgress.collectLatest { _downloadsInProgress.value = it }
        }
        viewModelScope.launch {
            container.downloads.progress.collectLatest { progress ->
                // Агрегируем прогресс для UI: не чаще ~4 раз в секунду, даже
                // если параллельно качается несколько треков.
                val now = System.currentTimeMillis()
                if (progress.isEmpty() || now - lastProgressMirrorAt >= 250L) {
                    _downloadProgress.value = progress
                    lastProgressMirrorAt = now
                }
            }
        }
        // Флаги подмен зеркалим из настроек в движок цензуры.
        viewModelScope.launch {
            settings.flow.collect { config ->
                container.censor.bypassEnabled = config.censorshipBypassEnabled
                container.censor.remoteEnabled = config.censorshipRemoteEnabled
                container.censor.localEnabled = config.censorshipLocalEnabled
                container.censor.spoofDisabledTracks = config.spoofDisabledTrackIds
            }
        }
        // После возврата сети обновляем плейлисты и открытый экран.
        // Открытый плейлист обновляем без сброса списка на первые 50 треков:
        // иначе прокрутка «прыгает» на границу первой страницы.
        viewModelScope.launch {
            music.networkEvents.collect {
                loadPlaylists()
                _openedPlaylist.value?.takeIf { !it.isLiked }?.let { refreshOpenedPlaylistSilently(it.kind) }
            }
        }
        // Служебные сообщения репозитория (например, волна остановилась без сети).
        viewModelScope.launch {
            music.userMessages.collect { message -> _banner.value = message }
        }
    }

    // ── Авторизация ────────────────────────────────────────────────────

    fun refreshAuth() {
        _auth.value = _auth.value.copy(
            hasToken = tokenStore.hasToken,
            error = null,
        )
        if (tokenStore.hasToken) refreshAccountName()
    }

    /** Подгружает имя аккаунта: сначала из кэша, затем из /account/status. */
    private fun refreshAccountName() {
        viewModelScope.launch {
            val cached = runCatching { container.cache.account() }.getOrNull()
            if (!cached?.name.isNullOrBlank()) {
                _auth.value = _auth.value.copy(accountName = cached.name)
            }
            if (isOffline.value) return@launch
            val info = runCatching { container.api.accountInfo() }.getOrNull() ?: return@launch
            container.cache.saveAccount(info.uid, info.name)
            if (tokenStore.hasToken) {
                _auth.value = _auth.value.copy(accountName = info.name)
            }
        }
    }

    fun startLogin() {
        viewModelScope.launch {
            val code = container.deviceAuth.requestCode()
            if (code == null) {
                _auth.value = _auth.value.copy(error = "не удалось получить код для входа")
                return@launch
            }
            _auth.value = _auth.value.copy(deviceCode = code, waiting = true, error = null)
            val result = container.deviceAuth.awaitToken(code) { }
            when (result) {
                is DeviceAuth.PollResult.Success -> {
                    tokenStore.save(result.accessToken, result.refreshToken, result.expiresIn)
                    _auth.value = AuthState(hasToken = true, accountName = null)
                    refreshAccountName()
                    music.init()
                    loadPlaylists()
                }

                is DeviceAuth.PollResult.Failed -> {
                    _auth.value = _auth.value.copy(waiting = false, error = result.message)
                }

                is DeviceAuth.PollResult.Pending -> Unit
            }
        }
    }

    fun dismissLogin() {
        _auth.value = _auth.value.copy(deviceCode = null, waiting = false)
    }

    /** Вход по готовому OAuth-токену (перенос с другого клиента). */
    fun loginWithToken(token: String) = viewModelScope.launch {
        val trimmed = token.trim()
        if (trimmed.length < 20) {
            _auth.value = _auth.value.copy(error = "токен слишком короткий")
            return@launch
        }
        tokenStore.save(trimmed, null, 0)
        val info = kotlin.runCatching { container.api.accountInfo() }.getOrNull()
        if (info == null) {
            tokenStore.clear()
            _auth.value = _auth.value.copy(error = "токен не подошёл или истёк")
            return@launch
        }
        container.cache.saveAccount(info.uid, info.name)
        _auth.value = AuthState(hasToken = true, accountName = info.name)
        music.init()
        loadPlaylists()
    }

    fun logout() = viewModelScope.launch {
        tokenStore.clear()
        container.cache.clearAll()
        music.clearAccountState()
        _auth.value = AuthState()
        _playlists.value = emptyList()
        _likedTracks.value = emptyList()
        _dislikedTracks.value = emptyList()
        _yandexSettings.value = YandexSettingsState()
        _wizard.value = WizardState()
        closePlaylist()
    }

    // ── Настройки Яндекс Музыки ────────────────────────────────────────

    /** Загружает настройки аккаунта Яндекс Музыки (один раз или принудительно). */
    fun loadYandexSettings(force: Boolean = false) {
        val state = _yandexSettings.value
        if (!tokenStore.hasToken) return
        if (state.loading || state.saving) return
        if (!force && state.loaded) return
        _yandexSettings.value = state.copy(loading = true, error = null)
        viewModelScope.launch {
            val settings = runCatching { container.api.accountSettings() }.getOrNull()
            _yandexSettings.value = if (settings != null) {
                YandexSettingsState(loaded = true, settings = settings)
            } else {
                _yandexSettings.value.copy(
                    loading = false,
                    error = "Не удалось загрузить настройки Яндекс Музыки",
                )
            }
        }
    }

    /**
     * Меняет настройку «Меньше ИИ» или «Детский режим». Значение применяется
     * сразу, а при ошибке откатывается и показывается баннер.
     */
    private fun updateYandexSetting(
        name: String,
        value: Boolean,
        apply: (MusicAccountSettings, Boolean) -> MusicAccountSettings,
    ) {
        val current = _yandexSettings.value
        val settings = current.settings ?: return
        if (current.saving) return
        _yandexSettings.value = current.copy(settings = apply(settings, value), saving = true, error = null)
        viewModelScope.launch {
            val updated = runCatching { container.api.updateAccountSetting(name, value) }.getOrNull()
            val now = _yandexSettings.value
            if (updated != null) {
                _yandexSettings.value = now.copy(settings = updated, loaded = true, saving = false, error = null)
            } else {
                // Откат к состоянию до переключения.
                _yandexSettings.value = now.copy(settings = apply(now.settings ?: settings, !value), saving = false)
                _banner.value = "Не удалось сохранить настройку Яндекс Музыки"
            }
        }
    }

    fun setYandexAiReduction(enabled: Boolean) {
        val current = _yandexSettings.value
        val settings = current.settings ?: return
        if (current.saving || settings.aiContentReductionEnabled == enabled) return
        updateYandexSetting("aiContentReductionEnabled", enabled) { s, value ->
            s.copy(aiContentReductionEnabled = value)
        }
    }

    fun setYandexChildMode(enabled: Boolean) {
        val current = _yandexSettings.value
        val settings = current.settings ?: return
        if (current.saving || settings.childModEnabled == enabled) return
        updateYandexSetting("childModEnabled", enabled) { s, value -> s.copy(childModEnabled = value) }
    }

    // ── Мастер «Уточнить предпочтения» ───────────────────────────────

    fun openWizard() {
        _wizard.value = WizardState(open = true, genresLoading = true)
        viewModelScope.launch {
            val genres = runCatching { container.api.wizardGenres() }.getOrDefault(emptyList())
            val state = _wizard.value
            if (!state.open) return@launch
            _wizard.value = state.copy(
                genres = genres,
                genresLoading = false,
                error = if (genres.isEmpty()) "Не удалось загрузить жанры" else null,
            )
        }
    }

    fun closeWizard() {
        _wizard.value = WizardState()
    }

    /** Выбирает жанр и сразу подбирает исполнителей этого жанра. */
    fun selectWizardGenre(genre: String) {
        _wizard.value = _wizard.value.copy(
            step = 1,
            genre = genre,
            artists = emptyList(),
            artistsLoading = true,
            error = null,
        )
        loadWizardArtists(append = false)
    }

    fun wizardBackToGenres() {
        _wizard.value = _wizard.value.copy(step = 0, error = null)
    }

    /** Догружает следующую порцию исполнителей («Показать ещё»). */
    fun loadMoreWizardArtists() {
        val state = _wizard.value
        if (state.artistsLoading || state.finishing) return
        _wizard.value = state.copy(artistsLoading = true, error = null)
        loadWizardArtists(append = true)
    }

    private fun loadWizardArtists(append: Boolean) {
        val request = _wizard.value
        viewModelScope.launch {
            val more = runCatching {
                container.api.wizardArtists(
                    genre = request.genre,
                    showed = request.artists.map { it.id },
                    liked = request.liked.toList(),
                    unliked = request.unliked.toList(),
                )
            }.getOrDefault(emptyList())
            val state = _wizard.value
            if (!state.open || state.step != 1 || state.genre != request.genre) return@launch
            val known = state.artists.map { it.id }.toSet()
            val merged = if (append) {
                state.artists + more.filter { it.id !in known }
            } else {
                more.distinctBy { it.id }
            }
            _wizard.value = state.copy(
                artists = merged,
                artistsLoading = false,
                error = if (merged.isEmpty()) "Не удалось подобрать исполнителей" else null,
            )
        }
    }

    /** Отметка «нравится»: снимает «не нравится» с этого же артиста. */
    fun toggleWizardLiked(id: Long) {
        val state = _wizard.value
        if (state.finishing) return
        val liked = if (id in state.liked) state.liked - id else state.liked + id
        _wizard.value = state.copy(liked = liked, unliked = state.unliked - id)
    }

    /** Отметка «не нравится»: снимает «нравится» с этого же артиста. */
    fun toggleWizardUnliked(id: Long) {
        val state = _wizard.value
        if (state.finishing) return
        val unliked = if (id in state.unliked) state.unliked - id else state.unliked + id
        _wizard.value = state.copy(unliked = unliked, liked = state.liked - id)
    }

    /** Отправляет предпочтения (жанр + любимые/нелюбимые группы) в Яндекс. */
    fun finishWizard() {
        val state = _wizard.value
        if (state.finishing) return
        _wizard.value = state.copy(finishing = true, error = null)
        viewModelScope.launch {
            val ok = runCatching {
                container.api.wizardFinish(
                    genre = state.genre,
                    liked = state.liked.toList(),
                    unliked = state.unliked.toList(),
                )
            }.getOrDefault(false)
            if (ok) {
                _wizard.value = WizardState()
                _banner.value = "предпочтения учтены"
                // Мастер в Яндексе считается пройденным — обновляем настройки.
                loadYandexSettings(force = true)
            } else {
                _wizard.value = _wizard.value.copy(
                    finishing = false,
                    error = "Не удалось отправить предпочтения. Попробуйте ещё раз",
                )
            }
        }
    }

    // ── Коллекция (вкладка «Тренды») ───────────────────────────────────

    /** Загружает категорию коллекции, если она ещё не загружена. */
    fun ensureTrendsCategory(category: String) {
        val current = _trends.value.categories[category]
        if (current?.loaded == true || current?.loading == true) return
        updateTrendsCategory(category) { CollectionCategoryState(loading = true) }
        viewModelScope.launch {
            try {
                if (isOffline.value) {
                    updateTrendsCategory(category) {
                        CollectionCategoryState(error = "Нет подключения к интернету")
                    }
                    return@launch
                }
                val sections = loadTrendsCategory(category)
                if (sections.isEmpty()) {
                    updateTrendsCategory(category) {
                        CollectionCategoryState(error = "Не удалось загрузить раздел")
                    }
                } else {
                    updateTrendsCategory(category) {
                        CollectionCategoryState(sections = sections, loaded = true)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "trends($category) failed: ${error.message}")
                updateTrendsCategory(category) {
                    CollectionCategoryState(error = "Не удалось загрузить раздел")
                }
            }
        }
    }

    /** Повторная загрузка категории после ошибки. */
    fun retryTrendsCategory(category: String) {
        updateTrendsCategory(category) { CollectionCategoryState() }
        ensureTrendsCategory(category)
    }

    private fun updateTrendsCategory(
        category: String,
        transform: (CollectionCategoryState?) -> CollectionCategoryState,
    ) {
        val state = _trends.value
        val next = state.categories.toMutableMap()
        next[category] = transform(next[category])
        _trends.value = state.copy(categories = next)
    }

    private suspend fun trendsTabs(): List<LandingTab> {
        trendsMainTabs?.let { return it }
        val tabs = runCatching { container.api.landingMain() }.getOrNull().orEmpty()
        if (tabs.isNotEmpty()) trendsMainTabs = tabs
        return tabs
    }

    private suspend fun loadTrendsCategory(category: String): List<LandingSection> {
        return when (category) {
            LandingCategory.FOR_YOU, LandingCategory.TRENDS -> {
                val tab = trendsTabs().firstOrNull { it.id == category } ?: return emptyList()
                val sections = container.api.landingSections(tab.blocks)
                sections.firstOrNull { it.style == LandingSectionStyle.IN_STYLE }?.let(::updateInStyleLabel)
                sections
            }
            LandingCategory.NEW_RELEASES -> listOfNotNull(container.api.landingNewReleases())
            LandingCategory.IN_STYLE -> {
                val section = container.api.landingInStyle() ?: return emptyList()
                updateInStyleLabel(section)
                listOf(section)
            }
            LandingCategory.PREMIERE -> listOfNotNull(container.api.landingPremiere())
            LandingCategory.PERSONAL -> listOfNotNull(container.api.landingPersonalPlaylists())
            else -> emptyList()
        }
    }

    /** Подпись кнопки «В стиле …»: первые два автора из блока in-style. */
    private fun updateInStyleLabel(section: LandingSection) {
        val authors = section.groups.map { it.artist.name }.filter { it.isNotBlank() }
        if (authors.isEmpty()) return
        val label = "В стиле " + authors.take(2).joinToString(", ")
        if (_trends.value.inStyleLabel != label) {
            _trends.value = _trends.value.copy(inStyleLabel = label)
        }
    }

    /**
     * Открывает плейлист из коллекции: он может принадлежать другому
     * пользователю, поэтому треки запрашиваются по uid владельца.
     */
    fun openCollectionPlaylist(playlist: Playlist) {
        _fullscreen.value = false
        _playlistTracks.value = emptyList()
        _playlistAllTracksFlow.value = emptyList()
        _playlistHasMore.value = false
        _playlistLoadingMore.value = false
        playlistAllTracks = emptyList()
        likedIdsOrdered = emptyList()
        likedLoadedCount = 0
        dislikedIdsOrdered = emptyList()
        dislikedLoadedCount = 0
        allTracksLoaded = false
        allTracksLoading = false
        _openedPlaylist.value = playlist
        _playlistLoading.value = true
        viewModelScope.launch {
            val ownerUid = playlist.uid.takeIf { it != 0L } ?: accountUid() ?: 0L
            val detail = loadPlaylistDetail(ownerUid, playlist.kind)
            val stillOpen = _openedPlaylist.value
            if (stillOpen == null || stillOpen.kind != playlist.kind) {
                if (stillOpen == null) _playlistLoading.value = false
                return@launch
            }
            if (detail == null) {
                _playlistLoading.value = false
                _banner.value = "не удалось загрузить плейлист"
                return@launch
            }
            val all = spoofedAll(detail.tracks.mapNotNull { it.track }.distinctBy { it.id })
            playlistAllTracks = all
            _playlistAllTracksFlow.value = all
            _playlistTracks.value = all.take(50)
            _playlistHasMore.value = all.size > 50
            val coverUri = detail.coverUri ?: playlist.coverUri ?: all.firstNotNullOfOrNull { it.cover }
            _openedPlaylist.value = playlist.copy(
                uid = detail.owner?.uid?.takeIf { it != 0L } ?: ownerUid.takeIf { it != 0L } ?: playlist.uid,
                title = detail.title.ifBlank { playlist.title },
                description = detail.description ?: playlist.description,
                trackCount = detail.trackCount.takeIf { it > 0 } ?: all.size,
                owner = detail.owner ?: playlist.owner,
                cover = coverUri?.let { Cover(uri = it) } ?: playlist.cover,
            )
            _playlistLoading.value = false
        }
    }

    /** Воспроизведение плейлиста из коллекции по uid владельца. */
    fun playCollectionPlaylist(uid: Long, kind: Long) = viewModelScope.launch {
        music.playPlaylist(uid, kind)
    }

    fun playCollectionPlaylistShuffled(uid: Long, kind: Long) = viewModelScope.launch {
        music.setShuffle(true, reorder = false)
        music.playPlaylist(uid, kind)
    }

    /** Воспроизведение треков секции коллекции (премьера, чарт и т.п.). */
    fun playLandingTracks(
        tracks: List<Track>,
        startIndex: Int = 0,
        title: String,
        coverUri: String? = null,
        playlist: Playlist? = null,
    ) = viewModelScope.launch {
        if (tracks.isEmpty()) return@launch
        val uid = playlist?.uid ?: 0L
        val kind = playlist?.kind ?: 0L
        val context = if (kind != 0L) "playlist" else null
        val source = QueueSource(
            kind = if (kind != 0L) QueueKind.PLAYLIST else QueueKind.OTHER,
            title = title.ifBlank { "Коллекция" },
            subtitle = "${tracks.size} треков",
            coverUri = coverUri ?: tracks.firstOrNull()?.cover,
            context = context,
            contextItem = if (kind != 0L) "$uid:$kind" else null,
            playlistId = if (kind != 0L) "$uid:$kind" else null,
            from = if (kind != 0L) "desktop-playlist-playlist-default" else null,
        )
        music.playTracks(tracks = tracks, startIndex = startIndex, source = source)
    }

    // ── Воспроизведение ────────────────────────────────────────────────

    fun playWave() = viewModelScope.launch { music.startWave() }

    fun playPlaylist(kind: Long) = viewModelScope.launch {
        if (kind == Playlist.LIKED_KIND) {
            music.playLiked()
            return@launch
        }
        if (kind == Playlist.DISLIKED_KIND) {
            music.playDisliked()
            return@launch
        }
        val uid = accountUid()
        if (uid == null) {
            _banner.value = "нужен вход в аккаунт для воспроизведения плейлиста"
            return@launch
        }
        val ownerUid = playlistOwnerUid(kind, uid)
        val tracks = playlistAllTracks.ifEmpty {
            loadPlaylistDetail(ownerUid, kind)?.tracks?.mapNotNull { it.track }.orEmpty()
        }
        if (tracks.isEmpty()) {
            _banner.value = "плейлист пуст или недоступен"
            return@launch
        }
        // Порядок очереди собирает MusicRepository с учётом shuffle.
        music.playPlaylist(ownerUid, kind, preloadedTracks = tracks)
    }

    /** «Перемешать»: включаем режим и сразу запускаем плейлист в новом порядке. */
    fun playPlaylistShuffled(kind: Long) = viewModelScope.launch {
        music.setShuffle(true, reorder = false)
        playPlaylist(kind)
    }

    fun playTrackFromQueue(track: Track) {
        music.jumpTo(track.id)
    }

    fun toggleLike() {
        music.currentTrack.value?.let { toggleLike(it) }
    }

    fun toggleLike(track: Track) {
        val isLiked = music.likedIds.value.contains(track.id)
        if (isLiked && settingsState.value.confirmLikeDislike) {
            _ratingConfirmation.value = RatingConfirmation(track, RatingConfirmationAction.UNLIKE)
            return
        }
        applyLike(track)
    }

    private fun applyLike(track: Track) {
        // Обложка «Мне нравится» — последний добавленный трек, поэтому
        // обновляем её сразу, не дожидаясь перезагрузки списка плейлистов.
        val willLike = !music.likedIds.value.contains(track.id)
        music.toggleLike(track)
        if (willLike) updatePlaylistCover(Playlist.LIKED_KIND, track.cover)
    }

    fun toggleDislike() {
        music.currentTrack.value?.let { toggleDislike(it) }
    }

    fun toggleDislike(track: Track) {
        val isDisliked = music.dislikedIds.value.contains(track.id)
        if (!isDisliked && settingsState.value.confirmLikeDislike) {
            _ratingConfirmation.value = RatingConfirmation(track, RatingConfirmationAction.DISLIKE)
            return
        }
        applyDislike(track)
    }

    private fun applyDislike(track: Track) = music.toggleDislike(track)

    fun confirmRatingAction() {
        val pending = _ratingConfirmation.value ?: return
        _ratingConfirmation.value = null
        when (pending.action) {
            RatingConfirmationAction.UNLIKE -> applyLike(pending.track)
            RatingConfirmationAction.DISLIKE -> applyDislike(pending.track)
        }
    }

    fun dismissRatingConfirmation() {
        _ratingConfirmation.value = null
    }

    fun seekTo(positionMs: Long) = music.seekTo(positionMs)

    fun seekBy(deltaMs: Long) = music.seekBy(deltaMs)

    fun toggle() = music.toggle()

    fun next() = music.next()

    fun previous() = music.previous()
    fun hasPreviousTrack(): Boolean = music.hasPreviousTrack()

    fun toggleShuffle() = music.toggleShuffle()

    fun toggleRepeat() = music.toggleRepeat()

    fun setShuffle(enabled: Boolean) = music.setShuffle(enabled)

    fun openFullscreen() {
        _fullscreen.value = true
    }

    fun closeFullscreen() {
        _fullscreen.value = false
    }

    fun dismissBanner() {
        _banner.value = null
    }

    fun clearError() = music.clearError()

    private suspend fun accountUid(): Long? {
        if (!tokenStore.hasToken) return null
        container.cache.account()?.uid?.takeIf { it != 0L }?.let {
            if (_accountUid.value != it) _accountUid.value = it
            return it
        }
        if (isOffline.value) return null
        val uid = kotlin.runCatching { container.api.accountUid() }.getOrNull() ?: return null
        container.cache.saveAccount(uid)
        _accountUid.value = uid
        return uid
    }

    /**
     * Владелец плейлиста. Плейлисты из «коллекции» могут принадлежать другому
     * пользователю — запрашивать их нужно по uid владельца, иначе API отдаёт 404
     * и плейлист выглядит «незагружаемым».
     */
    private fun playlistOwnerUid(kind: Long, fallback: Long): Long =
        _playlists.value.firstOrNull { it.kind == kind }?.owner?.uid?.takeIf { it != 0L } ?: fallback

    private suspend fun loadPlaylistDetail(uid: Long, kind: Long): com.ymusicfree.data.PlaylistDetail? =
        try {
            container.api.playlist(uid, kind)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

    /** Обновляет обложку плейлиста в общем списке (например, после загрузки треков). */
    private fun updatePlaylistCover(kind: Long, coverUri: String?) {
        if (coverUri.isNullOrBlank()) return
        val playlists = _playlists.value
        val index = playlists.indexOfFirst { it.kind == kind }
        if (index < 0 || playlists[index].coverUri == coverUri) return
        val updated = playlists.toMutableList()
        updated[index] = updated[index].copy(cover = Cover(uri = coverUri))
        _playlists.value = updated
        viewModelScope.launch { container.cache.savePlaylists(updated) }
    }

    /**
     * Обложка «Мне нравится» — обложка последнего добавленного лайка.
     *
     * `likedIdsOrdered()` отдаёт id от новых к старым, а старый кэш треков
     * `likedTracks()` хранится в обратном порядке. Поэтому ищем трек по
     * первому id, а не берём `firstOrNull()` из кэша. Если самого нового
     * трека в кэше ещё нет — догружаем его с сервера.
     */
    private suspend fun resolveLikedCover(uid: Long, likedIds: List<String>): String? {
        val newestId = likedIds.firstOrNull()
        val cached = container.cache.likedTracks()
        if (newestId != null) {
            val cachedNewest = cached.firstOrNull { it.id == newestId }
            cachedNewest?.cover?.takeIf { it.isNotBlank() }?.let { return it }
            if (!isOffline.value) {
                val fetched = runCatching {
                    container.api.likedTracksByIds(uid, listOf(newestId))
                }.getOrDefault(emptyList()).firstOrNull()
                if (fetched != null) {
                    container.cache.mergeLikedTracks(listOf(fetched))
                    fetched.cover?.takeIf { it.isNotBlank() }?.let { return it }
                }
            }
        }
        // У самого нового трека может не быть обложки — берём ближайший.
        return cached.asReversed().firstNotNullOfOrNull {
            it.cover?.takeIf { cover -> cover.isNotBlank() }
        }
    }

    /** Подтягивает обложку «Мне нравится» из кэша, не ходя в сеть. */
    private suspend fun patchLikedCoverFromCache() {
        if (_playlists.value.none { it.kind == Playlist.LIKED_KIND }) return
        val newestId = container.cache.likedIds().firstOrNull() ?: return
        val cached = container.cache.likedTracks()
        val cover = cached.firstOrNull { it.id == newestId }
            ?.cover
            ?.takeIf { it.isNotBlank() }
            ?: cached.asReversed().firstNotNullOfOrNull {
                it.cover?.takeIf { value -> value.isNotBlank() }
            }
            ?: return
        updatePlaylistCover(Playlist.LIKED_KIND, cover)
    }

    /**
     * Догружает обложки плейлистов, у которых нет собственной.
     *
     * Сначала пробуем кэш треков (мгновенно), затем — полный ответ API.
     * Параллельность ограничена двумя запросами, чтобы не грузить сеть
     * и не мешать прокрутке списка.
     */
    private fun enrichPlaylistCovers(uid: Long, playlists: List<Playlist>) {
        coverFetchJob?.cancel()
        val missing = playlists.filter { !it.isVirtual && it.coverUri == null }
        if (missing.isEmpty() || isOffline.value) return
        coverFetchJob = viewModelScope.launch {
            for (batch in missing.chunked(2)) {
                val found = coroutineScope {
                    batch.map { playlist ->
                        async {
                            val cachedCover = container.cache.playlistTracks(playlist.kind)
                                .firstOrNull()?.cover
                            if (cachedCover != null) return@async playlist.kind to cachedCover

                            val owner = playlist.owner?.uid?.takeIf { it != 0L } ?: uid
                            val detail = loadPlaylistDetail(owner, playlist.kind) ?: return@async null
                            val all = detail.tracks.mapNotNull { it.track }.distinctBy { it.id }
                            if (all.isNotEmpty()) container.cache.savePlaylistTracks(playlist.kind, all)
                            val cover = detail.coverUri ?: all.firstNotNullOfOrNull { it.cover }
                            if (cover != null) playlist.kind to cover else null
                        }
                    }.mapNotNull { it.await() }.toMap()
                }
                if (found.isNotEmpty()) {
                    val updated = _playlists.value.map { playlist ->
                        found[playlist.kind]?.let { cover ->
                            playlist.copy(cover = Cover(uri = cover))
                        } ?: playlist
                    }
                    _playlists.value = updated
                    container.cache.savePlaylists(updated)
                }
                delay(120)
            }
        }
    }

    // ── Плейлисты ──────────────────────────────────────────────────────

    fun loadPlaylists() = viewModelScope.launch {
        Log.d(TAG, "loadPlaylists() start")
        // Сначала показываем кэш — экран не пустует даже при плохом соединении.
        val cachedList = container.cache.playlists()
        Log.d(TAG, "loadPlaylists() cached=${cachedList.size}")
        if (cachedList.isNotEmpty()) {
            _playlists.value = cachedList
            // Даже офлайн обложка «Мне нравится» должна показывать последний
            // добавленный трек, а не первый из старого кэша.
            patchLikedCoverFromCache()
        }
        if (isOffline.value) {
            Log.d(TAG, "loadPlaylists() offline, returning")
            return@launch
        }

        val uid = accountUid() ?: run {
            if (_playlists.value.isEmpty()) _banner.value = "нужен вход в аккаунт"
            return@launch
        }
        Log.d(TAG, "loadPlaylists() uid=$uid")
        ensureCollectionLikes()
        _playlistsLoading.value = true
        try {
            val real = kotlin.runCatching { container.api.playlists(uid) }.getOrDefault(emptyList())
            val likedIds = music.likedIdsOrdered(refresh = false)
            // Порядок id — от новых к старым, поэтому обложку берём у первого.
            // В старом кэше треков порядок обратный, из-за чего годами
            // показывалась обложка самого старого лайка.
            val likedCover = resolveLikedCover(uid, likedIds)
            val cachedLikedUuid = cachedList.firstOrNull { it.isLiked }?.playlistUuid
            val likedUuid = cachedLikedUuid ?: runCatching {
                container.api.playlist(uid, Playlist.LIKED_SERVER_KIND)?.playlistUuid
            }.getOrNull()
            val likedPlaylist = Playlist(
                kind = Playlist.LIKED_KIND,
                uid = uid,
                title = "Мне нравится",
                playlistUuid = likedUuid,
                description = "Все треки, которые вы лайкнули",
                trackCount = likedIds.size,
                cover = likedCover?.let { Cover(uri = it) },
            )
            val dislikedIds = music.dislikedIdsOrdered(refresh = false)
            val dislikedPreview = container.cache.dislikedTracks().firstOrNull()
            val dislikedPlaylist = Playlist(
                kind = Playlist.DISLIKED_KIND,
                uid = uid,
                title = "Мои дизлайки",
                description = "Треки, которые вы дизлайкнули",
                trackCount = dislikedIds.size,
                cover = dislikedPreview?.cover?.let { Cover(uri = it) },
            )
            val cachedHistory = container.cache.history()
            val historyCover = cachedHistory.asSequence()
                .flatMap { it.sessions.asSequence() }
                .mapNotNull { it.coverUri ?: it.resolvedTracks.firstOrNull()?.cover }
                .firstOrNull()
            val historyPlaylist = Playlist(
                kind = Playlist.HISTORY_KIND,
                uid = uid,
                title = "История",
                description = "Недавно прослушанное",
                trackCount = cachedHistory.sumOf { it.trackCount },
                cover = historyCover?.let { Cover(uri = it) },
            )
            // Сохраняем уже найденные обложки: сервер не отдаёт `cover` для
            // автоматических обложек, но мы могли получить её из треков раньше.
            val cachedCovers = cachedList.associate { it.kind to it.coverUri }
            val withCovers = real.map { playlist ->
                if (playlist.coverUri == null) {
                    cachedCovers[playlist.kind]?.let { playlist.copy(cover = Cover(uri = it)) } ?: playlist
                } else {
                    playlist
                }
            }
            val list = listOf(likedPlaylist, historyPlaylist) + withCovers
            // Добавляем виртуальный плейлист «Скачанные».
            val downloadsEntry = Playlist(
                kind = Playlist.DOWNLOADS_KIND,
                uid = 0,
                title = "Скачанные",
                description = "${container.downloads.tracks.value.size} треков на устройстве",
                trackCount = container.downloads.tracks.value.size,
            )
            // Отображаемый порядок: лайки и история → пользовательские
            // плейлисты → «Скачанные» → «Мои дизлайки» (последними).
            val listWithDownloads = list + downloadsEntry + dislikedPlaylist
            _playlists.value = listWithDownloads
            container.cache.savePlaylists(listWithDownloads)
            enrichPlaylistCovers(uid, list)
            Log.d(TAG, "loadPlaylists() total=${listWithDownloads.size}")
        } finally {
            _playlistsLoading.value = false
        }
    }

    /** Загружает лайкнутые чужие плейлисты («Вам понравилось» из коллекции). */
    fun loadLikedPlaylists() = viewModelScope.launch {
        try {
            val list = runCatching { container.api.likedPlaylists() }.getOrDefault(emptyList())
            _likedPlaylists.value = list
        } catch (_: Exception) {
            _likedPlaylists.value = emptyList()
        }
    }

    /**
     * Лайкает/снятие лайка с чужого плейлиста. `ownerUid` — uid владельца плейлиста
     * (из объекта плейлиста), `kind` — его kind.
     */
    fun toggleLikePlaylist(playlist: Playlist) = viewModelScope.launch {
        val meUid = accountUid() ?: return@launch
        val isLikedNow = playlist.likedByMe
        val ok = if (isLikedNow) {
            container.api.unlikePlaylist(meUid, playlist.uid, playlist.kind)
        } else {
            container.api.likePlaylist(meUid, playlist.uid, playlist.kind)
        }
        if (!ok) {
            _banner.value = "не удалось изменить лайк плейлиста"
            return@launch
        }
        // Обновляем локально без перезагрузки whole списка.
        val updated = _likedPlaylists.value.map { p ->
            if (p.kind == playlist.kind && p.uid == playlist.uid) {
                p.copy(likedByMe = !isLikedNow)
            } else p
        }
        _likedPlaylists.value = updated
        // Если этот плейлист сейчас открыт, сразу обновляем сердечко на странице.
        _openedPlaylist.value?.let { opened ->
            if (opened.kind == playlist.kind && opened.uid == playlist.uid) {
                _openedPlaylist.value = opened.copy(likedByMe = !isLikedNow)
            }
        }
        loadLikedPlaylists()
    }

    /** Однократно подгружает лайкнутые альбомы/исполнителей для отображения сердечек. */
    private fun ensureCollectionLikes() {
        if (collectionLikesLoaded) return
        collectionLikesLoaded = true
        viewModelScope.launch {
            val likes = runCatching { container.api.collectionLikes() }.getOrNull()
            if (likes == null) {
                // Не сбрасываем флаг навсегда: при следующем открытии попробуем снова.
                collectionLikesLoaded = false
                return@launch
            }
            _likedAlbumIds.value = likes.first
            _likedArtistIds.value = likes.second
        }
    }

    /** Лайк/снятие лайка с альбома. */
    fun toggleAlbumLike(album: Album) = viewModelScope.launch {
        val albumId = album.id
        if (albumId <= 0L) return@launch
        val meUid = accountUid() ?: run {
            _banner.value = "нужен вход в аккаунт"
            return@launch
        }
        val wasLiked = albumId in _likedAlbumIds.value
        val ok = if (wasLiked) {
            container.api.unlikeAlbum(meUid, albumId)
        } else {
            container.api.likeAlbum(meUid, albumId)
        }
        if (!ok) {
            _banner.value = "не удалось изменить лайк альбома"
            return@launch
        }
        _likedAlbumIds.value = if (wasLiked) {
            _likedAlbumIds.value - albumId
        } else {
            _likedAlbumIds.value + albumId
        }
    }

    /** Лайк/снятие лайка с исполнителя. */
    fun toggleArtistLike(artistId: Long) = viewModelScope.launch {
        if (artistId <= 0L) return@launch
        val meUid = accountUid() ?: run {
            _banner.value = "нужен вход в аккаунт"
            return@launch
        }
        val wasLiked = artistId in _likedArtistIds.value
        val ok = if (wasLiked) {
            container.api.unlikeArtist(meUid, artistId)
        } else {
            container.api.likeArtist(meUid, artistId)
        }
        if (!ok) {
            _banner.value = "не удалось изменить лайк исполнителя"
            return@launch
        }
        _likedArtistIds.value = if (wasLiked) {
            _likedArtistIds.value - artistId
        } else {
            _likedArtistIds.value + artistId
        }
    }

    // ── История прослушиваний ──────────────────────────────────────────

    fun openHistory() {
        if (!_history.value.open) {
            _history.value = _history.value.copy(open = true, error = null)
        }
        // Всегда обновляем: новый трек, сыгранный только что, должен появиться
        // при повторном открытии истории.
        loadHistory()
    }

    fun closeHistory() {
        _history.value = _history.value.copy(open = false)
    }

    fun refreshHistory() = loadHistory()

    private fun loadHistory() = viewModelScope.launch {
        if (_history.value.loading) return@launch
        _history.value = _history.value.copy(loading = true, error = null)
        try {
            if (_history.value.days.isEmpty()) {
                val cached = container.cache.history()
                if (cached.isNotEmpty()) {
                    _history.value = _history.value.copy(
                        days = cached,
                        selectedDate = cached.firstOrNull()?.date,
                    )
                }
            }
            if (isOffline.value) {
                if (_history.value.days.isEmpty()) {
                    _history.value = _history.value.copy(error = "история недоступна без сети")
                }
                return@launch
            }

            val fresh = runCatching { container.api.musicHistory() }.getOrNull()
            if (fresh == null) {
                _history.value = _history.value.copy(error = "не удалось загрузить историю")
                return@launch
            }
            if (fresh.isEmpty()) {
                _history.value = _history.value.copy(days = emptyList(), selectedDate = null)
                container.cache.saveHistory(emptyList())
                return@launch
            }
            val merged = com.ymusicfree.data.HistoryWindow.filter(
                mergeHistoryDays(fresh, _history.value.days),
            )
            val selected = _history.value.selectedDate
                ?.takeIf { date -> merged.any { it.date == date } }
                ?: merged.firstOrNull()?.date
            _history.value = _history.value.copy(days = merged, selectedDate = selected)
            container.cache.saveHistory(merged)
            resolveHistoryDate(selected)
        } finally {
            _history.value = _history.value.copy(loading = false)
        }
    }

    fun selectHistoryDate(date: String) {
        if (_history.value.selectedDate == date) return
        _history.value = _history.value.copy(selectedDate = date)
        resolveHistoryDate(date)
    }

    /** Повторная попытка догрузить треки выбранной даты. */
    fun retryHistoryDate() {
        resolveHistoryDate(_history.value.selectedDate)
    }

    /** Догружает полные модели выбранной даты и обновляет состояние. */
    private fun resolveHistoryDate(date: String?) = viewModelScope.launch {
        if (date == null || isOffline.value) return@launch
        if (_history.value.resolvingDate == date) return@launch
        val day = _history.value.days.firstOrNull { it.date == date } ?: return@launch
        if (!day.needsResolution) return@launch

        _history.value = _history.value.copy(resolvingDate = date)
        try {
            val resolved = runCatching { container.api.resolveHistoryDay(day) }.getOrNull()
                ?: return@launch
            val current = _history.value
            val currentDay = current.days.firstOrNull { it.date == date } ?: return@launch
            val merged = mergeResolvedDay(currentDay, resolved)
            val days = current.days.map { if (it.date == date) merged else it }
            _history.value = _history.value.copy(days = days)
            container.cache.saveHistory(days)
        } finally {
            if (_history.value.resolvingDate == date) {
                _history.value = _history.value.copy(resolvingDate = null)
            }
        }
    }

    /** Сохраняет уже догруженные метаданные при обновлении вкладок с сервера. */
    private fun mergeHistoryDays(
        fresh: List<HistoryDay>,
        previous: List<HistoryDay>,
    ): List<HistoryDay> {
        if (previous.isEmpty()) return fresh
        val byDate = previous.associateBy { it.date }
        return fresh.map { day -> mergeCachedHistoryDay(byDate[day.date], day) }
    }

    private fun mergeCachedHistoryDay(previous: HistoryDay?, fresh: HistoryDay): HistoryDay {
        if (previous == null) return fresh
        return fresh.copy(
            sessions = fresh.sessions.mapIndexed { index, session ->
                val old = previous.sessions.getOrNull(index)
                    ?.takeIf { it.type == session.type } ?: return@mapIndexed session
                val oldTracks = old.tracks.mapNotNull { ref ->
                    ref.track?.let { ref.trackId to it }
                }.toMap()
                session.copy(
                    title = session.title.ifBlank { old.title },
                    subtitle = session.subtitle ?: old.subtitle,
                    coverUri = session.coverUri ?: old.coverUri,
                    tracks = session.tracks.map { ref ->
                        ref.copy(track = ref.track ?: oldTracks[ref.trackId])
                    },
                )
            },
        )
    }

    /** Переносит догруженные треки в актуальную (возможно, уже обновлённую) вкладку. */
    private fun mergeResolvedDay(current: HistoryDay, resolved: HistoryDay): HistoryDay =
        current.copy(
            sessions = current.sessions.mapIndexed { index, session ->
                val resolvedSession = resolved.sessions.getOrNull(index)
                    ?.takeIf { it.type == session.type } ?: return@mapIndexed session
                val byId = resolvedSession.tracks.mapNotNull { ref ->
                    ref.track?.let { ref.trackId to it }
                }.toMap()
                session.copy(
                    title = session.title.ifBlank { resolvedSession.title },
                    subtitle = session.subtitle ?: resolvedSession.subtitle,
                    coverUri = session.coverUri ?: resolvedSession.coverUri,
                    tracks = session.tracks.map { ref ->
                        ref.copy(track = ref.track ?: byId[ref.trackId])
                    },
                )
            },
        )

    /**
     * Играет сессию истории: очередь — её треки, подпись — источник и дата.
     */
    fun playHistorySession(date: String, sessionIndex: Int, startIndex: Int = 0) =
        viewModelScope.launch {
            val day = _history.value.days.firstOrNull { it.date == date } ?: return@launch
            val session = day.sessions.getOrNull(sessionIndex) ?: return@launch
            val tracks = session.resolvedTracks
            if (tracks.isEmpty()) {
                _banner.value = "треки истории ещё загружаются"
                return@launch
            }
            val kind = when (session.type) {
                "playlist" -> QueueKind.PLAYLIST
                "wave" -> QueueKind.WAVE
                "search" -> QueueKind.SEARCH
                else -> QueueKind.OTHER
            }
            val title = when {
                session.title.isNotBlank() -> session.title
                session.type == "wave" -> "Волна"
                session.type == "playlist" -> "Плейлист"
                session.type == "search" -> "Поиск"
                else -> "История"
            }
            val playlistItem = if (session.type == "playlist") {
                session.contextUid?.takeIf { it != 0L }
                    ?.let { uid -> session.contextKind?.let { "$uid:$it" } }
            } else {
                null
            }
            val waveItem = if (session.type == "wave") {
                session.contextSeeds.joinToString(",").takeIf { it.isNotBlank() }
            } else {
                null
            }
            val contextItem = playlistItem ?: waveItem
            val context = when {
                playlistItem != null -> "playlist"
                waveItem != null -> "radio"
                session.type == "search" -> "search"
                else -> "other"
            }
            music.playTracks(
                tracks = tracks,
                startIndex = startIndex.coerceIn(0, tracks.lastIndex),
                source = QueueSource(
                    kind = kind,
                    title = title,
                    subtitle = "История · $date",
                    coverUri = session.coverUri ?: tracks.firstOrNull()?.cover,
                    context = context,
                    contextItem = contextItem,
                    playlistId = playlistItem,
                    from = when (context) {
                        "radio" -> "desktop-sidebar-radio-default"
                        "search" -> "desktop-search-search-default"
                        else -> "desktop-playlist-playlist-default"
                    },
                ),
                keepStart = true,
            )
        }

    /** Создаёт новый плейлист с указанным названием. */
    fun createPlaylist(title: String) = viewModelScope.launch {
        Log.d(TAG, "createPlaylist(title=$title) start")
        val uid = accountUid() ?: run {
            _banner.value = "нужен вход в аккаунт"
            Log.d(TAG, "createPlaylist() no uid")
            return@launch
        }
        Log.d(TAG, "createPlaylist() uid=$uid")
        val created = kotlin.runCatching { container.api.playlistCreate(uid, title) }.getOrNull()
            ?: run { _banner.value = "не удалось создать плейлист"; Log.d(TAG, "createPlaylist() failed"); return@launch }
        Log.d(TAG, "createPlaylist() kind=${created.kind}")
        val newPlaylist = created.copy(
            uid = created.uid.takeIf { it != 0L } ?: uid,
            title = created.title.ifBlank { title },
            description = created.description ?: "",
            visibility = created.visibility ?: "public",
        )
        val updated = _playlists.value.filterNot { it.kind == newPlaylist.kind } + newPlaylist
        _playlists.value = updated
        container.cache.savePlaylists(updated)
        _banner.value = "плейлист «${newPlaylist.title}» создан"
    }

    /** Обновляет плейлист в списке, в открытом экране и в кэше. */
    private suspend fun applyPlaylistUpdate(updated: Playlist, kind: Long) {
        val merged = _playlists.value.map { current ->
            if (current.kind != kind) current else current.copy(
                title = updated.title.ifBlank { current.title },
                description = updated.description ?: current.description,
                trackCount = if (updated.trackCount > 0) updated.trackCount else current.trackCount,
                revision = if (updated.revision > 0) updated.revision else current.revision,
                visibility = updated.visibility ?: current.visibility,
                cover = updated.cover ?: current.cover,
                ogImage = updated.ogImage ?: current.ogImage,
                image = updated.image ?: current.image,
                owner = updated.owner ?: current.owner,
            )
        }
        _playlists.value = merged
        container.cache.savePlaylists(merged)
        val opened = _openedPlaylist.value
        if (opened != null && opened.kind == kind) {
            _openedPlaylist.value = merged.firstOrNull { it.kind == kind } ?: opened
        }
    }

    /**
     * Меняет название, описание и приватность плейлиста.
     *
     * Яндекс принимает их тремя отдельными POST-запросами с параметром
     * `value` в строке запроса (name, description, visibility).
     */
    fun updatePlaylistDetails(
        kind: Long,
        title: String,
        description: String,
        isPrivate: Boolean,
    ) = viewModelScope.launch {
        val uid = accountUid() ?: run {
            _banner.value = "нужен вход в аккаунт"
            return@launch
        }
        val current = _openedPlaylist.value?.takeIf { it.kind == kind }
            ?: _playlists.value.firstOrNull { it.kind == kind }
        val newTitle = title.trim()
        var last: Playlist? = null
        if (newTitle.isNotEmpty() && newTitle != current?.title) {
            val renamed = runCatching { container.api.playlistRename(uid, kind, newTitle) }.getOrNull()
            if (renamed == null) {
                _banner.value = "не удалось переименовать плейлист"
                return@launch
            }
            last = renamed
        }
        if (description != (current?.description ?: "")) {
            val described = runCatching { container.api.playlistSetDescription(uid, kind, description) }.getOrNull()
            if (described == null) {
                last?.let { applyPlaylistUpdate(it, kind) }
                _banner.value = "не удалось изменить описание"
                return@launch
            }
            last = described
        }
        val wasPrivate = current?.visibility == "private"
        if (isPrivate != wasPrivate) {
            val visible = runCatching { container.api.playlistSetVisibility(uid, kind, isPrivate) }.getOrNull()
            if (visible == null) {
                last?.let { applyPlaylistUpdate(it, kind) }
                _banner.value = "не удалось изменить приватность"
                return@launch
            }
            last = visible
        }
        if (last != null) {
            // Последний ответ содержит уже все изменения.
            val merged = last.copy(
                title = newTitle.ifBlank { last.title },
                description = description,
                visibility = if (isPrivate) "private" else "public",
                cover = last.cover ?: current?.cover,
            )
            applyPlaylistUpdate(merged, kind)
            _banner.value = "плейлист обновлён"
        }
    }

    /** Меняет приватность своего плейлиста. */
    fun updatePlaylistVisibility(kind: Long, isPrivate: Boolean) = viewModelScope.launch {
        val uid = accountUid() ?: run {
            _banner.value = "нужен вход в аккаунт"
            return@launch
        }
        val current = _openedPlaylist.value?.takeIf { it.kind == kind }
            ?: _playlists.value.firstOrNull { it.kind == kind } ?: return@launch
        val visible = runCatching { container.api.playlistSetVisibility(uid, kind, isPrivate) }.getOrNull()
        if (visible == null) {
            _banner.value = "не удалось изменить приватность"
            return@launch
        }
        applyPlaylistUpdate(visible.copy(
            title = current.title,
            description = current.description ?: "",
            visibility = if (isPrivate) "private" else "public",
            cover = visible.cover ?: current.cover,
        ), kind)
        _banner.value = if (isPrivate) "плейлист стал приватным" else "плейлист стал публичным"
    }

    /** Загружает новую обложку плейлиста из локального файла. */
    fun uploadPlaylistCover(kind: Long, source: File) = viewModelScope.launch {
        val uid = accountUid() ?: run {
            _banner.value = "нужен вход в аккаунт"
            return@launch
        }
        val bytes = runCatching { source.readBytes() }.getOrNull() ?: run {
            _banner.value = "не удалось прочитать изображение"
            return@launch
        }
        val name = source.name.ifBlank { "cover.jpg" }
        val mime = when (name.substringAfterLast('.', "").lowercase()) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            else -> "image/jpeg"
        }
        val updated = runCatching {
            container.api.playlistUploadCover(uid, kind, bytes, name, mime)
        }.getOrNull()
        if (updated == null) {
            _banner.value = "не удалось загрузить обложку"
            return@launch
        }
        applyPlaylistUpdate(updated, kind)
        _banner.value = "обложка плейлиста обновлена"
    }

    /** Удаляет плейлист с окном подтверждения (вызывающий код показывает диалог). */
    fun deletePlaylist(kind: Long) = viewModelScope.launch {
        val uid = accountUid() ?: run {
            _banner.value = "нужен вход в аккаунт"
            return@launch
        }
        val ok = kotlin.runCatching { container.api.playlistDelete(uid, kind) }.getOrDefault(false)
        if (!ok) {
            _banner.value = "не удалось удалить плейлист"
            return@launch
        }
        val updated = _playlists.value.filter { it.kind != kind }
        _playlists.value = updated
        container.cache.savePlaylists(updated)
        if (_openedPlaylist.value?.kind == kind) closePlaylist()
        _banner.value = "плейлист удалён"
        Log.d(TAG, "deletePlaylist(kind=$kind) done")
    }

    /** Открывает плейлист и загружает первую страницу треков. */
    fun openPlaylist(kind: Long) {
        if (kind == Playlist.HISTORY_KIND) {
            openHistory()
            return
        }
        Log.d(TAG, "openPlaylist(kind=$kind) start")
        val playlist = _playlists.value.firstOrNull { it.kind == kind } ?: run {
            Log.d(TAG, "openPlaylist(kind=$kind) playlist not found")
            return
        }
        Log.d(TAG, "openPlaylist(kind=$kind) title=${playlist.title}")
        _openedPlaylist.value = playlist
        _playlistTracks.value = emptyList()
        _playlistHasMore.value = false
        playlistAllTracks = emptyList()
        likedIdsOrdered = emptyList()
        likedLoadedCount = 0
        dislikedIdsOrdered = emptyList()
        dislikedLoadedCount = 0
        allTracksLoaded = false
        if (kind == Playlist.DOWNLOADS_KIND) {
            loadDownloadsPlaylist()
        } else {
            loadPlaylistTracks(kind)
        }
    }

    private fun loadDownloadsPlaylist() {
        Log.d(TAG, "loadDownloadsPlaylist() start")
        val downloaded = container.downloads.tracks.value
        Log.d(TAG, "loadDownloadsPlaylist() downloaded=${downloaded.size}")
        val tracks = downloaded.map { record ->
            spoofed(Track(
                id = record.id,
                title = record.title,
                durationMs = record.durationMs,
                coverUri = record.coverUri,
                artists = listOf(Artist(name = record.artists)),
            ))
        }
        playlistAllTracks = tracks
        _playlistAllTracksFlow.value = tracks
        _playlistTracks.value = tracks.take(50)
        _playlistHasMore.value = tracks.size > 50
        _openedPlaylist.value = Playlist(
            kind = Playlist.DOWNLOADS_KIND,
            uid = 0,
            title = "Скачанные",
            description = "${tracks.size} треков на устройстве",
            trackCount = tracks.size,
        )
    }

    /** Применяет локальные/удалённые подмены к треку для отображения в списках. */
    private fun spoofed(track: Track): Track = music.spoofed(track)

    private fun spoofedAll(tracks: List<Track>): List<Track> = tracks.map(::spoofed)

    fun loadPlaylistTracks(kind: Long) = viewModelScope.launch {
        Log.d(TAG, "loadPlaylistTracks(kind=$kind) start")
        _playlistLoading.value = true
        _playlistHasMore.value = false
        try {
            if (kind == Playlist.LIKED_KIND) {
                loadLikedFirstPage()
            } else if (kind == Playlist.DISLIKED_KIND) {
                loadDislikedFirstPage()
            } else if (kind == Playlist.DOWNLOADS_KIND) {
                loadDownloadsPlaylist()
            } else {
                loadNormalPlaylistFirstPage(kind)
            }
        } finally {
            _playlistLoading.value = false
        }
    }

    /** Догружает ВСЕ остальные треки плейлиста при начале поиска, чтобы поиск работал моментально. */
    fun loadAllTracksForSearch(kind: Long) = viewModelScope.launch {
        if (kind == Playlist.LIKED_KIND || kind == Playlist.DISLIKED_KIND) {
            val total = if (kind == Playlist.LIKED_KIND) {
                likedIdsOrdered.size
            } else {
                dislikedIdsOrdered.size
            }
            // Если все треки уже загружены, не делаем ничего
            if (playlistAllTracks.size >= total) {
                Log.d(TAG, "loadAllTracksForSearch: already loaded ${playlistAllTracks.size} tracks, skipping")
                return@launch
            }
            // Защита от параллельного запуска: поиск вызывает догрузку на
            // каждое изменение запроса, и два одновременных прохода могли
            // добавить одни и те же чанки дважды.
            if (allTracksLoading) return@launch
            allTracksLoading = true
            try {
                if (kind == Playlist.LIKED_KIND) loadAllLikedTracks() else loadAllDislikedTracks()
            } finally {
                allTracksLoading = false
            }
        } else {
            // Для обычных плейлистов догружаем все треки из API, если они ещё не загружены.
            if (_playlistHasMore.value && !_playlistLoadingMore.value) {
                loadMorePlaylistTracks()
            }
        }
    }

    private suspend fun loadAllLikedTracks() {
        val uid = accountUid() ?: return
        val remainingIds = likedIdsOrdered.drop(likedLoadedCount)
        if (remainingIds.isEmpty()) return
        if (allTracksLoaded) {
            Log.d(TAG, "loadAllLikedTracks: all tracks already loaded, skipping")
            return
        }
        allTracksLoaded = true
        Log.d(TAG, "loadAllLikedTracks: loading ${remainingIds.size} remaining tracks")

        // Грузим чанками по 50 — API не принимает больше ID за один запрос.
        // Загружаем чанки параллельно без задержек — как в десктопном клиенте.
        val batches = remainingIds.chunked(50)
        val results = coroutineScope {
            batches.map { batch ->
                async {
                    kotlin.runCatching { container.api.tracks(batch) }.getOrDefault(emptyList())
                }
            }.map { it.await() }
        }
        val allFetchedRaw = results.flatten()
        if (allFetchedRaw.isNotEmpty()) {
            container.cache.mergeLikedTracks(allFetchedRaw)
            val allFetched = spoofedAll(allFetchedRaw)
            // API может вернуть один и тот же трек в разных чанках или в
            // неожиданном порядке — склеиваем без дублей, иначе в списке
            // «Мне нравится» и в очереди появлялись копии.
            playlistAllTracks = mergeTracks(playlistAllTracks, allFetched)
            _playlistAllTracksFlow.value = playlistAllTracks
            _playlistTracks.value = mergeTracks(_playlistTracks.value, allFetched)
            _likedTracks.value = mergeTracks(_likedTracks.value, allFetched)
            likedLoadedCount = likedIdsOrdered.size
            _playlistHasMore.value = false
        } else {
            // Сеть/API не ответили — разрешаем повторную попытку при следующем поиске.
            allTracksLoaded = false
        }
        Log.d(TAG, "loadAllLikedTracks: done, total=${playlistAllTracks.size}")
    }

    private suspend fun loadAllDislikedTracks() {
        val uid = accountUid() ?: return
        val remainingIds = dislikedIdsOrdered.drop(dislikedLoadedCount)
        if (remainingIds.isEmpty()) return
        if (allTracksLoaded) {
            Log.d(TAG, "loadAllDislikedTracks: all tracks already loaded, skipping")
            return
        }
        allTracksLoaded = true
        Log.d(TAG, "loadAllDislikedTracks: loading ${remainingIds.size} remaining tracks")

        // Грузим чанками по 50 — API не принимает больше ID за один запрос.
        val batches = remainingIds.chunked(50)
        val results = coroutineScope {
            batches.map { batch ->
                async {
                    kotlin.runCatching { container.api.dislikedTracksByIds(uid, batch) }
                        .getOrDefault(emptyList())
                }
            }.map { it.await() }
        }
        val allFetchedRaw = results.flatten()
        if (allFetchedRaw.isNotEmpty()) {
            container.cache.mergeDislikedTracks(allFetchedRaw)
            val allFetched = spoofedAll(allFetchedRaw)
            playlistAllTracks = mergeTracks(playlistAllTracks, allFetched)
            _playlistAllTracksFlow.value = playlistAllTracks
            _playlistTracks.value = mergeTracks(_playlistTracks.value, allFetched)
            _dislikedTracks.value = mergeTracks(_dislikedTracks.value, allFetched)
            dislikedLoadedCount = dislikedIdsOrdered.size
            _playlistHasMore.value = false
        } else {
            allTracksLoaded = false
        }
        Log.d(TAG, "loadAllDislikedTracks: done, total=${playlistAllTracks.size}")
    }

    private suspend fun loadLikedFirstPage() {
        val uid = accountUid() ?: run {
            _banner.value = "нужен вход в аккаунт"
            return
        }
        likedIdsOrdered = music.likedIdsOrdered(refresh = !isOffline.value)
        val firstIds = likedIdsOrdered.take(50)
        val cached = container.cache.likedTracks().associateBy { it.id }
        val tracks = if (isOffline.value) {
            firstIds.mapNotNull { cached[it] }
        } else {
            val fetched = kotlin.runCatching { container.api.likedTracksByIds(uid, firstIds) }
                .getOrDefault(emptyList())
            if (fetched.isNotEmpty()) container.cache.mergeLikedTracks(fetched)
            fetched.ifEmpty { firstIds.mapNotNull { cached[it] } }
        }
        likedLoadedCount = firstIds.size
        val displayTracks = spoofedAll(tracks).distinctBy { it.id }
        playlistAllTracks = displayTracks
        _likedTracks.value = displayTracks
        _playlistTracks.value = displayTracks
        _playlistAllTracksFlow.value = displayTracks
        _playlistHasMore.value = likedIdsOrdered.size > firstIds.size
        _openedPlaylist.value = Playlist(
            kind = Playlist.LIKED_KIND,
            uid = uid,
            title = "Мне нравится",
            description = "Все ваши лайки · ${likedIdsOrdered.size} треков",
            trackCount = likedIdsOrdered.size,
            cover = (displayTracks.firstOrNull() ?: cached.values.firstOrNull())?.cover?.let { Cover(uri = it) },
        )
    }

    private suspend fun loadDislikedFirstPage() {
        val uid = accountUid() ?: run {
            _banner.value = "нужен вход в аккаунт"
            return
        }
        dislikedIdsOrdered = music.dislikedIdsOrdered(refresh = !isOffline.value)
        val firstIds = dislikedIdsOrdered.take(50)
        val cached = container.cache.dislikedTracks().associateBy { it.id }
        val tracks = if (isOffline.value) {
            firstIds.mapNotNull { cached[it] }
        } else {
            val fetched = kotlin.runCatching { container.api.dislikedTracksByIds(uid, firstIds) }
                .getOrDefault(emptyList())
            if (fetched.isNotEmpty()) container.cache.mergeDislikedTracks(fetched)
            fetched.ifEmpty { firstIds.mapNotNull { cached[it] } }
        }
        dislikedLoadedCount = firstIds.size
        val displayTracks = spoofedAll(tracks).distinctBy { it.id }
        playlistAllTracks = displayTracks
        _dislikedTracks.value = displayTracks
        _playlistTracks.value = displayTracks
        _playlistAllTracksFlow.value = displayTracks
        _playlistHasMore.value = dislikedIdsOrdered.size > firstIds.size
        _openedPlaylist.value = Playlist(
            kind = Playlist.DISLIKED_KIND,
            uid = uid,
            title = "Мои дизлайки",
            description = "Все ваши дизлайки · ${dislikedIdsOrdered.size} треков",
            trackCount = dislikedIdsOrdered.size,
            cover = (displayTracks.firstOrNull() ?: cached.values.firstOrNull())?.cover?.let { Cover(uri = it) },
        )
    }

    private suspend fun loadNormalPlaylistFirstPage(kind: Long) {
        Log.d(TAG, "loadNormalPlaylistFirstPage(kind=$kind) start")
        val uid = accountUid() ?: run {
            _banner.value = "нужен вход в аккаунт"
            return
        }
        val cached = spoofedAll(container.cache.playlistTracks(kind)).distinctBy { it.id }
        Log.d(TAG, "loadNormalPlaylistFirstPage(kind=$kind) cached=${cached.size}")
        if (cached.isNotEmpty()) {
            playlistAllTracks = cached
            _playlistAllTracksFlow.value = cached
            _playlistTracks.value = cached.take(50)
            _playlistHasMore.value = cached.size > 50
        }
        if (isOffline.value) {
            if (cached.isEmpty()) _banner.value = "плейлист недоступен без интернета"
            Log.d(TAG, "loadNormalPlaylistFirstPage(kind=$kind) offline, returning")
            return
        }
        val ownerUid = playlistOwnerUid(kind, uid)
        Log.d(TAG, "loadNormalPlaylistFirstPage(kind=$kind) ownerUid=$ownerUid")
        val detail = loadPlaylistDetail(ownerUid, kind)
        if (detail == null) {
            if (cached.isEmpty()) _banner.value = "не удалось загрузить плейлист"
            Log.d(TAG, "loadNormalPlaylistFirstPage(kind=$kind) detail null")
            return
        }
        val all = spoofedAll(detail.tracks.mapNotNull { it.track }.distinctBy { it.id })
        if (all.isNotEmpty()) {
            playlistAllTracks = all
            _playlistAllTracksFlow.value = all
            container.cache.savePlaylistTracks(kind, all)
            _playlistTracks.value = all.take(50)
            _playlistHasMore.value = all.size > 50
        }
        val coverUri = detail.coverUri ?: all.firstNotNullOfOrNull { it.cover }
        updatePlaylistCover(kind, coverUri)
        val known = _playlists.value.firstOrNull { it.kind == kind }
        _openedPlaylist.value = Playlist(
            kind = detail.kind,
            uid = detail.uid,
            title = detail.title,
            description = detail.description,
            trackCount = detail.trackCount,
            revision = detail.revision,
            visibility = known?.visibility,
            owner = detail.owner ?: _openedPlaylist.value?.owner ?: known?.owner,
            cover = coverUri?.let { Cover(uri = it) },
        )
    }

    /**
     * Тихо обновляет открытый плейлист после возврата сети.
     *
     * Не заменяет видимый список на «первые 50», а сохраняет текущее количество
     * показанных треков. Благодаря этому LazyColumn не теряет позицию прокрутки.
     */
    private suspend fun refreshOpenedPlaylistSilently(kind: Long) {
        val uid = accountUid() ?: return
        val ownerUid = playlistOwnerUid(kind, uid)
        val detail = loadPlaylistDetail(ownerUid, kind) ?: return
        val all = spoofedAll(detail.tracks.mapNotNull { it.track }.distinctBy { it.id })
        if (all.isEmpty()) return

        playlistAllTracks = all
        _playlistAllTracksFlow.value = all
        container.cache.savePlaylistTracks(kind, all)

        val visibleCount = _playlistTracks.value.size
        if (visibleCount == 0) {
            _playlistTracks.value = all.take(50)
            _playlistHasMore.value = all.size > 50
        } else {
            val keep = visibleCount.coerceAtMost(all.size)
            _playlistTracks.value = all.take(keep)
            _playlistHasMore.value = keep < all.size
        }

        val opened = _openedPlaylist.value
        val coverUri = detail.coverUri ?: all.firstNotNullOfOrNull { it.cover }
        updatePlaylistCover(kind, coverUri)
        if (opened != null && opened.kind == kind) {
            _openedPlaylist.value = opened.copy(
                title = detail.title.ifBlank { opened.title },
                description = detail.description ?: opened.description,
                trackCount = detail.trackCount.takeIf { it > 0 } ?: opened.trackCount,
                owner = detail.owner ?: opened.owner,
                cover = coverUri?.let { Cover(uri = it) } ?: opened.cover,
            )
        }
    }

    /** Догружает следующую страницу открытого плейлиста. */
    fun loadMorePlaylistTracks() = viewModelScope.launch {
        if (_playlistLoadingMore.value || !_playlistHasMore.value) return@launch
        _playlistLoadingMore.value = true
        try {
            val opened = _openedPlaylist.value ?: return@launch
            if (opened.isDisliked) {
                val uid = accountUid() ?: return@launch
                val nextIds = dislikedIdsOrdered.drop(dislikedLoadedCount).take(50)
                if (nextIds.isEmpty()) {
                    _playlistHasMore.value = false
                    return@launch
                }
                val cached = container.cache.dislikedTracks().associateBy { it.id }
                val tracks = if (isOffline.value) {
                    nextIds.mapNotNull { cached[it] }
                } else {
                    val fetched = kotlin.runCatching { container.api.dislikedTracksByIds(uid, nextIds) }
                        .getOrDefault(emptyList())
                    if (fetched.isNotEmpty()) container.cache.mergeDislikedTracks(fetched)
                    fetched.ifEmpty { nextIds.mapNotNull { cached[it] } }
                }
                appendPlaylistTracks(tracks, isDisliked = true)
                dislikedLoadedCount += nextIds.size
                _playlistHasMore.value = dislikedLoadedCount < dislikedIdsOrdered.size
            } else if (opened.isLiked) {
                val uid = accountUid() ?: return@launch
                val nextIds = likedIdsOrdered.drop(likedLoadedCount).take(50)
                if (nextIds.isEmpty()) {
                    _playlistHasMore.value = false
                    return@launch
                }
                val cached = container.cache.likedTracks().associateBy { it.id }
                val tracks = if (isOffline.value) {
                    nextIds.mapNotNull { cached[it] }
                } else {
                    val fetched = kotlin.runCatching { container.api.likedTracksByIds(uid, nextIds) }
                        .getOrDefault(emptyList())
                    if (fetched.isNotEmpty()) container.cache.mergeLikedTracks(fetched)
                    fetched.ifEmpty { nextIds.mapNotNull { cached[it] } }
                }
                appendPlaylistTracks(tracks, isLiked = true)
                likedLoadedCount += nextIds.size
                _playlistHasMore.value = likedLoadedCount < likedIdsOrdered.size
            } else {
                // Берём следующие треки по id, а не по количеству видимых:
                // если часть треков не отобразилась, сдвиг по размеру мог
                // пропускать или повторно добавлять элементы.
                val visibleIds = _playlistTracks.value.mapTo(HashSet()) { it.id }
                val next = playlistAllTracks.filter { it.id !in visibleIds }.take(50)
                appendPlaylistTracks(next, isLiked = false)
                _playlistHasMore.value = _playlistTracks.value.size < playlistAllTracks.size
            }
        } finally {
            _playlistLoadingMore.value = false
        }
    }

    /**
     * Добавляет треки в видимый список и (если их там ещё нет) в полный
     * список плейлиста. Оба списка всегда без дублей по id: для обычных
     * плейлистов `playlistAllTracks` уже содержит все треки из ответа API,
     * и повторное добавление при пагинации раньше плодило фантомные копии,
     * которые затем попадали в очередь/поиск.
     */
    private fun appendPlaylistTracks(
        tracks: List<Track>,
        isLiked: Boolean = false,
        isDisliked: Boolean = false,
    ) {
        if (tracks.isEmpty()) return
        val prepared = spoofedAll(tracks)

        val visibleSeen = _playlistTracks.value.mapTo(HashSet()) { it.id }
        val visibleFresh = prepared.filter { visibleSeen.add(it.id) }
        if (visibleFresh.isNotEmpty()) {
            _playlistTracks.value = _playlistTracks.value + visibleFresh
        }

        val allSeen = playlistAllTracks.mapTo(HashSet()) { it.id }
        val allFresh = prepared.filter { allSeen.add(it.id) }
        if (allFresh.isNotEmpty()) {
            playlistAllTracks = playlistAllTracks + allFresh
            _playlistAllTracksFlow.value = playlistAllTracks
        }

        if (isLiked) {
            _likedTracks.value = mergeTracks(_likedTracks.value, prepared)
        }
        if (isDisliked) {
            _dislikedTracks.value = mergeTracks(_dislikedTracks.value, prepared)
        }
    }

    /** Склеивает списки треков, убирая повторы по id (порядок сохраняется). */
    private fun mergeTracks(base: List<Track>, extra: List<Track>): List<Track> {
        if (extra.isEmpty()) return base
        val seen = base.mapTo(HashSet()) { it.id }
        val result = base.toMutableList()
        for (track in extra) {
            if (seen.add(track.id)) result.add(track)
        }
        return result
    }

    fun closePlaylist() {
        _openedPlaylist.value = null
        _playlistTracks.value = emptyList()
        _playlistAllTracksFlow.value = emptyList()
        _playlistHasMore.value = false
        _playlistLoadingMore.value = false
        _playlistLoading.value = false
        playlistAllTracks = emptyList()
        likedIdsOrdered = emptyList()
        likedLoadedCount = 0
        dislikedIdsOrdered = emptyList()
        dislikedLoadedCount = 0
        allTracksLoaded = false
        allTracksLoading = false
    }

    fun closeTrackMenu() {
        _menuTrack.value = null
    }

    fun openPlaylistPicker(track: Track) {
        _menuTrack.value = null
        _infoTrack.value = null
        _playlistPicker.value = PlaylistPickerState(track = track, loading = true)
        viewModelScope.launch {
            loadPlaylistPicker(track)
        }
    }

    fun closePlaylistPicker() {
        _playlistPicker.value = PlaylistPickerState()
    }

    /** Добавляет/удаляет трек из плейлиста в пикере. */
    fun togglePlaylistMembership(kind: Long) {
        val state = _playlistPicker.value
        val track = state.track ?: return
        viewModelScope.launch {
            val accountUid = music.uid
            if (accountUid == null) return@launch

            val item = state.items.firstOrNull { it.playlist.kind == kind } ?: return@launch
            val wasIn = item.containsTrack

            if (wasIn) {
                container.api.playlistDeleteTrack(accountUid, kind, track.id, track.albumId ?: 0L, 0)
            } else {
                container.api.playlistInsertTrack(accountUid, kind, track.id, track.albumId ?: 0L, 0)
            }

            // Обновляем локальное состояние
            val newItems = state.items.map { i ->
                if (i.playlist.kind == kind) i.copy(containsTrack = !wasIn) else i
            }
            _playlistPicker.value = state.copy(items = newItems)
        }
    }

    fun playLiked() = viewModelScope.launch { music.playLiked() }

    fun playTrackOriginal(track: Track) = viewModelScope.launch { music.playTrackOriginal(track) }

    /** Заменяет аудио трека на локальный файл (для удалённых с Яндекса треков). */
    fun replaceTrackAudio(trackId: String, source: File, remoteFirst: Boolean) = viewModelScope.launch {
        music.replaceTrackAudio(trackId, source, remoteFirst)
        refreshLocalTrack(trackId)
    }

    /** Заменяет обложку трека на локальный файл. */
    fun replaceTrackCover(trackId: String, source: File) = viewModelScope.launch {
        music.replaceTrackCover(trackId, source, findTrack(trackId))
        refreshLocalTrack(trackId)
    }

    /** Заменяет название трека (для любого трека). */
    fun replaceTrackTitle(trackId: String, title: String) = viewModelScope.launch {
        music.replaceTrackTitle(trackId, title, findTrack(trackId))
        refreshLocalTrack(trackId)
    }

    fun clearTrackTitle(trackId: String) = viewModelScope.launch {
        music.clearTrackTitle(trackId)
        refreshLocalTrack(trackId)
    }

    fun clearTrackCover(trackId: String) = viewModelScope.launch {
        music.clearTrackCover(trackId)
        refreshLocalTrack(trackId)
    }

    /**
     * Обновляет трек во всех загруженных списках после локальной подмены.
     *
     * Применяем полный спуф заново: так одновременно обновляются название,
     * обложка, доступность и индикатор аудио-подмены.
     */
    private fun refreshLocalTrack(trackId: String) {
        fun update(track: Track): Track =
            if (track.id != trackId) track else music.spoofed(track)

        fun updateList(list: List<Track>): List<Track> = list.map(::update)

        playlistAllTracks = updateList(playlistAllTracks)
        _playlistAllTracksFlow.value = updateList(_playlistAllTracksFlow.value)
        _playlistTracks.value = updateList(_playlistTracks.value)
        _likedTracks.value = updateList(_likedTracks.value)
        _dislikedTracks.value = updateList(_dislikedTracks.value)
        _searchTracks.value = updateList(_searchTracks.value)
        _detail.value = _detail.value.copy(tracks = updateList(_detail.value.tracks))
        _menuTrack.value = _menuTrack.value?.let(::update)
        _infoTrack.value = _infoTrack.value?.let(::update)
        _replacementFocus.value = _replacementFocus.value?.let(::update)

        music.applyLocalSpoof(trackId)
    }

    /** Ищет трек во всех загруженных списках (для сохранения исходных метаданных). */
    private fun findTrack(trackId: String): Track? =
        _menuTrack.value?.takeIf { it.id == trackId }
            ?: _infoTrack.value?.takeIf { it.id == trackId }
            ?: music.currentTrack.value?.takeIf { it.id == trackId }
            ?: music.tracks.value.firstOrNull { it.id == trackId }
            ?: _playlistTracks.value.firstOrNull { it.id == trackId }
            ?: playlistAllTracks.firstOrNull { it.id == trackId }
            ?: _likedTracks.value.firstOrNull { it.id == trackId }
            ?: _dislikedTracks.value.firstOrNull { it.id == trackId }
            ?: _searchTracks.value.firstOrNull { it.id == trackId }
            ?: _detail.value.tracks.firstOrNull { it.id == trackId }

    /** Удаляет все подмены для трека. */
    fun removeTrackReplacement(trackId: String) = viewModelScope.launch {
        music.removeTrackReplacement(trackId)
        refreshLocalTrack(trackId)
        _banner.value = "подмена удалена"
    }

    fun loadLyrics(track: Track) = music.loadLyrics(track)

    /** Свежая позиция плеера (без ожидания тика positionMs) — для пословной подсветки. */
    fun currentPositionNow(): Long = music.currentPlayerPositionMs()

    // ── Поиск ──────────────────────────────────────────────────────────

    fun search(text: String) {
        _searchQuery.value = text
        searchJob?.cancel()
        if (text.isBlank()) {
            _searchTracks.value = emptyList()
            _searchArtists.value = emptyList()
            _searchAlbums.value = emptyList()
            _searchTotals.value = Triple(0, 0, 0)
            return
        }
        // Знаки объединения (по умолчанию «/») делят запрос на альтернативы:
        // «кино / цой» — это два запроса к API, результаты которых объединяются.
        val syntax = settingsState.value
        val alternatives = SearchMatcher.rawAlternatives(
            text,
            SearchMatcher.separatorChars(syntax.searchUnionSeparators),
        ).ifEmpty { listOf(text) }
        val multiple = alternatives.size > 1
        searchJob = viewModelScope.launch {
            _searching.value = true
            delay(300)
            val bundles: List<SearchBundle?> = if (!multiple) {
                listOf(kotlin.runCatching { container.api.searchBundle(alternatives.first()) }.getOrNull())
            } else {
                coroutineScope {
                    alternatives.map { alternative ->
                        async {
                            kotlin.runCatching { container.api.searchBundle(alternative) }.getOrNull()
                        }
                    }.map { it.await() }
                }
            }
            val trackList = bundles.flatMap { it?.tracks ?: emptyList() }.distinctBy { it.id }
            val artistList = bundles.flatMap { it?.artists ?: emptyList() }.distinctBy { it.id }
            val albumList = bundles.flatMap { it?.albums ?: emptyList() }.distinctBy { it.id }
            _searchTracks.value = spoofedAll(trackList)
            _searchArtists.value = artistList
            _searchAlbums.value = albumList
            val first = bundles.firstOrNull()
            _searchTotals.value = if (multiple) {
                Triple(trackList.size, artistList.size, albumList.size)
            } else {
                Triple(
                    first?.tracksTotal ?: 0,
                    first?.artistsTotal ?: 0,
                    first?.albumsTotal ?: 0,
                )
            }
            _searching.value = false
        }
    }

    // ── Поиск удалённых сущностей (FckCensor) ──────────────────────────

    private val _searchRemovedTracks = MutableStateFlow<List<Track>>(emptyList())
    val searchRemovedTracks: StateFlow<List<Track>> = _searchRemovedTracks.asStateFlow()

    private val _searchRemovedAlbums = MutableStateFlow<List<Album>>(emptyList())
    val searchRemovedAlbums: StateFlow<List<Album>> = _searchRemovedAlbums.asStateFlow()

    private val _searchRemovedArtists = MutableStateFlow<List<Artist>>(emptyList())
    val searchRemovedArtists: StateFlow<List<Artist>> = _searchRemovedArtists.asStateFlow()

    /** Ищет удалённые/недоступные треки, альбомы и исполнители в базе FckCensor. */
    fun searchRemoved(text: String) = viewModelScope.launch {
        if (text.isBlank()) {
            _searchRemovedTracks.value = emptyList()
            _searchRemovedAlbums.value = emptyList()
            _searchRemovedArtists.value = emptyList()
            return@launch
        }
        // Поиск удалённого может запуститься раньше, чем фоновая загрузка
        // списков: догружаем их (из сети или кэша), иначе результатов не будет.
        runCatching { container.censor.loadRemote() }
        val result = container.censor.searchRemoved(text)
        _searchRemovedTracks.value = result.tracks
        _searchRemovedAlbums.value = result.albums
        _searchRemovedArtists.value = result.artists
    }

    /**
     * Загружает стартовую страницу поиска: блоки вкладки «Популярное» из
     * /landing/skeleton/Search и историю из /landing-blocks/history.
     */
    fun loadSearchLanding(force: Boolean = false) = viewModelScope.launch {
        if (searchLandingRequested && !force) return@launch
        searchLandingRequested = true
        val tabs = runCatching { container.api.landingSearch() }.getOrDefault(emptyList())
        val popular = tabs.firstOrNull { it.id.equals("Search", ignoreCase = true) }
            ?: tabs.firstOrNull { it.id != "Search_history" }
        if (popular != null) {
            val sections = runCatching { container.api.landingSections(popular.blocks) }
                .getOrDefault(emptyList())
            if (sections.isNotEmpty()) {
                _searchLanding.value = sections
            } else {
                searchLandingRequested = false
            }
        } else {
            searchLandingRequested = false
        }
        val history = runCatching { container.api.landingHistory() }.getOrDefault(emptyList())
        _searchHistory.value = history
    }

    /** Проверяет наличие новой версии на GitHub-репозитории. */
    fun checkForUpdates() = viewModelScope.launch {
        try {
            val request = Request.Builder()
                .url("https://api.github.com/repos/backundotapbut/YMusic-Free/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "YMusicFree-Android")
                .build()
            val response = Http.client.newCall(request).execute()
            val body = response.body?.string() ?: return@launch
            response.close()
            // Простой парсинг без полноценной JSON-библиотеки: ищем tag_name и body.
            val tagName = body.substringAfter("\"tag_name\":\"").substringBefore("\"")
            val releaseNotes = body.substringAfter("\"body\":\"").substringBefore("\"").takeIf { it.isNotBlank() }
            val assetsStart = body.indexOf("\"assets\":")
            val downloadUrl = if (assetsStart >= 0) {
                val assetsSection = body.substring(assetsStart)
                val url = assetsSection.substringAfter("\"browser_download_url\":\"").substringBefore("\"")
                url.takeIf { it.isNotBlank() }
            } else null

            fun versionParts(name: String): Triple<Int, Int, Int> {
                val parts = name.removePrefix("v").removePrefix("V").substringBefore('-')
                    .split('.')
                return Triple(
                    parts.getOrNull(0)?.toIntOrNull() ?: 0,
                    parts.getOrNull(1)?.toIntOrNull() ?: 0,
                    parts.getOrNull(2)?.toIntOrNull() ?: 0,
                )
            }
            val current = versionParts(BuildConfig.VERSION_NAME)
            val remoteName = tagName.removePrefix("v").removePrefix("V")
            val remote = versionParts(remoteName)
            val isNewer = remote.first > current.first ||
                (remote.first == current.first && remote.second > current.second) ||
                (remote.first == current.first && remote.second == current.second && remote.third > current.third)
            if (isNewer && remoteName.isNotBlank()) {
                _updateInfo.value = UpdateInfo(
                    versionName = remoteName,
                    versionCode = remote.first * 1000 + remote.second * 10 + remote.third,
                    releaseNotes = releaseNotes,
                    downloadUrl = downloadUrl,
                )
            } else {
                _updateInfo.value = null
            }
        } catch (e: Exception) {
            // Ошибка проверки обновлений не критична — просто не показываем уведомление.
            _updateInfo.value = null
        }
    }

    /** Открывает плейлист по объекту Playlist (для плейлистов из поиска/лендинга, которые
     * ещё не находятся в локальном списке _playlists). */
    fun openPlaylist(playlist: Playlist) {
        if (playlist.kind == Playlist.HISTORY_KIND) {
            openHistory()
            return
        }
        _openedPlaylist.value = playlist
        _playlistTracks.value = emptyList()
        _playlistHasMore.value = false
        playlistAllTracks = emptyList()
        loadPlaylistTracks(playlist.kind)
    }

    fun playSearchAll() = viewModelScope.launch {
        val tracks = _searchTracks.value
        if (tracks.isEmpty()) return@launch
        music.playTracks(
            tracks = tracks,
            source = QueueSource(
                kind = QueueKind.SEARCH,
                title = "Поиск: ${_searchQuery.value}",
                subtitle = "${tracks.size} треков",
                coverUri = tracks.firstOrNull()?.cover,
                context = "search",
                from = "desktop-search-search-default",
            ),
        )
    }

    fun playSearchTrack(track: Track) = viewModelScope.launch {
        music.playTracks(
            tracks = listOf(track),
            source = QueueSource(
                kind = QueueKind.SEARCH,
                title = "Поиск: ${_searchQuery.value}",
                subtitle = track.artistNames,
                coverUri = track.cover,
                context = "search",
                from = "desktop-search-search-default",
            ),
        )
    }

    // ── Исполнители и альбомы ──────────────────────────────────────────

    fun openArtist(id: Long, name: String) {
        ensureCollectionLikes()
        if (id <= 0) return
        // Переход на страницу исполнителя сворачивает полноэкранный плеер.
        _fullscreen.value = false
        _detail.value = DetailState(
            route = DetailRoute.Artist(id, name),
            title = name,
            loading = true,
        )
        viewModelScope.launch {
            // Три независимых запроса идут параллельно: шапка со статистикой,
            // первая страница треков и счётчики «Знакомое нам». Остальные
            // страницы треков догружаются по мере просмотра — у артистов с
            // сотнями треков страница открывается сразу.
            val pageDeferred = async { runCatching { container.api.artistPage(id) }.getOrNull() }
            val tracksDeferred = async {
                runCatching { container.api.artistTracksPage(id, page = 0, pageSize = ARTIST_TRACKS_PAGE_SIZE) }
                    .getOrNull()
            }
            val familiarInfoDeferred = async { runCatching { container.api.artistFamiliarInfo(id) }.getOrNull() }
            // Запасной вариант для удалённых исполнителей: Яндекс не отдаёт их
            // треки и альбомы, но они есть в базе FckCensor.
            val removedDeferred = async {
                runCatching { container.censor.loadRemote() }
                runCatching { container.censor.removedArtistData(id) }.getOrNull()
            }
            val page = pageDeferred.await()
            val firstSlice = tracksDeferred.await()
            val familiarInfo = familiarInfoDeferred.await()
            val removed = removedDeferred.await()
            // Похожие исполнители: из brief-info, а если там пусто — отдельным блоком.
            val similar = page?.similarArtists.orEmpty().filter { it.id != id }.ifEmpty {
                runCatching { container.api.similarArtists(id) }.getOrDefault(emptyList()).filter { it.id != id }
            }
            // Содержимое «Знакомое нам» грузим, только если счётчики не нулевые.
            val familiar = if (familiarInfo != null && !familiarInfo.isEmpty) {
                runCatching { container.api.artistFamiliar(id) }.getOrNull()
            } else {
                null
            }
            // Пока грузили, пользователь мог уйти на другого исполнителя/альбом.
            val currentRoute = _detail.value.route as? DetailRoute.Artist
            if (currentRoute?.id != id) return@launch
            val artist = page?.artist ?: removed?.artist ?: Artist(id = id, name = name)
            // Первая страница треков артиста; если она не пришла — популярные
            // из brief-info (без дальнейшей догрузки). Для удалённого артиста,
            // у которого Яндекс не отдал треки, берём треки и альбомы из FckCensor.
            val slice = firstSlice?.takeIf { it.tracks.isNotEmpty() }
            val apiTracks = slice?.tracks ?: page?.popularTracks.orEmpty()
            val tracks = apiTracks.ifEmpty { removed?.tracks.orEmpty() }
            val total = if (apiTracks.isNotEmpty()) {
                slice?.total?.takeIf { it > 0 } ?: tracks.size
            } else {
                tracks.size
            }
            val albums = (page?.albums.orEmpty() + removed?.albums.orEmpty()).distinctBy { it.id }
            val familiarTracks = spoofedAll(familiar?.tracks.orEmpty())
            _detail.value = DetailState(
                route = DetailRoute.Artist(id, name),
                title = artist.name.ifBlank { name },
                subtitle = artistSubtitle(total),
                coverUri = artist.coverUri
                    ?: removed?.artist?.coverUri
                    ?: tracks.firstOrNull()?.cover,
                tracks = spoofedAll(tracks),
                loading = false,
                error = if (tracks.isEmpty()) "Не удалось загрузить треки исполнителя" else null,
                artist = artist,
                stats = page?.stats,
                albums = albums,
                similarArtists = similar,
                familiarTracks = familiarTracks,
                familiarAlbums = familiar?.collectionAlbums.orEmpty(),
                tracksTotal = total,
                tracksHasMore = slice?.hasMore == true,
            )
        }
    }

    /** Догружает следующую страницу треков текущего исполнителя. */
    fun loadMoreArtistTracks() {
        val state = _detail.value
        val route = state.route as? DetailRoute.Artist ?: return
        if (!state.tracksHasMore || state.tracksLoadingMore) return
        val nextPage = state.tracksPage + 1
        _detail.value = state.copy(tracksLoadingMore = true)
        viewModelScope.launch {
            val slice = runCatching {
                container.api.artistTracksPage(route.id, page = nextPage, pageSize = ARTIST_TRACKS_PAGE_SIZE)
            }.getOrNull()
            val current = _detail.value
            // Пока грузили, пользователь мог уйти на другого исполнителя/альбом.
            if (current.route != route) return@launch
            if (slice == null) {
                _detail.value = current.copy(tracksLoadingMore = false)
                return@launch
            }
            val existing = current.tracks.mapTo(HashSet()) { it.id }
            val appended = spoofedAll(slice.tracks.filter { it.id !in existing })
            val merged = current.tracks + appended
            val total = if (slice.total > 0) slice.total else current.tracksTotal
            _detail.value = current.copy(
                tracks = merged,
                tracksTotal = total,
                tracksHasMore = slice.hasMore && slice.tracks.isNotEmpty(),
                tracksLoadingMore = false,
                tracksPage = nextPage,
                subtitle = artistSubtitle(total),
            )
        }
    }

    private fun artistSubtitle(total: Int): String = buildString {
        append("Исполнитель")
        if (total > 0) append(" · $total треков")
    }

    fun openAlbum(id: Long, title: String) {
        ensureCollectionLikes()
        if (id <= 0) return
        _fullscreen.value = false
        _detail.value = DetailState(
            route = DetailRoute.Album(id, title),
            title = title,
            loading = true,
        )
        viewModelScope.launch {
            val result = kotlin.runCatching { container.api.albumWithTracks(id) }.getOrNull()
            // Удалённый альбом Яндекс не отдаёт — восстанавливаем его из базы FckCensor.
            val removed = if (result == null || result.tracks.isEmpty()) {
                runCatching { container.censor.loadRemote() }
                runCatching { container.censor.removedAlbumData(id) }.getOrNull()
            } else {
                null
            }
            val tracks = result?.tracks?.takeIf { it.isNotEmpty() } ?: removed?.tracks.orEmpty()
            val album = result?.album?.let { fromApi ->
                if (fromApi.cover == null && removed != null) {
                    fromApi.copy(
                        coverUri = removed.album.coverUri,
                        artists = fromApi.artists.ifEmpty { removed.album.artists },
                        year = fromApi.year ?: removed.album.year,
                    )
                } else {
                    fromApi
                }
            } ?: removed?.album
            _detail.value = DetailState(
                route = DetailRoute.Album(id, title),
                title = album?.title?.ifBlank { title } ?: title,
                subtitle = album?.artistNames?.ifBlank { album.year?.toString() ?: "Альбом" }
                    ?: "Альбом",
                coverUri = album?.cover ?: tracks.firstOrNull()?.cover,
                tracks = spoofedAll(tracks),
                loading = false,
                error = if (result == null && removed == null) "Не удалось загрузить альбом" else null,
                album = album,
            )
        }
    }

    fun closeDetail() {
        _detail.value = DetailState()
    }

    fun playDetail() = viewModelScope.launch {
        val state = _detail.value
        if (state.tracks.isEmpty()) return@launch
        // Порядок очереди собирает MusicRepository с учётом shuffle.
        when (val route = state.route) {
            is DetailRoute.Album -> {
                val album = state.album ?: Album(id = route.id, title = state.title, coverUri = state.coverUri)
                music.playAlbum(album, state.tracks)
            }
            is DetailRoute.Artist -> {
                val artist = state.artist ?: Artist(id = route.id, name = state.title)
                music.playArtist(artist, state.tracks)
            }
            null -> music.playTracks(state.tracks)
        }
    }

    fun playDetailShuffled() = viewModelScope.launch {
        val state = _detail.value
        if (state.tracks.isEmpty()) return@launch
        // Включаем режим без перестановки текущей очереди: новая очередь
        // сразу соберётся в перемешанном порядке.
        music.setShuffle(true, reorder = false)
        when (val route = state.route) {
            is DetailRoute.Album -> {
                val album = state.album ?: Album(id = route.id, title = state.title, coverUri = state.coverUri)
                music.playAlbum(album, state.tracks)
            }
            is DetailRoute.Artist -> {
                val artist = state.artist ?: Artist(id = route.id, name = state.title)
                music.playArtist(artist, state.tracks)
            }
            null -> music.playTracks(state.tracks)
        }
    }

    fun openAlbumForTrack(track: Track) {
        val albumId = track.albumId
        if (albumId != null) {
            openAlbum(albumId, track.albumTitle ?: "Альбом")
        } else {
            _banner.value = "у трека нет альбома"
        }
    }

    fun openArtistForTrack(track: Track, artist: Artist? = null) {
        val target = artist ?: track.artists.firstOrNull()
        if (target != null) {
            openArtist(target.id, target.name)
        } else {
            _banner.value = "исполнитель не указан"
        }
    }

    // ── Скачивание / офлайн ────────────────────────────────────────────

    fun download(track: Track) = viewModelScope.launch {
        if (container.downloads.isDownloaded(track.id)) {
            _banner.value = "трек уже скачан"
            return@launch
        }
        val file = kotlin.runCatching { container.downloads.download(track) }.getOrNull()
        _banner.value = if (file != null) "трек скачан" else "не удалось скачать трек"
    }

    /** Загружает трек в дисковый кэш (не скачивает навсегда). */
    fun downloadToCache(track: Track) = viewModelScope.launch {
        if (track.id in cachedIds.value) {
            _banner.value = "трек уже в кэше"
            return@launch
        }
        val url = kotlin.runCatching { music.resolveForPlayback(track) }.getOrNull()
            ?: run {
                _banner.value = "не удалось получить ссылку на трек"
                return@launch
            }
        val ok = kotlin.runCatching {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                music.audioCache.preload(url, track.id) { false }
            }
        }.getOrDefault(false)
        _banner.value = if (ok) "трек загружен в кэш" else "не удалось загрузить в кэш"
    }

    /**
     * Перекачивает уже скачанный трек заново — с учётом текущих подмен
     * (например, если раньше был скачан оригинал, а теперь настроена подмена).
     */
    fun redownload(track: Track) = viewModelScope.launch {
        if (!container.downloads.isDownloaded(track.id)) {
            download(track)
            return@launch
        }
        val file = kotlin.runCatching { container.downloads.download(track, force = true) }.getOrNull()
        _downloadsSize.value = container.downloads.totalSizeBytes()
        if (file != null) {
            // Если трек играет или стоит в очереди — перерезолвим источник,
            // чтобы подхватилась новая (подменённая) версия.
            music.applySpoofOverride(track.id)
            _banner.value = "трек перекачан"
        } else {
            _banner.value = "не удалось перекачать трек"
        }
    }

    fun deleteDownload(trackId: String) = viewModelScope.launch {
        container.downloads.delete(trackId)
        _downloadsSize.value = container.downloads.totalSizeBytes()
    }

    fun deleteAllDownloads() = viewModelScope.launch {
        container.downloads.deleteAll()
        _downloadsSize.value = container.downloads.totalSizeBytes()
        _banner.value = "скачанные треки удалены"
    }

    /** Удаляет только скачанные треки открытого плейлиста. */
    fun deletePlaylistDownloads(tracks: List<Track>) = viewModelScope.launch {
        val ids = tracks.map { it.id }.filter { container.downloads.isDownloaded(it) }
        if (ids.isEmpty()) {
            _banner.value = "в плейлисте нет скачанных треков"
            return@launch
        }
        ids.forEach { container.downloads.delete(it) }
        _downloadsSize.value = container.downloads.totalSizeBytes()
        _banner.value = "удалено треков: ${ids.size}"
    }

    fun playDownloaded() = viewModelScope.launch { music.playDownloaded() }

    /** Воспроизведение списка треков (результаты поиска, очередь и т.п.). */
    fun playTracks(
        tracks: List<Track>,
        startIndex: Int = 0,
        source: QueueSource? = null,
        keepStart: Boolean = false,
    ) = viewModelScope.launch {
        music.playTracks(tracks, startIndex, source, keepStart)
    }

    // ── Настройки ──────────────────────────────────────────────────────

    fun updateSettings(transform: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        viewModelScope.launch { settings.update(transform) }
    }

    fun setCensorBypass(enabled: Boolean) = updateSettings { it[androidx.datastore.preferences.core.booleanPreferencesKey("censor_bypass")] = enabled }

    fun setCensorRemote(enabled: Boolean) = updateSettings { it[androidx.datastore.preferences.core.booleanPreferencesKey("censor_remote")] = enabled }

    fun setCensorLocal(enabled: Boolean) = updateSettings { it[androidx.datastore.preferences.core.booleanPreferencesKey("censor_local")] = enabled }

    fun setCensorPriority(priority: ReplacementPrioritySetting) = updateSettings {
        it[androidx.datastore.preferences.core.stringPreferencesKey("censor_priority")] = priority.name
    }

    fun setCensorShowIndicator(enabled: Boolean) = updateSettings {
        it[androidx.datastore.preferences.core.booleanPreferencesKey("censor_show_indicator")] = enabled
    }

    fun setShowCacheState(enabled: Boolean) = updateSettings {
        it[androidx.datastore.preferences.core.booleanPreferencesKey("show_cache_state")] = enabled
    }

    fun setShowDownloadIcon(enabled: Boolean) = updateSettings {
        it[androidx.datastore.preferences.core.booleanPreferencesKey("show_download_icon")] = enabled
    }

    fun setOfflineBehaviour(behaviour: OfflineBehaviour) = updateSettings {
        it[androidx.datastore.preferences.core.stringPreferencesKey("offline_behaviour")] = behaviour.name
    }

    fun setQueueEndBehaviour(behaviour: QueueEndBehaviour) = updateSettings {
        it[androidx.datastore.preferences.core.stringPreferencesKey("queue_end")] = behaviour.name
    }

    fun setPreloadEnabled(enabled: Boolean) = updateSettings {
        it[androidx.datastore.preferences.core.booleanPreferencesKey("preload_enabled")] = enabled
    }

    fun setPreloadCount(count: Int) = updateSettings {
        it[androidx.datastore.preferences.core.intPreferencesKey("preload_count")] = count
    }

    fun setMaxConcurrentDownloads(n: Int) = updateSettings {
        it[androidx.datastore.preferences.core.intPreferencesKey("max_concurrent_downloads")] = n.coerceAtLeast(1)
    }

    fun setDownloadQuality(quality: String) = updateSettings {
        it[androidx.datastore.preferences.core.stringPreferencesKey("download_quality")] = quality
    }

    fun setAudioQuality(quality: String) = updateSettings {
        it[androidx.datastore.preferences.core.stringPreferencesKey("audio_quality")] = quality
    }

    fun setDownloadWifiOnly(enabled: Boolean) = updateSettings {
        it[androidx.datastore.preferences.core.booleanPreferencesKey("download_wifi_only")] = enabled
    }

    fun setDownloadPath(path: String) = updateSettings {
        it[androidx.datastore.preferences.core.stringPreferencesKey("download_path")] = path
    }

    fun setAutoplayOnLaunch(enabled: Boolean) = updateSettings {
        it[androidx.datastore.preferences.core.booleanPreferencesKey("autoplay_on_launch")] = enabled
    }

    fun setWaveEnabled(enabled: Boolean) = updateSettings {
        it[androidx.datastore.preferences.core.booleanPreferencesKey("wave_enabled")] = enabled
    }

    fun setWaveStyle(style: WaveStyle) = updateSettings {
        it[androidx.datastore.preferences.core.stringPreferencesKey("wave_style")] = style.name
    }

    fun setWaveColorSource(source: String) = updateSettings {
        it[androidx.datastore.preferences.core.stringPreferencesKey("wave_color_source")] = source
    }

    fun setWaveSensitivity(percent: Int) = updateSettings {
        it[androidx.datastore.preferences.core.intPreferencesKey("wave_sensitivity")] = percent.coerceIn(40, 200)
    }

    fun setWaveEnergy(percent: Int) = updateSettings {
        it[androidx.datastore.preferences.core.intPreferencesKey("wave_energy")] = percent.coerceIn(0, 200)
    }

    fun setWaveSize(percent: Int) = updateSettings {
        it[androidx.datastore.preferences.core.intPreferencesKey("wave_size")] = percent.coerceIn(30, 300)
    }

    // ── Волна: окрашивание (в духе Colorize 2) ─────────────────────────

    fun setWaveColorMode(mode: String) = updateSettings {
        it[androidx.datastore.preferences.core.stringPreferencesKey("wave_color_mode")] = mode
    }

    fun setWaveColorBrightness(percent: Int) = updateSettings {
        it[androidx.datastore.preferences.core.intPreferencesKey("wave_color_brightness")] = percent.coerceIn(0, 200)
    }

    fun setWaveColorContrast(percent: Int) = updateSettings {
        it[androidx.datastore.preferences.core.intPreferencesKey("wave_color_contrast")] = percent.coerceIn(50, 200)
    }

    fun setWaveColorSaturation(percent: Int) = updateSettings {
        it[androidx.datastore.preferences.core.intPreferencesKey("wave_color_saturation")] = percent.coerceIn(0, 200)
    }

    fun setWaveColorHueShift(degrees: Int) = updateSettings {
        it[androidx.datastore.preferences.core.intPreferencesKey("wave_color_hue_shift")] = degrees.coerceIn(-180, 180)
    }

    fun setWaveColorMinSaturation(percent: Int) = updateSettings {
        it[androidx.datastore.preferences.core.intPreferencesKey("wave_color_min_saturation")] = percent.coerceIn(0, 100)
    }

    fun setWaveColorMinLightness(percent: Int) = updateSettings {
        it[androidx.datastore.preferences.core.intPreferencesKey("wave_color_min_lightness")] = percent.coerceIn(0, 100)
    }

    fun setWaveColorMaxLightness(percent: Int) = updateSettings {
        it[androidx.datastore.preferences.core.intPreferencesKey("wave_color_max_lightness")] = percent.coerceIn(0, 100)
    }

    fun setWaveColorLightnessMin(percent: Int) = updateSettings {
        it[androidx.datastore.preferences.core.intPreferencesKey("wave_color_lightness_min")] = percent.coerceIn(0, 100)
    }

    fun setWaveColorLightnessMax(percent: Int) = updateSettings {
        it[androidx.datastore.preferences.core.intPreferencesKey("wave_color_lightness_max")] = percent.coerceIn(0, 100)
    }

    // ── Волна: динамика (в духе PulseSync) ─────────────────────────────

    fun setWaveIntensity(percent: Int) = updateSettings {
        it[androidx.datastore.preferences.core.intPreferencesKey("wave_intensity")] = percent.coerceIn(0, 250)
    }

    fun setWaveDynamicEnergy(enabled: Boolean) = updateSettings {
        it[androidx.datastore.preferences.core.booleanPreferencesKey("wave_dynamic_energy")] = enabled
    }

    fun setWaveSmoothDynamics(enabled: Boolean) = updateSettings {
        it[androidx.datastore.preferences.core.booleanPreferencesKey("wave_smooth_dynamics")] = enabled
    }

    fun setWaveSmoothing(percent: Int) = updateSettings {
        it[androidx.datastore.preferences.core.intPreferencesKey("wave_smoothing")] = percent.coerceIn(0, 90)
    }

    /** Усиление скорости движения Vibe-волны, 30..300 % (100 % — штатная). */
    fun setWaveMotionSpeed(percent: Int) = updateSettings {
        it[androidx.datastore.preferences.core.intPreferencesKey("wave_motion_speed")] = percent.coerceIn(30, 300)
    }

    fun setWaveFullBleed(enabled: Boolean) = updateSettings {
        it[androidx.datastore.preferences.core.booleanPreferencesKey("wave_full_bleed")] = enabled
    }

    fun setLyricsBluetoothAuto(enabled: Boolean) = updateSettings {
        it[androidx.datastore.preferences.core.booleanPreferencesKey("lyrics_bluetooth_auto")] = enabled
    }

    fun setPauseResumeEffect(value: String) = updateSettings {
        it[androidx.datastore.preferences.core.stringPreferencesKey("pause_resume_effect")] =
            if (value in setOf("none", "fade", "slowdown", "underwater")) value else "none"
    }

    /** Знаки объединения (ИЛИ) в поисковом запросе, слитно, например «/,|». */
    fun setSearchUnionSeparators(value: String) = updateSettings {
        it[androidx.datastore.preferences.core.stringPreferencesKey("search_union_separators")] =
            SearchMatcher.sanitizeSeparators(value).take(32)
    }

    /** Дополнительные знаки пересечения (И) в поисковом запросе, слитно. */
    fun setSearchIntersectionSeparators(value: String) = updateSettings {
        it[androidx.datastore.preferences.core.stringPreferencesKey("search_intersection_separators")] =
            SearchMatcher.sanitizeSeparators(value).take(32)
    }

    fun setWaveFps(fps: Int) = updateSettings {
        it[androidx.datastore.preferences.core.intPreferencesKey("wave_fps")] = fps.coerceIn(15, 60)
    }

    fun setWaveResolution(value: String) = updateSettings {
        it[androidx.datastore.preferences.core.stringPreferencesKey("wave_resolution")] = value
    }

    fun setShowAlbumNames(enabled: Boolean) = updateSettings {
        it[androidx.datastore.preferences.core.booleanPreferencesKey("show_album_names")] = enabled
    }

    /** Компактная плашка ожидания входа вместо полноразмерного окна. */
    fun setCompactLogin(enabled: Boolean) = updateSettings {
        it[androidx.datastore.preferences.core.booleanPreferencesKey("compact_login")] = enabled
    }

    fun setShowTrendsTab(enabled: Boolean) = updateSettings {
        it[androidx.datastore.preferences.core.booleanPreferencesKey("show_trends_tab")] = enabled
    }

    fun setFullscreenBgFallback(value: String) = updateSettings {
        it[androidx.datastore.preferences.core.stringPreferencesKey("fullscreen_bg_fallback")] =
            if (value == "cover") "cover" else "color"
    }

    /** Сворачивает/разворачивает категорию настроек; состояние переживает перезапуск. */
    fun toggleSettingsSection(sectionId: String) {
        val current = settingsState.value.collapsedSettingsSections
        val updated = if (sectionId in current) current - sectionId else current + sectionId
        updateSettings {
            it[androidx.datastore.preferences.core.stringPreferencesKey("collapsed_settings_sections")] =
                updated.joinToString("\n")
        }
    }

    /** Сворачивает/разворачивает секцию на экране плейлистов; состояние переживает перезапуск. */
    fun togglePlaylistSection(sectionId: String) {
        val current = settingsState.value.collapsedPlaylistSections
        val updated = if (sectionId in current) current - sectionId else current + sectionId
        updateSettings {
            it[androidx.datastore.preferences.core.stringPreferencesKey("collapsed_playlist_sections")] =
                updated.joinToString("\n")
        }
    }

    fun setLyricsScrollResetMs(millis: Int) = updateSettings {
        it[androidx.datastore.preferences.core.intPreferencesKey("lyrics_scroll_reset_ms")] =
            millis.coerceIn(0, 15000)
    }

    fun setLyricsBluetoothDelayMs(millis: Int) = updateSettings {
        it[androidx.datastore.preferences.core.intPreferencesKey("lyrics_bluetooth_delay_ms")] =
            millis.coerceIn(0, 2000)
    }

    fun setLyricsBlurEnabled(enabled: Boolean) = updateSettings {
        it[androidx.datastore.preferences.core.booleanPreferencesKey("lyrics_blur_enabled")] = enabled
    }

    fun setLyricsBlurStrength(percent: Int) = updateSettings {
        it[androidx.datastore.preferences.core.intPreferencesKey("lyrics_blur_strength")] =
            percent.coerceIn(50, 200)
    }

    fun setLyricsBlurCurve(curve: String) = updateSettings {
        it[androidx.datastore.preferences.core.stringPreferencesKey("lyrics_blur_curve")] =
            if (curve in setOf("linear", "smooth", "stepped")) curve else "linear"
    }

    fun setLyricsBlurDepth(depth: Int) = updateSettings {
        it[androidx.datastore.preferences.core.intPreferencesKey("lyrics_blur_depth")] =
            depth.coerceIn(1, 6)
    }

    fun setWaveMood(value: String) = viewModelScope.launch {
        settings.update { it[androidx.datastore.preferences.core.stringPreferencesKey("wave_mood")] = value }
        val current = settings.current()
        music.applyWaveFilters(value, current.waveDiversity, current.waveLanguage)
        playWave()
    }

    fun setWaveDiversity(value: String) = viewModelScope.launch {
        settings.update { it[androidx.datastore.preferences.core.stringPreferencesKey("wave_diversity")] = value }
        val current = settings.current()
        music.applyWaveFilters(current.waveMood, value, current.waveLanguage)
        playWave()
    }

    fun setWaveLanguage(value: String) = viewModelScope.launch {
        settings.update { it[androidx.datastore.preferences.core.stringPreferencesKey("wave_language")] = value }
        val current = settings.current()
        music.applyWaveFilters(current.waveMood, current.waveDiversity, value)
        playWave()
    }

    fun setSyncLyrics(enabled: Boolean) = updateSettings {
        it[androidx.datastore.preferences.core.booleanPreferencesKey("sync_lyrics")] = enabled
    }

    fun setLyricsSource(source: String) = updateSettings {
        it[androidx.datastore.preferences.core.stringPreferencesKey("lyrics_source")] = source
    }

    fun setShowLyricsSource(enabled: Boolean) = updateSettings {
        it[androidx.datastore.preferences.core.booleanPreferencesKey("show_lyrics_source")] = enabled
    }

    fun setAutoLoadLyrics(enabled: Boolean) = updateSettings {
        it[androidx.datastore.preferences.core.booleanPreferencesKey("auto_load_lyrics")] = enabled
    }

    fun setThemeGlass(enabled: Boolean) = updateSettings {
        it[androidx.datastore.preferences.core.booleanPreferencesKey("theme_glass")] = enabled
    }

    fun setGlassAlpha(percent: Int) = updateSettings {
        it[androidx.datastore.preferences.core.intPreferencesKey("glass_alpha")] = percent.coerceIn(2, 35)
    }

    fun setCornerRadius(radius: Int) = updateSettings {
        it[androidx.datastore.preferences.core.intPreferencesKey("corner_radius")] = radius.coerceIn(4, 32)
    }

    fun setReduceMotion(enabled: Boolean) = updateSettings {
        it[androidx.datastore.preferences.core.booleanPreferencesKey("reduce_motion")] = enabled
    }

    fun setShowMiniProgress(enabled: Boolean) = updateSettings {
        it[androidx.datastore.preferences.core.booleanPreferencesKey("show_mini_progress")] = enabled
    }

    fun setSeekStep(seconds: Int) = updateSettings {
        it[androidx.datastore.preferences.core.intPreferencesKey("seek_step")] = seconds.coerceIn(5, 60)
    }

    fun setPlaylistSearchDebounce(millis: Int) = updateSettings {
        it[androidx.datastore.preferences.core.intPreferencesKey("playlist_search_debounce_ms")] =
            millis.coerceIn(0, 1000)
    }

    fun setKeepScreenOn(enabled: Boolean) = updateSettings {
        it[androidx.datastore.preferences.core.booleanPreferencesKey("keep_screen_on")] = enabled
    }

    // ── FckCensor: локальные подмены ───────────────────────────────────

    fun hasPlayerReplacement(trackId: String): Boolean =
        container.censor.hasPlayerReplacement(trackId)

    fun hasException(trackId: String): Boolean = container.censor.hasException(trackId)

    /** Принудительно ли отключена подмена для трека (играет оригинал). */
    fun isSpoofDisabled(trackId: String): Boolean = container.censor.isSpoofDisabled(trackId)

    /**
     * Переключает персональный запрет подмены для трека. Хранится в настройках
     * приложения (не в конфиге FckCensor) и применяется сразу, в том числе к
     * уже играющему треку.
     */
    fun toggleTrackSpoofDisabled(trackId: String) = viewModelScope.launch {
        val current = settings.current().spoofDisabledTrackIds
        val disabled = trackId !in current
        val updated = if (disabled) current + trackId else current - trackId
        settings.update {
            it[androidx.datastore.preferences.core.stringPreferencesKey("spoof_disabled_track_ids")] =
                updated.joinToString("\n")
        }
        container.censor.spoofDisabledTracks = updated
        music.applySpoofOverride(trackId)
        refreshLocalTrack(trackId)
        _banner.value = if (disabled) {
            "подмена для трека отключена — играет оригинал"
        } else {
            "подмена для трека снова включена"
        }
    }

    /** Информация об онлайн-подмене трека из удалённых списков FckCensor. */
    fun onlineSpoofInfo(trackId: String): com.ymusicfree.spoof.FckCensorEngine.OnlineSpoofInfo? =
        container.censor.onlineSpoofInfo(trackId).takeIf { it.hasAny }

    // Состояние диалога «Информация об онлайн-подмене».
    private val _onlineSpoofDialog = MutableStateFlow<Pair<Track, com.ymusicfree.spoof.FckCensorEngine.OnlineSpoofInfo>?>(null)
    val onlineSpoofDialog: StateFlow<Pair<Track, com.ymusicfree.spoof.FckCensorEngine.OnlineSpoofInfo>?> =
        _onlineSpoofDialog.asStateFlow()

    /** Трек, из меню которого открыта информация об онлайн-подмене. */
    private val _onlineSpoofFromMenu = MutableStateFlow<Track?>(null)
    val onlineSpoofFromMenu: StateFlow<Track?> = _onlineSpoofFromMenu.asStateFlow()

    fun showOnlineSpoofInfo(track: Track, returnToMenu: Boolean = false) {
        val info = container.censor.onlineSpoofInfo(track.id)
        if (info.hasAny) {
            _onlineSpoofFromMenu.value = if (returnToMenu) track else null
            _onlineSpoofDialog.value = track to info
        }
    }

    fun dismissOnlineSpoofInfo() {
        _onlineSpoofDialog.value = null
        _onlineSpoofFromMenu.value = null
    }

    /** Назад из информации об онлайн-подмене: в контекстное меню трека. */
    fun backFromOnlineSpoofInfo() {
        val track = _onlineSpoofFromMenu.value
        dismissOnlineSpoofInfo()
        if (track != null) openTrackMenu(track)
    }

    /** Можно ли пожаловаться на этот трек (есть числовой id Яндекс Музыки). */
    fun canReportCensor(track: Track): Boolean = container.censorshipReporter.canReport(track)

    /** Пожаловаться на цензуру для трека. */
    fun reportCensorTrack(track: Track) = viewModelScope.launch {
        when (val result = container.censorshipReporter.reportTrack(track)) {
            is CensorshipReporter.ReportResult.Sent -> _banner.value = "сообщение отправлено в очередь модерации"
            is CensorshipReporter.ReportResult.AlreadyReported -> _banner.value = "на этот трек уже сообщали"
            is CensorshipReporter.ReportResult.NotAllowed -> _banner.value = result.reason
        }
    }

    fun localReplacementPriority(trackId: String): Boolean =
        container.censor.remotePriority(trackId)

    fun setLocalAudio(trackId: String, file: java.io.File, remoteFirst: Boolean) = viewModelScope.launch {
        container.censor.setLocalAudio(trackId, file, remoteFirst)
        _banner.value = "локальная подмена сохранена"
    }

    fun setException(trackId: String) = viewModelScope.launch {
        container.censor.setException(trackId)
        _banner.value = "подмены для трека отключены"
    }

    fun removeReplacement(trackId: String) = viewModelScope.launch {
        container.censor.removeRecord(trackId)
        _banner.value = "подмена удалена"
    }

    fun togglePriority(trackId: String) = viewModelScope.launch {
        container.censor.setPriority(trackId, !container.censor.remotePriority(trackId))
    }

    fun importConfig(text: String) = viewModelScope.launch {
        when (val result = container.censor.importConfig(text)) {
            is LocalConfigResult.Success ->
                _banner.value = "импортировано записей: ${result.imported}, аудио: ${result.audioFiles}"

            is LocalConfigResult.Error -> _banner.value = result.message
        }
    }

    /** Импорт конфига из файла, выбранного через SAF. */
    fun importConfigFromUri(uri: Uri) = viewModelScope.launch {
        _banner.value = "импортирую конфиг…"
        val context = getApplication<Application>()
        val result = kotlin.runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                container.censor.importConfigFromStream(input)
            }
        }.getOrNull()
        when (result) {
            null -> _banner.value = "не удалось прочитать файл"
            is LocalConfigResult.Success ->
                _banner.value = "импортировано записей: ${result.imported}, аудио: ${result.audioFiles}"

            is LocalConfigResult.Error -> _banner.value = result.message
        }
    }

    /**
     * Импорт конфига из выбранной папки (SAF).
     *
     * Samsung My Files не показывает `.json` в файловом пикере, поэтому
     * импорт идёт через выбор папки: приложение само находит
     * `fckcensor-config.json` (или первый другой `.json`) и читает его потоком.
     */
    fun importConfigFromFolder(treeUri: Uri) = viewModelScope.launch {
        _banner.value = "ищу fckcensor-config.json…"
        val context = getApplication<Application>()
        val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            kotlin.runCatching {
                val tree = DocumentFile.fromTreeUri(context, treeUri) ?: return@runCatching null
                val files = tree.listFiles()
                val config = files.firstOrNull {
                    it.isFile && it.name.equals("fckcensor-config.json", ignoreCase = true)
                } ?: files.firstOrNull {
                    it.isFile && it.name?.endsWith(".json", ignoreCase = true) == true
                } ?: return@runCatching null
                context.contentResolver.openInputStream(config.uri)?.use { input ->
                    container.censor.importConfigFromStream(input)
                }
            }.getOrNull()
        }
        when (result) {
            null -> _banner.value = "в папке нет fckcensor-config.json"
            is LocalConfigResult.Success ->
                _banner.value = "импортировано записей: ${result.imported}, аудио: ${result.audioFiles}"

            is LocalConfigResult.Error -> _banner.value = result.message
        }
    }

    /**
     * Экспорт всего конфига в папку, выбранную пользователем (SAF).
     *
     * Файл всегда называется `fckcensor-config.json` и перезаписывается на
     * месте, поэтому в проводнике не появляются копии `(1)`, а старый
     * нулевой файл заменяется новым.
     */
    fun exportCensorConfigToFolder(treeUri: Uri, includeAudio: Boolean = false) = viewModelScope.launch {
        _banner.value = if (includeAudio) "экспортирую конфиг с аудио…" else "экспортирую конфиг…"
        val context = getApplication<Application>()
        var lastReportedMb = 0L
        val fileName = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            kotlin.runCatching {
                val tree = DocumentFile.fromTreeUri(context, treeUri) ?: return@runCatching null
                val file = tree.findFile("fckcensor-config.json")
                    ?: tree.createFile("application/json", "fckcensor-config.json")
                    ?: return@runCatching null
                context.contentResolver.openOutputStream(file.uri, "wt")?.use { output ->
                    container.censor.exportConfigTo(output, includeAudio) { bytes ->
                        val mb = bytes / (1024 * 1024)
                        if (mb >= lastReportedMb + 4) {
                            lastReportedMb = mb
                            _banner.value = "экспорт: $mb МБ…"
                        }
                    }
                    output.flush()
                } ?: return@runCatching null
                file.name ?: "fckcensor-config.json"
            }.getOrNull()
        }
        _banner.value = when {
            fileName == null -> "не удалось сохранить файл"
            includeAudio -> "конфиг с аудио экспортирован: $fileName"
            else -> "конфиг экспортирован: $fileName"
        }
    }

    fun downloadPlaylistAll(tracks: List<Track>) = viewModelScope.launch {
        val opened = _openedPlaylist.value ?: return@launch

        // Всегда загружаем полный список треков плейлиста из API,
        // иначе будет загружена только текущая страница (первые 50),
        // и скачивание завершится сразу с "все треки уже скачаны".
        when {
            opened.isLiked -> loadAllLikedTracks()
            opened.isDisliked -> loadAllDislikedTracks()
            !opened.isVirtual -> loadAllPlaylistTracks(opened.kind)
        }

        val allTracks = if (playlistAllTracks.isNotEmpty()) playlistAllTracks else tracks
        val toDownload = allTracks.filterNot { container.downloads.isDownloaded(it.id) }
        if (toDownload.isEmpty()) {
            _banner.value = "все треки уже скачаны"
            return@launch
        }

        val maxConcurrent = runCatching { settings.current().maxConcurrentDownloads }.getOrDefault(3)

        // Качаем параллельными пакетами по maxConcurrent треков.
        // Баннер обновляем только в конце, чтобы не вызывать лишние рекомпозиции экрана.
        var done = 0
        for (batch in toDownload.chunked(maxConcurrent)) {
            val results = coroutineScope {
                batch.map { track ->
                    async {
                        container.downloads.download(track) != null
                    }
                }.map { it.await() }
            }
            done += results.count { it }
        }
        _banner.value = "скачано: $done из ${toDownload.size}"
    }

    /** Загружает все треки плейлиста из API (без пагинации) и сохраняет в кэш. */
    private suspend fun loadAllPlaylistTracks(kind: Long) {
        val uid = accountUid() ?: return
        val ownerUid = playlistOwnerUid(kind, uid)
        val detail = loadPlaylistDetail(ownerUid, kind) ?: return
        val all = spoofedAll(detail.tracks.mapNotNull { it.track }.distinctBy { it.id })
        if (all.isNotEmpty()) {
            playlistAllTracks = all
            _playlistAllTracksFlow.value = all
            container.cache.savePlaylistTracks(kind, all)
            updatePlaylistCover(kind, detail.coverUri ?: all.firstNotNullOfOrNull { it.cover })
        }
    }

    fun setManualOffline(enabled: Boolean) = music.setManualOffline(enabled)

    // ── Контекстное меню трека ──────────────────────────────────────────

    fun openTrackMenu(track: Track) {
        _menuTrack.value = track
    }

    fun playNext(track: Track) = viewModelScope.launch { music.playNext(track) }

    fun addToQueue(track: Track) = viewModelScope.launch { music.addToQueue(track) }

    /** Встроить несколько треков в очередь сразу после текущего (сохраняя порядок). */
    fun playNextAll(tracks: List<Track>) = viewModelScope.launch { music.playNextAll(tracks) }

    /** Добавить несколько треков в конец очереди (сохраняя порядок). */
    fun addToQueueAll(tracks: List<Track>) = viewModelScope.launch { music.addToQueueAll(tracks) }

    // ── Поделиться ссылками ───────────────────────────────────────────

    /** Ссылка на страницу трека в Яндекс Музыке; null для UGC/загруженных. */
    private fun trackShareUrl(track: Track): String? {
        if (track.isUgc) return null
        val id = track.id.takeIf { it.toLongOrNull() != null } ?: return null
        val albumId = track.albumId
        return if (albumId != null) {
            "https://music.yandex.ru/album/$albumId/track/$id"
        } else {
            "https://music.yandex.ru/track/$id"
        }
    }

    /** Ссылка на страницу исполнителя; null для пользовательских артистов. */
    private fun artistShareUrl(artistId: Long): String? =
        if (artistId > 0L) "https://music.yandex.ru/artist/$artistId" else null

    /** Ссылка на playlist; null для виртуальных (кроме «Мне нравится» с серверным uuid). */
    private fun playlistShareUrl(playlist: Playlist): String? {
        if (playlist.isLiked) {
            val uuid = playlist.playlistUuid?.takeIf { it.isNotBlank() } ?: return null
            return "https://music.yandex.ru/playlist/$uuid"
        }
        if (playlist.isVirtual) return null
        val login = playlist.owner?.login?.takeIf { it.isNotBlank() }
        val owner = login ?: playlist.uid.takeIf { it != 0L }?.toString() ?: return null
        return "https://music.yandex.ru/users/$owner/playlists/${playlist.kind}"
    }

    private fun shareLink(url: String, subject: String) {
        val app = getApplication<Application>()
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, "$subject\n$url")
        }
        val chooser = Intent.createChooser(send, "Поделиться").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { app.startActivity(chooser) }
            .onFailure { _banner.value = "не удалось открыть меню «Поделиться»" }
    }

    private fun copyLink(url: String) {
        val app = getApplication<Application>()
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (clipboard == null) {
            _banner.value = "буфер обмена недоступен"
            return
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("Яндекс Музыка", url))
        _banner.value = "ссылка скопирована"
    }

    fun shareTrack(track: Track) {
        val url = trackShareUrl(track) ?: run {
            _banner.value = "загруженными треками нельзя поделиться"
            return
        }
        shareLink(url, "${track.title} — ${track.artistNames}")
    }

    fun copyTrackLink(track: Track) {
        val url = trackShareUrl(track) ?: run {
            _banner.value = "у загруженных треков нет ссылки"
            return
        }
        copyLink(url)
    }

    fun shareArtist(artistId: Long, name: String) {
        val url = artistShareUrl(artistId) ?: run {
            _banner.value = "у этого исполнителя нет ссылки"
            return
        }
        shareLink(url, name)
    }

    fun copyArtistLink(artistId: Long) {
        val url = artistShareUrl(artistId) ?: run {
            _banner.value = "у этого исполнителя нет ссылки"
            return
        }
        copyLink(url)
    }

    fun sharePlaylist(playlist: Playlist) {
        val url = playlistShareUrl(playlist) ?: run {
            _banner.value = "этим плейлистом нельзя поделиться"
            return
        }
        shareLink(url, playlist.title)
    }

    // ── Меню альбома ────────────────────────────────────────────────────

    private fun albumShareUrl(album: Album): String? =
        album.id.takeIf { it != 0L }?.let { "https://music.yandex.ru/album/$it" }

    fun shareAlbum(album: Album) {
        val url = albumShareUrl(album) ?: run {
            _banner.value = "у этого альбома нет ссылки"
            return
        }
        shareLink(url, "${album.title} — ${album.artistNames}".trim(' ', '—'))
    }

    fun copyAlbumLink(album: Album) {
        val url = albumShareUrl(album) ?: run {
            _banner.value = "у этого альбома нет ссылки"
            return
        }
        copyLink(url)
    }

    private suspend fun loadAlbumTracks(album: Album): Pair<Album, List<Track>>? {
        if (album.id == 0L) {
            _banner.value = "не удалось загрузить альбом"
            return null
        }
        val result = kotlin.runCatching { container.api.albumWithTracks(album.id) }.getOrNull()
        if (result == null || result.tracks.isEmpty()) {
            _banner.value = "альбом пуст или недоступен"
            return null
        }
        return (result.album.takeIf { it.title.isNotBlank() } ?: album) to result.tracks
    }

    fun playAlbumFromMenu(album: Album, shuffled: Boolean = false) = viewModelScope.launch {
        val loaded = loadAlbumTracks(album) ?: return@launch
        if (shuffled) music.setShuffle(true, reorder = false)
        music.playAlbum(loaded.first, loaded.second)
    }

    fun playAlbumNext(album: Album) = viewModelScope.launch {
        val loaded = loadAlbumTracks(album) ?: return@launch
        music.playNextAll(loaded.second)
        _banner.value = "альбом добавлен следующим"
    }

    fun addAlbumToQueue(album: Album) = viewModelScope.launch {
        val loaded = loadAlbumTracks(album) ?: return@launch
        music.addToQueueAll(loaded.second)
        _banner.value = "альбом добавлен в очередь"
    }

    fun downloadAlbum(album: Album) = viewModelScope.launch {
        val loaded = loadAlbumTracks(album) ?: return@launch
        val toDownload = loaded.second.filterNot { container.downloads.isDownloaded(it.id) }
        if (toDownload.isEmpty()) {
            _banner.value = "все треки уже скачаны"
            return@launch
        }
        val maxConcurrent = runCatching { settings.current().maxConcurrentDownloads }.getOrDefault(3)
        var done = 0
        for (batch in toDownload.chunked(maxConcurrent.coerceAtLeast(1))) {
            val results = coroutineScope {
                batch.map { track ->
                    async { container.downloads.download(track) != null }
                }.map { it.await() }
            }
            done += results.count { it }
        }
        _banner.value = "скачано: $done из ${toDownload.size}"
    }

    fun copyPlaylistLink(playlist: Playlist) {
        val url = playlistShareUrl(playlist) ?: run {
            _banner.value = "у этого плейлиста нет ссылки"
            return
        }
        copyLink(url)
    }

    fun showTrackInfo(track: Track, returnToMenu: Boolean = false) {
        _infoFromMenu.value = if (returnToMenu) track else null
        _infoTrack.value = track
    }

    fun dismissTrackInfo() {
        _infoTrack.value = null
        _infoFromMenu.value = null
    }

    /** Назад из «Информации о треке»: в контекстное меню трека. */
    fun backFromTrackInfo() {
        val track = _infoFromMenu.value
        dismissTrackInfo()
        if (track != null) openTrackMenu(track)
    }

    // ── Волна ───────────────────────────────────────────────────────────

    fun playWaveFromTrack(trackId: String, trackTitle: String, coverUri: String?) =
        viewModelScope.launch { music.startWaveFromTrack(trackId, trackTitle, coverUri) }

    fun playWaveRoom(room: com.ymusicfree.data.YandexApi.WaveRoom) =
        viewModelScope.launch { music.startWaveFromRoom(room) }

    fun playWaveFromPlaylist(kind: Long) = viewModelScope.launch {
        val uid = music.uid ?: return@launch
        // «Мне нравится» локально хранится как kind = -1, а на сервере это
        // плейлист kind = 3 (seed волны: playlist:{uid}_3).
        val liked = kind == Playlist.LIKED_KIND
        val serverKind = if (liked) Playlist.LIKED_SERVER_KIND else kind
        val ownerUid = if (liked) uid else playlistOwnerUid(kind, uid)
        val stored = _playlists.value.firstOrNull { it.kind == kind }
        val detail = loadPlaylistDetail(ownerUid, serverKind)
        val title = detail?.title?.takeIf { it.isNotBlank() } ?: stored?.title ?: "Плейлист"
        val cover = detail?.coverUri
            ?: detail?.tracks?.firstNotNullOfOrNull { it.track?.cover }
            ?: stored?.coverUri
        music.startWaveFromPlaylist(serverKind, ownerUid, title, cover)
    }

    // ── Настройки ───────────────────────────────────────────────────────

    fun importDesktopRules(text: String) = viewModelScope.launch {
        when (val result = container.censor.importDesktopRules(text)) {
            is LocalConfigResult.Success -> _banner.value = "импортировано правил: ${result.imported}, аудио: ${result.audioFiles}"
            is LocalConfigResult.Error -> _banner.value = result.message
        }
    }

    fun setShowTrackTextInPlayer(enabled: Boolean) = updateSettings {
        it[androidx.datastore.preferences.core.booleanPreferencesKey("show_track_text_in_player")] = enabled
    }

    fun setThemeLight(enabled: Boolean) = updateSettings {
        it[androidx.datastore.preferences.core.booleanPreferencesKey("theme_light")] = enabled
    }

    fun setConfirmLikeDislike(enabled: Boolean) = updateSettings {
        it[androidx.datastore.preferences.core.booleanPreferencesKey("confirm_like_dislike")] = enabled
    }

    // ── Пикер плейлистов ────────────────────────────────────────────────

    private fun loadPlaylistPicker(track: Track) = viewModelScope.launch {
        val uid = music.uid ?: return@launch
        // Виртуальные плейлисты (лайки/дизлайки/скачанные) не существуют на сервере.
        val kinds = _playlists.value.filterNot { it.isVirtual }.map { it.kind }
        val details = kotlin.runCatching { container.api.playlistsWithTracks(uid, kinds) }
            .getOrDefault(emptyList())
        val byKind = details.associateBy { it.kind }
        val items = _playlists.value.map { playlist ->
            val detail = byKind[playlist.kind]
            val contains = detail?.tracks?.any { it.track?.id == track.id } == true
            PlaylistPickerItem(playlist = playlist, containsTrack = contains)
        }
        _playlistPicker.value = PlaylistPickerState(track = track, items = items, loading = false)
    }

    /** Сохраняет обложку текущего трека в galerу устройства. */
    fun saveCoverToGallery(track: Track) = viewModelScope.launch {
        val coverUri = track.cover ?: return@launch
        val url = YandexApi.coverUrl(coverUri, 1000) ?: return@launch
        val bytes = runCatching {
            container.music.downloadCoverBytes(url)
        }.getOrNull() ?: return@launch
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@launch
        val context = getApplication<Application>()
        val saved = runCatching {
            val values = android.content.ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "YMusicFree_${track.id}.jpg")
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/YMusicFree")
            }
            val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val uri = context.contentResolver.insert(collection, values) ?: return@runCatching false
            context.contentResolver.openOutputStream(uri, "w")?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
            }
            true
        }.getOrDefault(false)
        _banner.value = if (saved) "Обложка сохранена в galerу" else "Не удалось сохранить обложку"
    }
}
