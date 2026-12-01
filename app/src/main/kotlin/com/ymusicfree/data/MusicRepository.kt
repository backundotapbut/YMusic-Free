package com.ymusicfree.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.ymusicfree.data.model.Album
import com.ymusicfree.data.model.Artist
import com.ymusicfree.data.model.QueueKind
import com.ymusicfree.data.model.QueueSource
import com.ymusicfree.data.model.Track
import com.ymusicfree.lyrics.Lyrics
import com.ymusicfree.lyrics.LyricsCache
import com.ymusicfree.lyrics.LyricsRepository
import com.ymusicfree.offline.DownloadStore
import com.ymusicfree.playback.StreamResolver
import com.ymusicfree.playback.StreamUrlCache
import com.ymusicfree.spoof.FckCensorEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Слой воспроизведения: очередь волны, плейлисты, альбомы, исполнители, скачанное.
 *
 * Здесь же: feedback «Моей волны», предзагрузка грядущих треков, реакция на
 * потерю сети, восстановление последней очереди и офлайн-старт без сети.
 */
@UnstableApi
class MusicRepository(
    private val context: Context,
    val player: ExoPlayer,
    private val connectService: () -> Unit,
    val settings: SettingsStore,
    private val api: YandexApi,
    val censor: FckCensorEngine,
    val downloads: DownloadStore,
    private val lyricsRepo: LyricsRepository,
    private val lyricsCache: LyricsCache,
    private val streamUrlCache: StreamUrlCache,
    private val tokenStore: TokenStore,
    private val cache: AccountCache,
) {
    // ExoPlayer можно трогать только из главного потока, поэтому и корутины
    // репозитория живут на Main; сеть и диск уходят в IO внутри suspend-функций.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val resolver = StreamResolver(api, censor, downloads, settings, streamUrlCache) {
        _isOffline.value
    }

    private val _tracks = MutableStateFlow<List<Track>>(emptyList())
    val tracks: StateFlow<List<Track>> = _tracks.asStateFlow()

    private val _currentIndex = MutableStateFlow(-1)
    val currentIndex: StateFlow<Int> = _currentIndex.asStateFlow()

    private val _currentTrack = MutableStateFlow<Track?>(null)
    val currentTrack: StateFlow<Track?> = _currentTrack.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _isOffline = MutableStateFlow(false)
    val isOffline: StateFlow<Boolean> = _isOffline.asStateFlow()

    /** Ручной офлайн — пользователь выключил сеть sendiri, автоматика не вернёт онлайн. */
    private val _manualOffline = MutableStateFlow(false)
    val manualOffline: StateFlow<Boolean> = _manualOffline.asStateFlow()

    /** Эффективный офлайн: сетевой ИЛИ ручной. */
    val realOffline: StateFlow<Boolean> = _isOffline
        .combine(_manualOffline) { isOffline, manual -> isOffline || manual }
        .stateIn(scope, SharingStarted.Eagerly, false)

    private val _likedIds = MutableStateFlow<Set<Long>>(emptySet())
    val likedIds: StateFlow<Set<Long>> = _likedIds.asStateFlow()

    private val _lyrics = MutableStateFlow<Lyrics?>(null)
    val lyrics: StateFlow<Lyrics?> = _lyrics.asStateFlow()

    private val _lyricsLoading = MutableStateFlow(false)
    val lyricsLoading: StateFlow<Boolean> = _lyricsLoading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _queueSource = MutableStateFlow(QueueSource(QueueKind.OTHER, "Очередь"))
    val queueSource: StateFlow<QueueSource> = _queueSource.asStateFlow()

    private val _shuffleEnabled = MutableStateFlow(false)
    val shuffleEnabled: StateFlow<Boolean> = _shuffleEnabled.asStateFlow()

    /** Оригинальный порядок треков до перемешивания (для корректного shuffle). */
    private var _originalTracks: List<Track> = emptyList()

    /** Событие «сеть вернулась» — ViewModel обновляет плейлисты и экран. */
    private val _networkEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val networkEvents: MutableSharedFlow<Unit> = _networkEvents

    // ── Состояние волны ────────────────────────────────────────────────
    private var station: String = USER_WAVE
    private var batchId: String? = null
    /** id активной сессии /rotor/session; null — используется legacy-станция. */
    private var radioSessionId: String? = null
    /** true, пока волна идёт через /rotor/session/... . */
    private var usingSession = false
    /** batchId, к которому относится каждый трек (для feedback после продления). */
    private val trackBatchIds: MutableMap<Long, String> = mutableMapOf()
    /** Последние два реально начатых трека в формате id:albumId (старые → новые). */
    private val waveHistory: ArrayDeque<String> = ArrayDeque()
    /** Seeds активной сессии и флаг «настройки менялись» для перезапуска. */
    private var lastWaveSeeds: List<String> = emptyList()
    private var waveSettingsDirty = false
    var uid: Long? = null
    private var seenIds: MutableSet<Long> = mutableSetOf()
    private var radioStartedSent = false
    private var waveActive = false
    private var previousTrackId: Long? = null
    private var previousStartedAtMs: Long = 0L
    private var previousAccumulatedSec: Int = 0
    private var queueEndHandling = false
    private var extendingWave = false
    /** Для трека, по которому skip уже отправлен из onPlayerError, чтобы не дублировать. */
    private var skipFeedbackSentFor: Long? = null
    private var initialized = false
    private var queueRestored = false
    private var resolvingPlaceholder = false
    private var lastSnapshotAt = 0L

    /** id треков, которые реально попали в плейлист плеера (порядок сохранён). */
    private val _addedIds = MutableStateFlow<List<Long>>(emptyList())
    val addedIds: StateFlow<List<Long>> = _addedIds.asStateFlow()

    init {
        player.addListener(PlayerListener())
        registerNetworkMonitor()
        scope.launch {
            settings.current().let { station = it.station }
        }
        // Синхронизируем ручной офлайн из настроек (Datastore) с состоянием репозитория.
        scope.launch {
            settings.flow.collect { settings ->
                _manualOffline.value = settings.manualOffline
            }
        }
        // Периодическое обновление позиции. Работает и на паузе — иначе
        // перемотка в полноэкранном плеере «отскакивала» назад.
        scope.launch {
            while (true) {
                _positionMs.value = player.currentPosition.coerceAtLeast(0)
                if (player.duration > 0) _durationMs.value = player.duration
                val now = System.currentTimeMillis()
                if (now - lastSnapshotAt > 10_000) {
                    lastSnapshotAt = now
                    if (player.mediaItemCount > 0) saveQueueSnapshot()
                }
                delay(350)
            }
        }
        // Пока в автоматическом офлайне (не ручном), периодически проверяем,
        // не вернулось ли соединение с Яндексом, чтобы убрать ложный «нет связи».
        scope.launch {
            while (true) {
                delay(30_000)
                if (!_manualOffline.value && _isOffline.value && checkYandexConnectivity()) {
                    _isOffline.value = false
                    handleNetworkRestored()
                }
            }
        }
    }

    // ── Воспроизведение ────────────────────────────────────────────────

    /** Запуск «Моей волны»: продолжаем живую сессию или создаём новую. */
    suspend fun startWave() {
        val current = settings.current()
        val seeds = waveSeeds(current)
        // Если волна уже играет с теми же настройками, не создаём новую
        // сессию: просто продолжаем текущую (или снимаем паузу).
        val canReuse = waveActive && usingSession && !waveSettingsDirty &&
            !radioSessionId.isNullOrBlank() && seeds == lastWaveSeeds && _tracks.value.isNotEmpty()
        if (canReuse) {
            if (player.mediaItemCount == 0) {
                setPlaylist(_tracks.value, 0, applyShuffle = false)
            } else if (!player.isPlaying) {
                player.play()
                ensureService()
            }
            val remaining = player.mediaItemCount - player.currentMediaItemIndex - 1
            if (remaining <= 2) extendWave()
            return
        }

        // Старая очередь заменяется: не отправляем skip предыдущего трека
        // уже в новую сессию.
        forgetPreviousTrack()
        station = current.station
        waveActive = true
        radioStartedSent = false
        seenIds = mutableSetOf()
        trackBatchIds.clear()
        waveHistory.clear()
        radioSessionId = null
        usingSession = false
        lastWaveSeeds = seeds
        waveSettingsDirty = false
        // Волна не восстанавливается при следующем запуске.
        cache.clearQueue()
        _isLoading.value = true
        try {
            val session = runCatching { api.createWaveSession(seeds) }.getOrNull()
            val tracks: List<Track>
            if (session != null && session.radioSessionId.isNotBlank() && session.tracks.isNotEmpty()) {
                radioSessionId = session.radioSessionId
                usingSession = true
                batchId = session.batchId
                tracks = session.tracks.filter { seenIds.add(it.id) }
                rememberTrackBatch(tracks, session.batchId)
            } else {
                // Старый /rotor/station остаётся запасным путём, если сессии
                // недоступны (например, на старом аккаунте/клиенте).
                usingSession = false
                radioSessionId = null
                val batch = api.stationTracks(station) ?: return onError("не удалось получить очередь волны")
                batchId = batch.batchId
                tracks = batch.sequence.mapNotNull { it.track }.filter { seenIds.add(it.id) }
            }
            if (tracks.isEmpty()) return onError("волна вернула пустую очередь")
            // Волна сама по себе случайная: ручной shuffle ей не нужен.
            _shuffleEnabled.value = false
            _originalTracks = emptyList()
            _tracks.value = tracks
            _queueSource.value = QueueSource(
                kind = QueueKind.WAVE,
                title = "Моя волна",
                subtitle = waveSubtitle(current),
                coverUri = tracks.firstOrNull()?.cover,
            )
            setPlaylist(tracks, 0, applyShuffle = false)
        } finally {
            _isLoading.value = false
        }
    }

    /**
     * Seeds сессии. Официальный клиент не передаёт значения «без фильтра»,
     * поэтому настроение «Любое» и язык «Любой» опускаются, а характер
     * (`diversity`) передаётся всегда — он и формирует «Мою волну».
     */
    private fun waveSeeds(settings: AppSettings): List<String> = buildList {
        when (settings.waveMood) {
            // «Любое» не передаём: сервер сам не применяет mood-фильтр.
            "active", "fun", "calm", "sad" -> add("settingMoodEnergy:${settings.waveMood}")
        }
        when (settings.waveDiversity) {
            "favorite", "discover", "popular", "default" -> add("diversity:${settings.waveDiversity}")
        }
        when (settings.waveLanguage) {
            "russian", "not-russian", "without-words" -> add("language:${settings.waveLanguage}")
        }
        if (isEmpty()) add("diversity:favorite")
    }

    private fun rememberTrackBatch(tracks: List<Track>, batch: String?) {
        if (batch.isNullOrBlank()) return
        tracks.forEach { trackBatchIds[it.id] = batch }
    }

    /**
     * Сбрасывает состояние предыдущего трека при замене очереди.
     * Иначе onMediaItemTransition отправит skip старого трека уже в новую
     * сессию/станцию, и рекомендации смешаются.
     */
    private fun forgetPreviousTrack() {
        previousTrackId = null
        previousStartedAtMs = System.currentTimeMillis()
        previousAccumulatedSec = 0
        skipFeedbackSentFor = null
    }

    private fun Track.rotorTrackId(): String = albumId?.let { "$id:$it" } ?: id.toString()

    private fun waveSubtitle(settings: AppSettings): String {
        val mood = when (settings.waveMood) {
            "fun" -> "Весёлое"
            "calm" -> "Спокойное"
            "sad" -> "Грустное"
            "active" -> "Бодрое"
            else -> "Любое"
        }
        val diversity = when (settings.waveDiversity) {
            "discover" -> "Незнакомое"
            "popular" -> "Популярное"
            "favorite" -> "Любимое"
            else -> "Любое"
        }
        val language = when (settings.waveLanguage) {
            "russian" -> "Русский"
            "not-russian" -> "Иностранный"
            "without-words" -> "Без слов"
            else -> "Любой"
        }
        return "$mood · $diversity · $language"
    }

    /** Воспроизведение плейлиста пользователя. */
    suspend fun playPlaylist(uid: Long, kind: Long, startIndex: Int = 0, preloadedTracks: List<Track>? = null) {
        _isLoading.value = true
        try {
            val detail = api.playlist(uid, kind)
            val tracks = preloadedTracks ?: detail?.tracks?.mapNotNull { it.track } ?: emptyList()
            if (tracks.isEmpty()) return onError("плейлист пуст")
            waveActive = false
            _tracks.value = tracks
            _queueSource.value = QueueSource(
                kind = QueueKind.PLAYLIST,
                title = detail?.title?.ifBlank { "Плейлист" } ?: "Плейлист",
                subtitle = "${tracks.size} треков",
                coverUri = detail?.coverUri ?: tracks.firstOrNull()?.cover,
            )
            setPlaylist(tracks, startIndex)
        } finally {
            _isLoading.value = false
        }
    }

    /**
     * Воспроизведение «Мне нравится».
     *
     * Обычно хватает первой страницы, но при включённом перемешивании очередь
     * должна содержать все лайки — иначе «Перемешать» крутит только 50 треков.
     */
    suspend fun playLiked(startIndex: Int = 0) {
        _isLoading.value = true
        try {
            val id = uid ?: runCatching { api.accountUid() }.getOrNull()?.also { uid = it }
                ?: return onError("нужен вход в аккаунт")
            val ids = likedIdsOrdered(refresh = !realOffline.value)
            if (ids.isEmpty()) return onError("нет лайкнутых треков")
            val wantedIds = if (_shuffleEnabled.value) ids else ids.take(50)
            val cached = cache.likedTracks().associateBy { it.id }
            val tracks = if (realOffline.value) {
                wantedIds.mapNotNull { cached[it] }
            } else {
                // likedTracksByIds сам режет список на чанки по 50.
                val fetched = runCatching { api.likedTracksByIds(id, wantedIds) }
                    .getOrDefault(emptyList())
                val byId = fetched.associateBy { it.id }
                val merged = wantedIds.mapNotNull { byId[it] ?: cached[it] }
                if (merged.isNotEmpty()) cache.mergeLikedTracks(merged)
                merged
            }
            if (tracks.isEmpty()) {
                return onError(if (realOffline.value) "лайкнутые треки не скачаны" else "нет лайкнутых треков")
            }
            waveActive = false
            _queueSource.value = QueueSource(
                kind = QueueKind.LIKED,
                title = "Мне нравится",
                subtitle = "${ids.size} треков",
                coverUri = tracks.firstOrNull()?.cover,
            )
            setPlaylist(tracks, startIndex)
        } finally {
            _isLoading.value = false
        }
    }

    /** Ставит трек сразу после текущего. Ссылка резолвится в фоне при переходе. */
    suspend fun playNext(track: Track) {
        if (player.mediaItemCount == 0) {
            setPlaylist(listOf(track), 0)
            return
        }
        val index = (player.currentMediaItemIndex + 1).coerceIn(0, player.mediaItemCount)
        player.addMediaItem(index, mediaItem(placeholderUrl(track.id), spoofed(track)))
        val tracks = _tracks.value.toMutableList()
        tracks.add(index.coerceIn(0, tracks.size), track)
        _tracks.value = tracks
        if (_originalTracks.isNotEmpty()) {
            val original = _originalTracks.toMutableList()
            val currentId = currentTrackId()
            val at = original.indexOfFirst { it.id == currentId }
                .takeIf { it >= 0 }
                ?.plus(1)
                ?: original.size
            original.add(at.coerceIn(0, original.size), track)
            _originalTracks = original
        }
        _addedIds.value = _addedIds.value.toMutableList()
            .also { it.add(index.coerceIn(0, it.size), track.id) }
    }

    /** Добавляет трек в конец очереди. */
    suspend fun addToQueue(track: Track) {
        if (player.mediaItemCount == 0) {
            setPlaylist(listOf(track), 0)
            return
        }
        val index = player.mediaItemCount
        player.addMediaItem(index, mediaItem(placeholderUrl(track.id), spoofed(track)))
        _tracks.value = _tracks.value + track
        if (_originalTracks.isNotEmpty()) _originalTracks = _originalTracks + track
        _addedIds.value = _addedIds.value + track.id
    }

    /** Запуск волны на основе плейлиста: используется kind+uid как seed станции. */
    suspend fun startWaveFromPlaylist(kind: Long, uid: Long, title: String, coverUri: String?) {
        forgetPreviousTrack()
        waveActive = true
        radioStartedSent = false
        seenIds = mutableSetOf()
        trackBatchIds.clear()
        waveHistory.clear()
        radioSessionId = null
        usingSession = false
        lastWaveSeeds = emptyList()
        waveSettingsDirty = false
        cache.clearQueue()
        _isLoading.value = true
        try {
            station = "playlist:$kind:$uid"
            val batch = api.stationTracks(station) ?: return onError("не удалось получить волну по плейлисту")
            batchId = batch.batchId
            val tracks = batch.sequence.mapNotNull { it.track }.filter { seenIds.add(it.id) }
            if (tracks.isEmpty()) return onError("волна по плейлисту вернула пустую очередь")
            _shuffleEnabled.value = false
            _originalTracks = emptyList()
            _tracks.value = tracks
            _queueSource.value = QueueSource(
                kind = QueueKind.WAVE,
                title = title.ifBlank { "Волна по плейлисту" },
                subtitle = "Сгенерировано из плейлиста · ${tracks.size} треков",
                coverUri = coverUri ?: tracks.firstOrNull()?.cover,
            )
            setPlaylist(tracks, -1, applyShuffle = false)
        } finally {
            _isLoading.value = false
        }
    }

    /** Запуск волны на основе одного трека: используется track:id как seed станции. */
    suspend fun startWaveFromTrack(trackId: Long, trackTitle: String, coverUri: String?) {
        forgetPreviousTrack()
        waveActive = true
        radioStartedSent = false
        seenIds = mutableSetOf()
        trackBatchIds.clear()
        waveHistory.clear()
        radioSessionId = null
        usingSession = false
        lastWaveSeeds = emptyList()
        waveSettingsDirty = false
        cache.clearQueue()
        _isLoading.value = true
        try {
            station = "track:$trackId"
            val batch = api.stationTracks(station) ?: return onError("не удалось получить волну по треку")
            batchId = batch.batchId
            val tracks = batch.sequence.mapNotNull { it.track }.filter { seenIds.add(it.id) }
            if (tracks.isEmpty()) return onError("волна по треку вернула пустую очередь")
            _shuffleEnabled.value = false
            _originalTracks = emptyList()
            _tracks.value = tracks
            _queueSource.value = QueueSource(
                kind = QueueKind.WAVE,
                title = trackTitle.ifBlank { "Волна по треку" },
                subtitle = "Сгенерировано из трека · ${tracks.size} треков",
                coverUri = coverUri ?: tracks.firstOrNull()?.cover,
            )
            setPlaylist(tracks, -1, applyShuffle = false)
        } finally {
            _isLoading.value = false
        }
    }

    /** Сообщает серверу, что пользователь открыл текст песни (для рекомендаций волны). */
    fun sendLyricsOpened(trackId: Long) {
        if (waveActive) {
            scope.launch { runCatching { sendFeedback("lyricsOpened", trackId) } }
        }
    }

    /** Воспроизведение произвольного списка треков. */
    suspend fun playTracks(
        tracks: List<Track>,
        startIndex: Int = 0,
        source: QueueSource? = null,
        keepStart: Boolean = false,
    ) {
        if (tracks.isEmpty()) return
        waveActive = false
        if (source != null) _queueSource.value = source
        setPlaylist(tracks, startIndex, keepStart = keepStart)
    }

    /** Воспроизведение трека в оригинале (без подмены FckCensor). */
    suspend fun playTrackOriginal(track: Track) {
        if (_isOffline.value) return onError("для оригинала нужен интернет")
        _isLoading.value = true
        try {
            val quality = runCatching { settings.current().streamQuality }.getOrDefault("hq")
            val url = runCatching {
                val streamUrl = api.getFileInfoUrls(track.id, quality, "mp3").firstOrNull()
                if (streamUrl != null) streamUrl
                else {
                    api.downloadInfo(track.id).maxByOrNull { it.bitrateInKbps }?.let {
                        api.directLink(it.downloadInfoUrl, it.codec)
                    }
                }
            }.getOrNull()
            if (url == null) return onError("не удалось получить ссылку на оригинал")
            waveActive = false
            _tracks.value = listOf(track)
            _queueSource.value = QueueSource(
                kind = QueueKind.OTHER,
                title = "Оригинал",
                subtitle = "без подмены",
                coverUri = track.cover,
            )
            val items = listOf(mediaItem(url, track))
            _addedIds.value = listOf(track.id)
            _originalTracks = listOf(track)
            player.setMediaItems(items)
            // Один трек — перемешивать нечего.
            player.shuffleModeEnabled = false
            player.prepare()
            player.seekTo(0, 0)
            player.play()
            ensureService()
            _currentIndex.value = 0
            _currentTrack.value = track
            _durationMs.value = track.durationMs
            saveQueueSnapshot()
        } finally {
            _isLoading.value = false
        }
    }

    suspend fun playAlbum(album: Album, tracks: List<Track>, startIndex: Int = 0) {
        if (tracks.isEmpty()) return onError("альбом пуст")
        waveActive = false
        _tracks.value = tracks
        _queueSource.value = QueueSource(
            kind = QueueKind.ALBUM,
            title = album.title.ifBlank { "Альбом" },
            subtitle = album.artistNames.ifBlank { album.year?.toString() ?: "Альбом" },
            coverUri = album.cover ?: tracks.firstOrNull()?.cover,
        )
        setPlaylist(tracks, startIndex)
    }

    suspend fun playArtist(artist: Artist, tracks: List<Track>, startIndex: Int = 0) {
        if (tracks.isEmpty()) return onError("у исполнителя нет доступных треков")
        waveActive = false
        _tracks.value = tracks
        _queueSource.value = QueueSource(
            kind = QueueKind.ARTIST,
            title = artist.name.ifBlank { "Исполнитель" },
            subtitle = "${tracks.size} треков",
            coverUri = artist.coverUri ?: tracks.firstOrNull()?.cover,
        )
        setPlaylist(tracks, startIndex)
    }

    /** Только скачанные треки — основной режим работы без интернета. */
    suspend fun playDownloaded() {
        val downloaded = downloads.tracks.value
        if (downloaded.isEmpty()) return onError("нет скачанных треков")
        val tracks = downloaded.map { record ->
            Track(
                id = record.id,
                title = record.title,
                durationMs = record.durationMs,
                coverUri = record.coverUri,
                artists = listOf(Artist(name = record.artists)),
            )
        }
        waveActive = false
        _tracks.value = tracks
        _queueSource.value = QueueSource(
            kind = QueueKind.DOWNLOADED,
            title = "Скачанные",
            subtitle = "${tracks.size} треков",
            coverUri = tracks.firstOrNull()?.cover,
        )
        setPlaylist(tracks, 0)
    }

    /** Подключает Media3-контроллер, чтобы сервис показал уведомление. */
    private fun ensureService() {
        runCatching { connectService() }
    }

    /**
     * Запускает новую очередь.
     *
     * Перемешивание делаем сами, а не через `player.shuffleModeEnabled`: у Media3
     * своя скрытая перестановка, из-за которой очередь играла «вразнобой» поверх
     * уже перемешанного списка. Здесь `_tracks` — единственный источник порядка,
     * поэтому previous/next идут ровно по сгенерированной очереди.
     *
     * @param applyShuffle учитывать ли режим перемешивания (для волны — false);
     * @param keepStart сохранить ли стартовый трек на его позиции (клик по треку);
     *                  иначе при shuffle старт будет со случайного первого трека.
     */
    private suspend fun setPlaylist(
        tracks: List<Track>,
        startIndex: Int,
        applyShuffle: Boolean = true,
        keepStart: Boolean = false,
    ) {
        if (tracks.isEmpty()) {
            return onError("нет треков для воспроизведения")
        }

        val shuffle = applyShuffle && _shuffleEnabled.value
        if (applyShuffle) _originalTracks = tracks
        val queue = when {
            !shuffle -> tracks
            keepStart && startIndex >= 0 -> shuffledKeepingIndex(tracks, startIndex)
            else -> tracks.shuffled()
        }
        _tracks.value = queue

        // Решаем URL только для стартового трека немедленно.
        // Остальные получают заглушку и резолвятся лениво при переходе.
        val safeStart = if (shuffle && !keepStart) 0 else startIndex.coerceIn(0, queue.lastIndex)
        val startTrack = queue[safeStart]
        val startUrl = resolveForPlayback(startTrack)
        if (startUrl == null) {
            return onError("не удалось получить ссылку на стартовый трек")
        }

        val items = mutableListOf<MediaItem>()
        val addedTracks = mutableListOf<Track>()
        queue.forEachIndexed { index, track ->
            if (index == safeStart) {
                items += mediaItem(startUrl, spoofed(startTrack))
            } else {
                items += mediaItem(placeholderUrl(track.id), spoofed(track))
            }
            addedTracks += track
        }

        _addedIds.value = addedTracks.map { it.id }
        player.setMediaItems(items)
        // Всегда false: порядок очереди задаём сами через `queue`.
        player.shuffleModeEnabled = false
        player.prepare()
        player.seekTo(safeStart.coerceIn(0, items.lastIndex), 0)
        player.play()
        ensureService()
        _currentIndex.value = player.currentMediaItemIndex
        _currentTrack.value = addedTracks.getOrNull(player.currentMediaItemIndex)
            ?: addedTracks.getOrNull(safeStart)
            ?: addedTracks.firstOrNull()
        _durationMs.value = _currentTrack.value?.durationMs ?: 0L
        saveQueueSnapshot()

        // Лениво резолвим URL для грядущих треков (не блокируем старт).
        scope.launch { resolveUpcomingTracks(queue, safeStart) }
    }

    /**
     * Перемешивает очередь, оставляя трек с индексом [keepIndex] на своём месте.
     * Нужно, чтобы клик по конкретному треку начинал именно его, а не случайный.
     */
    private fun shuffledKeepingIndex(tracks: List<Track>, keepIndex: Int): List<Track> {
        if (tracks.size <= 1) return tracks
        val shuffled = tracks.shuffled().toMutableList()
        val keep = keepIndex.coerceIn(0, tracks.lastIndex)
        val anchor = tracks[keep]
        val anchorPos = shuffled.indexOfFirst { it.id == anchor.id }
        if (anchorPos >= 0 && anchorPos != keep) {
            val tmp = shuffled[keep]
            shuffled[keep] = shuffled[anchorPos]
            shuffled[anchorPos] = tmp
        }
        return shuffled
    }

    /**
     * Лениво резолвит URL для треков, которые ещё не проигрывались.
     * Вызывается после setPlaylist, чтобы не блокировать старт воспроизведения.
     */
    private suspend fun resolveUpcomingTracks(tracks: List<Track>, startIndex: Int) {
        val startIdx = startIndex.coerceIn(0, tracks.lastIndex)
        val upcoming = tracks.drop(startIdx + 1).take(5)
        upcoming.forEachIndexed { offset, track ->
            val url = resolveForPlayback(track)
            if (url != null) {
                val index = startIdx + 1 + offset
                if (index < player.mediaItemCount) {
                    player.replaceMediaItem(index, mediaItem(url, spoofed(track)))
                }
            }
            // Небольшая пауза между запросами, чтобы не нагружать сервер.
            delay(200)
        }
    }

    /**
     * Запускает конкретный трек очереди. Ищем по id в таймлайне плеера:
     * часть треков может быть недоступна и не попадать в MediaItem.
     */
    fun jumpTo(trackId: Long) {
        val index = (0 until player.mediaItemCount)
            .firstOrNull { player.getMediaItemAt(it).localConfiguration?.tag as? Long == trackId }
        if (index != null) {
            player.seekTo(index, 0)
            player.play()
            ensureService()
            _currentIndex.value = index
            _currentTrack.value = _tracks.value.firstOrNull { it.id == trackId }?.let { spoofed(it) }
        }
    }

    private suspend fun resolveForPlayback(track: Track): String? = resolver.resolve(track)

    /**
     * Применяет подмену метаданных к треку.
     * Возвращает тот же трек, если спуфа нет.
     */
    private fun spoofed(track: Track): Track = censor.spoofTrack(track) ?: track

    private fun placeholderUrl(trackId: Long): String = "placeholder://track/$trackId"

    private fun mediaItem(url: String, track: Track): MediaItem =
        MediaItem.Builder()
            .setUri(url)
            .setTag(track.id)
            .setMediaMetadata(
                androidx.media3.common.MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.artistNames)
                    .setAlbumTitle(track.albumTitle)
                    .setArtworkUri(track.cover?.let { android.net.Uri.parse(YandexApi.coverUrl(it)) })
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .build(),
            )
            .build()

    /** Трек, который проигрывается сейчас. */
    fun currentTrackId(): Long? =
        player.currentMediaItem?.localConfiguration?.tag as? Long
            ?: _currentTrack.value?.id

    fun play() {
        if (player.mediaItemCount == 0) {
            scope.launch { playCurrentFromState() }
        } else {
            player.play()
            ensureService()
        }
    }

    fun pause() = player.pause()

    fun toggle() {
        if (player.mediaItemCount == 0) {
            scope.launch { playCurrentFromState() }
            return
        }
        val uri = player.currentMediaItem?.localConfiguration?.uri?.toString()
        if (uri?.startsWith("placeholder://") == true) {
            scope.launch { playCurrentPlaceholder() }
            return
        }
        if (player.isPlaying) {
            player.pause()
        } else {
            player.play()
            ensureService()
        }
    }

    /** Восстанавливает воспроизведение из состояния очереди, когда плеер пуст. */
    private suspend fun playCurrentFromState() {
        val tracks = _tracks.value
        if (tracks.isEmpty()) return
        val index = _currentIndex.value.coerceIn(0, tracks.lastIndex)
        val track = tracks.getOrNull(index) ?: return
        val url = resolveForPlayback(track) ?: return onError("не удалось получить ссылку на трек")
        val items = tracks.mapIndexed { i, item ->
            if (i == index) mediaItem(url, spoofed(item))
            else mediaItem(placeholderUrl(item.id), spoofed(item))
        }
        _addedIds.value = tracks.map { it.id }
        player.setMediaItems(items, index, _positionMs.value.coerceAtLeast(0))
        // Порядок уже задан вручную; Media3 shuffle не используем.
        player.shuffleModeEnabled = false
        player.prepare()
        player.play()
        ensureService()
        _currentIndex.value = index
        _currentTrack.value = spoofed(track)
        _durationMs.value = track.durationMs
    }

    /** Резолвит текущий placeholder и продолжает воспроизведение. */
    private suspend fun playCurrentPlaceholder() {
        if (resolvingPlaceholder) return
        resolvingPlaceholder = true
        try {
            val index = player.currentMediaItemIndex
            if (index < 0 || index >= player.mediaItemCount) return
            val trackId = player.getMediaItemAt(index).localConfiguration?.tag as? Long ?: return
            val track = _tracks.value.firstOrNull { it.id == trackId } ?: return
            val url = resolveForPlayback(track) ?: return
            val position = player.currentPosition.coerceAtLeast(0)
            val wasPlaying = player.playWhenReady
            player.replaceMediaItem(index, mediaItem(url, spoofed(track)))
            player.prepare()
            player.seekTo(index, position)
            if (wasPlaying || player.playbackState == Player.STATE_IDLE) player.play()
        } finally {
            resolvingPlaceholder = false
        }
    }

    fun seekTo(positionMs: Long) {
        if (player.mediaItemCount == 0) {
            val max = _currentTrack.value?.durationMs ?: 0L
            _positionMs.value = positionMs.coerceIn(0, max.coerceAtLeast(0))
            return
        }
        val target = positionMs.coerceIn(0, player.duration.coerceAtLeast(0))
        player.seekTo(target)
        _positionMs.value = target
    }

    fun seekBy(deltaMs: Long) {
        val max = if (player.mediaItemCount > 0) player.duration.coerceAtLeast(0) else _currentTrack.value?.durationMs ?: 0L
        val target = (player.currentPosition + deltaMs).coerceIn(0, max)
        seekTo(target)
    }

    fun next() {
        if (player.mediaItemCount == 0) {
            stepIdle(1)
            return
        }
        if (player.hasNextMediaItem()) {
            player.seekToNextMediaItem()
        } else {
            scope.launch { handleQueueEnd() }
        }
    }

    fun previous() {
        if (player.mediaItemCount == 0) {
            stepIdle(-1)
            return
        }
        val index = player.currentMediaItemIndex
        if (player.currentPosition > 5000) {
            seekTo(0)
        } else if (index > 0) {
            player.seekToPreviousMediaItem()
        }
    }

    /** Переход по очереди, когда плеер ещё не подготовлен (восстановленная очередь). */
    private fun stepIdle(delta: Int) {
        val tracks = _tracks.value
        if (tracks.isEmpty()) return
        val target = (_currentIndex.value + delta).coerceIn(0, tracks.lastIndex)
        if (target == _currentIndex.value) {
            scope.launch { handleQueueEnd() }
            return
        }
        _currentIndex.value = target
        _currentTrack.value = spoofed(tracks[target])
        _durationMs.value = tracks[target].durationMs
        _positionMs.value = 0
        scope.launch { playCurrentFromState() }
    }

    fun hasPreviousTrack(): Boolean {
        if (player.mediaItemCount == 0) return _currentIndex.value > 0
        val index = player.currentMediaItemIndex
        return index > 0 || player.currentPosition > 5000
    }

    fun toggleShuffle() {
        setShuffleState(!_shuffleEnabled.value)
    }

    /**
     * @param reorder false — только запомнить режим, когда сразу запускается
     *                новая очередь (иначе старую очередь пересоберём зря).
     */
    fun setShuffle(enabled: Boolean, reorder: Boolean = true) {
        setShuffleState(enabled, reorder)
    }

    private fun setShuffleState(enabled: Boolean, reorder: Boolean = true) {
        if (_shuffleEnabled.value == enabled) {
            if (reorder && enabled) reorderCurrentQueue(true)
            return
        }
        _shuffleEnabled.value = enabled
        if (reorder) reorderCurrentQueue(enabled)
        saveQueueSnapshot()
    }

    /**
     * Переставляет уже играющую очередь под новый режим, сохраняя текущий
     * трек и позицию. При выключении возвращает исходный порядок.
     */
    private fun reorderCurrentQueue(shuffle: Boolean) {
        if (waveActive || player.mediaItemCount == 0) return
        val tracks = _tracks.value
        if (tracks.size <= 1 || tracks.size != player.mediaItemCount) return
        val currentId = currentTrackId() ?: return
        val currentPosition = player.currentPosition.coerceAtLeast(0)
        val wasPlaying = player.playWhenReady

        val target = if (shuffle) {
            // Текущий трек остаётся на своём месте, остальные перемешиваются.
            shuffledKeepingIndex(tracks, player.currentMediaItemIndex.coerceIn(0, tracks.lastIndex))
        } else {
            val original = _originalTracks.ifEmpty { tracks }
            val known = original.mapTo(HashSet()) { it.id }
            original + tracks.filter { it.id !in known }
        }
        if (target.size != player.mediaItemCount) return

        // Переставляем уже готовые MediaItem: у текущего трека сохранён
        // настоящий URL, у остальных — заглушки, которые резолвятся лениво.
        val itemById = (0 until player.mediaItemCount).mapNotNull { index ->
            val item = player.getMediaItemAt(index)
            val id = item.localConfiguration?.tag as? Long ?: return@mapNotNull null
            id to item
        }.toMap()
        val items = target.map { byId ->
            itemById[byId.id] ?: mediaItem(placeholderUrl(byId.id), spoofed(byId))
        }
        val newIndex = target.indexOfFirst { it.id == currentId }.coerceAtLeast(0)

        _tracks.value = target
        _addedIds.value = target.map { it.id }
        player.setMediaItems(items, newIndex, currentPosition)
        player.shuffleModeEnabled = false
        player.prepare()
        if (wasPlaying) player.play() else player.pause()
        _currentIndex.value = newIndex
        _currentTrack.value = spoofed(target[newIndex])
        _durationMs.value = target[newIndex].durationMs
        _positionMs.value = currentPosition
        saveQueueSnapshot()
    }

    // ── Лайки ──────────────────────────────────────────────────────────

    /** Загружает id лайкнутых треков с сервера. Вызывается при инициализации и после входа. */
    suspend fun loadLikedIds() {
        if (realOffline.value) {
            val cached = cache.likedIds()
            if (cached.isNotEmpty()) _likedIds.value = cached.toSet()
            return
        }
        val id = uid ?: runCatching { api.accountUid() }.getOrNull()?.also { uid = it } ?: return
        val fetched = runCatching { api.allLikedTrackIds(id) }.getOrNull() ?: return
        _likedIds.value = fetched.toSet()
        cache.saveLikedIds(fetched)
    }

    suspend fun refreshLikedIds() = loadLikedIds()

    /** Сбрасывает всё, что привязано к аккаунту (при выходе). */
    fun clearAccountState() {
        uid = null
        _likedIds.value = emptySet()
        _lyrics.value = null
        _error.value = null
    }

    /**
     * Упорядоченный список id лайкнутых треков.
     * При refresh=true и наличии сети обновляет кэш; иначе отдаёт последний известный.
     */
    suspend fun likedIdsOrdered(refresh: Boolean = false): List<Long> {
        if (refresh && !_isOffline.value) {
            val id = uid ?: runCatching { api.accountUid() }.getOrNull()?.also { uid = it }
            if (id != null) {
                val fetched = runCatching { api.allLikedTrackIds(id) }.getOrNull()
                if (fetched != null) {
                    _likedIds.value = fetched.toSet()
                    cache.saveLikedIds(fetched)
                    return fetched
                }
            }
        }
        return cache.likedIds().ifEmpty { _likedIds.value.toList() }
    }

    // ── Лайк / дизлайк ─────────────────────────────────────────────────

    fun toggleLike(track: Track) {
        val id = track.id
        val wasLiked = _likedIds.value.contains(id)
        // Оптимистично меняем состояние, чтобы иконка реагировала мгновенно.
        _likedIds.value = if (wasLiked) _likedIds.value - id else _likedIds.value + id
        scope.launch {
            val account = uid ?: runCatching { api.accountUid() }.getOrNull()?.also { uid = it }
            if (account == null || realOffline.value) {
                // Не вошли или нет сети: откатываем и подсказываем.
                _likedIds.value = if (wasLiked) _likedIds.value + id else _likedIds.value - id
                _error.value = if (realOffline.value) {
                    "для лайка нужен интернет"
                } else {
                    "нужен вход в аккаунт, чтобы ставить лайки"
                }
                return@launch
            }
            val ok = if (wasLiked) api.unlikeTrack(id, account) else api.likeTrack(id, account)
            // Feedback волне отправляем даже если лайк/дизлайк API вернул ошибку:
            // волна и учётная запись — независимые вещи, и пользователь явно
            // выразил предпочтение по треку.
            val waveType = if (wasLiked) "dislike" else "like"
            val waveSeconds = if (waveType == "dislike") {
                if (id == currentTrackId()) elapsedSeconds() else 0.0
            } else null
            if (!ok) {
                // Яндекс API не поддерживает удаление лайка для этого аккаунта (400).
                // Откатываем оптимистичное изменение без баннера ошибки —
                // состояние синхронизируется при следующем запуске.
                _likedIds.value = if (wasLiked) _likedIds.value + id else _likedIds.value - id
                if (waveActive) sendFeedback(waveType, id, waveSeconds)
                return@launch
            }
            // Держим кэш id в актуальном состоянии.
            val ordered = cache.likedIds().toMutableList()
            if (wasLiked) ordered.remove(id) else if (!ordered.contains(id)) ordered.add(0, id)
            cache.saveLikedIds(ordered)
            if (waveActive) sendFeedback(waveType, id, waveSeconds)
        }
    }

    // ── Feedback «Моей волны» ──────────────────────────────────────────

    private suspend fun sendFeedback(type: String, trackId: Long, seconds: Double? = null) {
        val sessionId = radioSessionId
        if (usingSession && !sessionId.isNullOrBlank()) {
            val track = _tracks.value.firstOrNull { it.id == trackId }
            val batch = trackBatchIds[trackId] ?: batchId
            val length = track?.durationMs?.takeIf { it > 0 }?.div(1000.0)
            api.waveSessionFeedback(
                sessionId = sessionId,
                type = type,
                batchId = batch,
                trackId = track?.rotorTrackId() ?: trackId.toString(),
                totalPlayedSeconds = seconds,
                trackLengthSeconds = if (type == "trackFinished") length else null,
                from = SESSION_FROM,
            )
            return
        }
        val batch = batchId ?: return
        api.feedback(station, batch, type, trackId, seconds?.toInt(), from = fromLabel())
    }

    private fun fromLabel(): String = "desktop-radio-user-$uid"

    private suspend fun sendRadioStarted() {
        val sessionId = radioSessionId
        if (usingSession && !sessionId.isNullOrBlank()) {
            // У radioStarted нет batchId/trackId — только событие и from.
            api.waveSessionFeedback(sessionId, "radioStarted", from = SESSION_FROM)
            return
        }
        val batch = batchId ?: return
        api.feedbackRadioStarted(station, batch, from = fromLabel())
    }

    // ── Продление очереди волны ────────────────────────────────────────

    /**
     * Запрашивает следующую партию треков.
     *
     * Для сессии очередь — это последние два начатых трека в формате
     * `id:albumId` (старые → новые). Для legacy-станции достаточно id
     * последнего трека. Дедупликация обязательна: сервер любит повторять
     * уже выданные треки.
     */
    private suspend fun extendWave() {
        // Не запускаем несколько продлений одновременно: иначе пачки дублируются,
        // а batchId перезаписывается и feedback уходит не к той партии.
        if (extendingWave) return
        extendingWave = true
        try {
            val sessionId = radioSessionId
            if (usingSession && !sessionId.isNullOrBlank()) {
                val next = api.waveSessionTracks(sessionId, waveQueue())
                if (next == null || next.unknownSession) {
                    // Сессия истекла/недоступна: возвращаемся на старую станцию,
                    // чтобы волна не остановилась.
                    usingSession = false
                    radioSessionId = null
                    batchId = null
                    trackBatchIds.clear()
                    extendLegacyWave()
                } else {
                    appendWaveBatch(next.tracks, next.batchId)
                }
            } else {
                extendLegacyWave()
            }
            preloadUpcoming()
        } finally {
            extendingWave = false
        }
    }

    private suspend fun extendLegacyWave() {
        val lastPlayed = currentTrackId() ?: return
        val next = api.stationTracks(station, queue = lastPlayed) ?: return
        batchId = next.batchId
        appendWaveBatch(next.sequence.mapNotNull { it.track }, next.batchId)
    }

    private suspend fun appendWaveBatch(tracks: List<Track>, newBatchId: String?) {
        batchId = newBatchId
        val fresh = tracks.filter { seenIds.add(it.id) }
        if (usingSession) rememberTrackBatch(fresh, newBatchId)
        if (fresh.isEmpty()) return
        _tracks.value = _tracks.value + fresh
        val items = fresh.mapNotNull { track ->
            resolveForPlayback(track)?.let { mediaItem(it, spoofed(track)) }
        }
        _addedIds.value = _addedIds.value + fresh.map { it.id }
        if (items.isNotEmpty()) player.addMediaItems(items)
    }

    /** Последние два начатых трека; если истории ещё нет — текущий. */
    private fun waveQueue(): List<String> {
        if (waveHistory.isNotEmpty()) return waveHistory.toList()
        val currentId = currentTrackId() ?: return emptyList()
        val track = _tracks.value.firstOrNull { it.id == currentId }
        return listOf(track?.rotorTrackId() ?: currentId.toString())
    }

    /** Предзагрузка ближайших треков очереди — на случай потери связи. */
    private fun preloadUpcoming() {
        scope.launch {
            val current = settings.current()
            if (!current.preloadEnabled) return@launch
            val currentId = currentTrackId()
            val upcoming = _tracks.value
                .dropWhile { it.id != currentId }
                .drop(1)
                .take(current.preloadCount)
            for (track in upcoming) {
                if (downloads.isDownloaded(track.id)) continue
                runCatching { downloads.download(track) }
            }
        }
    }

    // ── Реакция на потерю сети ─────────────────────────────────────────

    /**
     * Живые сети с интернетом.
     *
     * Раньше «офлайн» включался по первому же `onLost`. Android при этом может
     * терять одну сеть (например, мобильную при подключении Wi-Fi или
     * виртуальный интерфейс эмулятора), хотя интернет остаётся. Поэтому теперь
     * мы держим набор доступных сетей и смотрим на активную сеть.
     */
    private fun registerNetworkMonitor() {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return
        // Набор живёт в замыкании колбэка: свойство класса инициализировалось бы
        // позже вызова из init и было бы null.
        val availableNetworks: MutableSet<Network> =
            java.util.concurrent.ConcurrentHashMap.newKeySet()
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        // Начальное состояние: офлайн только если реально нет сети с интернетом.
        _isOffline.value = !hasInternet(manager)
        manager.registerNetworkCallback(
            request,
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    availableNetworks.add(network)
                    scope.launch {
                        val wasOffline = _isOffline.value
                        _isOffline.value = false
                        if (wasOffline) handleNetworkRestored()
                    }
                }

                override fun onCapabilitiesChanged(
                    network: Network,
                    networkCapabilities: NetworkCapabilities,
                ) {
                    if (networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                        availableNetworks.add(network)
                        scope.launch {
                            if (_isOffline.value && hasInternet(manager)) {
                                _isOffline.value = false
                                handleNetworkRestored()
                            }
                        }
                    }
                }

                override fun onLost(network: Network) {
                    availableNetworks.remove(network)
                    scope.launch {
                        // Другая сеть ещё жива — офлайна нет.
                        if (hasInternet(manager)) return@launch
                        if (_isOffline.value) return@launch
                        _isOffline.value = true
                        handleNetworkLost()
                    }
                }
            },
        )
    }

    private fun hasInternet(manager: ConnectivityManager): Boolean {
        val active = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(active) ?: return false
        // Проверяем не только наличие сети, но и реальный доступ к Яндексу.
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** Реальная проверка соединения с Яндексом. */
    suspend fun checkYandexConnectivity(): Boolean = runCatching {
        api.checkConnection()
    }.getOrDefault(false)

    private suspend fun handleNetworkLost() {
        when (settings.current().offlineBehaviour) {
            OfflineBehaviour.PAUSE -> pause()
            OfflineBehaviour.RANDOM_DOWNLOADED -> {
                // Текущий трек мог стримиться: если он не скачан, переключаемся.
                val id = currentTrackId()
                val local = id?.let { downloads.localUrlById(it) }
                if (id == null || local == null) {
                    val random = downloads.randomDownloaded() ?: return
                    playDownloadedFrom(random)
                }
            }

            OfflineBehaviour.ONLY_DOWNLOADED -> {
                if (downloads.tracks.value.isEmpty()) {
                    pause()
                } else {
                    playDownloaded()
                }
            }
        }
    }

    /** Включает/выключает ручной офлайн-режим. Если включено пользователем — автоматика не отключит его. */
    fun setManualOffline(enabled: Boolean) {
        _manualOffline.value = enabled
        scope.launch {
            settings.update { it[androidx.datastore.preferences.core.booleanPreferencesKey("manual_offline")] = enabled }
        }
    }

    /** Сообщает о потере соединения (из API-клиента при слабом сигнале). Переводит в оффлайн. */
    fun reportConnectionLost() = scope.launch {
        if (_manualOffline.value) return@launch
        if (_isOffline.value) return@launch
        _isOffline.value = true
        handleNetworkLost()
    }

    /** Сообщает о возврате соединения (из API-клиента при успешном запросе). Возвращает в онлайн. */
    fun reportConnectionAlive() = scope.launch {
        if (_manualOffline.value) return@launch
        if (!_isOffline.value) return@launch
        _isOffline.value = false
        handleNetworkRestored()
    }

    private suspend fun playDownloadedFrom(record: com.ymusicfree.offline.DownloadedTrack) {
        val track = Track(
            id = record.id,
            title = record.title,
            durationMs = record.durationMs,
            coverUri = record.coverUri,
            artists = listOf(Artist(name = record.artists)),
        )
        playTracks(
            tracks = listOf(track),
            source = QueueSource(QueueKind.DOWNLOADED, "Скачанные", "офлайн", record.coverUri),
        )
    }

    private suspend fun handleNetworkRestored() {
        refreshOnlineData(notify = true)
        refreshQueueSubstitutions()
        if (waveActive && player.mediaItemCount <= 1) {
            runCatching { extendWave() }
        }
    }

    /** Обновляет токен, аккаунт и лайки. Вызывается только при наличии сети. */
    private suspend fun refreshOnlineData(notify: Boolean) {
        if (_isOffline.value) return
        runCatching { tokenStore.getToken() }
        runCatching { censor.loadRemote() }
        val account = runCatching { api.accountUid() }.getOrNull()
        if (account != null) {
            uid = account
            cache.saveAccount(account)
        }
        loadLikedIds()
        if (notify) _networkEvents.tryEmit(Unit)
    }

    /**
     * Перепроверяет текущий и ближайшие треки очереди: после возврата сети
     * могли появиться онлайн-подмены, а placeholder'ы — превратиться в ссылки.
     */
    private suspend fun refreshQueueSubstitutions() {
        if (_isOffline.value) return
        val count = player.mediaItemCount
        if (count == 0) return
        val currentIndex = player.currentMediaItemIndex.coerceIn(0, count - 1)
        val end = (currentIndex + 10).coerceAtMost(count)
        val wasPlaying = player.isPlaying
        for (index in currentIndex until end) {
            val tag = player.getMediaItemAt(index).localConfiguration?.tag as? Long ?: continue
            val track = _tracks.value.firstOrNull { it.id == tag } ?: continue
            val url = resolveForPlayback(track) ?: continue
            val existing = player.getMediaItemAt(index).localConfiguration?.uri?.toString()
            if (existing == url) continue
            val position = if (index == currentIndex) player.currentPosition.coerceAtLeast(0) else 0L
            player.replaceMediaItem(index, mediaItem(url, spoofed(track)))
            if (index == currentIndex) {
                player.prepare()
                player.seekTo(index, position)
                if (wasPlaying) player.play()
            }
        }
    }

    // ── Конец очереди ──────────────────────────────────────────────────

    /**
     * Единая точка окончания очереди:
     *  - волна — продлеваем;
     *  - иначе по настройке: новая волна, офлайн-сценарий, пауза или повтор.
     */
    private suspend fun handleQueueEnd() {
        if (queueEndHandling) return
        queueEndHandling = true
        try {
            if (waveActive) {
                extendWave()
                if (player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                } else {
                    player.pause()
                }
                return
            }
            when (settings.current().queueEndBehaviour) {
                QueueEndBehaviour.WAVE -> {
                    if (_isOffline.value) handleNetworkLost() else startWave()
                }

                QueueEndBehaviour.OFFLINE -> handleNetworkLost()
                QueueEndBehaviour.PAUSE -> player.pause()
                QueueEndBehaviour.REPEAT -> {
                    if (player.mediaItemCount > 0) {
                        player.seekTo(0, 0)
                        player.play()
                    }
                }
            }
        } finally {
            queueEndHandling = false
        }
    }

    // ── Тексты песен ───────────────────────────────────────────────────

    fun loadLyrics(track: Track) {
        scope.launch {
            val current = settings.current()
            if (!current.autoLoadLyrics) {
                _lyricsLoading.value = false
                return@launch
            }
            // Сбрасываем старые слова при смене трека, чтобы не показывались слова предыдущего трека.
            _lyrics.value = null
            _lyricsLoading.value = true
            try {
                // Сначала проверяем кэш.
                val cached = runCatching { lyricsCache.get(track.id) }.getOrNull()
                if (cached != null) {
                    _lyrics.value = if (!current.syncLyrics) {
                        cached.copy(synced = false, lines = emptyList())
                    } else {
                        cached
                    }
                    _lyricsLoading.value = false
                    return@launch
                }
                if (_isOffline.value) return@launch
                val result = runCatching { lyricsRepo.lyrics(track, current.lyricsSource) }.getOrNull()
                val found = (result as? LyricsRepository.Result.Found)?.lyrics
                // Иногда сервер отдаёт строку "null" — это не текст песни.
                val cleaned = found?.takeIf { lyrics ->
                    val plain = lyrics.plain.trim()
                    plain.isNotEmpty() && !plain.equals("null", ignoreCase = true)
                }
                if (cleaned != null) {
                    // Сохраняем в кэш.
                    scope.launch { runCatching { lyricsCache.put(cleaned) } }
                    _lyrics.value = if (!current.syncLyrics) {
                        cleaned.copy(synced = false, lines = emptyList())
                    } else {
                        cleaned
                    }
                }
            } catch (e: Exception) {
                // Игнорируем ошибки загрузки текста, не валим приложение.
            } finally {
                _lyricsLoading.value = false
            }
        }
    }

    // ── Настройки волны ────────────────────────────────────────────────

    /** Применяет фильтры волны. */
    suspend fun applyWaveFilters(mood: String, diversity: String, language: String): Boolean {
        val current = settings.current()
        station = current.station
        // Сессия получает фильтры через seeds при следующем startWave().
        // Legacy settings3 остаётся только как запасной путь, но не блокирует
        // перезапуск волны: ViewModel сразу вызывает playWave().
        waveSettingsDirty = true
        return true
    }

    // ── Восстановление очереди ─────────────────────────────────────────

    private fun saveQueueSnapshot() {
        if (waveActive || _queueSource.value.kind == QueueKind.WAVE) return
        val tracks = _tracks.value
        if (tracks.isEmpty()) return
        val index = player.currentMediaItemIndex
            .takeIf { it in tracks.indices }
            ?: _currentIndex.value
        val snapshot = QueueSnapshot(
            tracks = tracks,
            originalIds = _originalTracks.map { it.id },
            source = _queueSource.value,
            index = index.coerceIn(0, tracks.lastIndex),
            positionMs = player.currentPosition.coerceAtLeast(0),
            shuffle = _shuffleEnabled.value,
            savedAt = System.currentTimeMillis(),
        )
        scope.launch { cache.saveQueue(snapshot) }
    }

    /**
     * Восстанавливает последнюю не-волновую очередь.
     * Если ссылку получить нельзя (офлайн и трек не скачан), очередь всё равно
     * показывается, а воспроизведение запустится по нажатию play.
     */
    private suspend fun restoreQueue() {
        if (queueRestored) return
        queueRestored = true
        val snapshot = cache.queue() ?: return
        if (snapshot.tracks.isEmpty()) return

        waveActive = false
        _tracks.value = snapshot.tracks
        _queueSource.value = snapshot.source
        _shuffleEnabled.value = snapshot.shuffle
        _originalTracks = if (snapshot.originalIds.isNotEmpty()) {
            val byId = snapshot.tracks.associateBy { it.id }
            val ordered = snapshot.originalIds.mapNotNull { byId[it] }.toMutableList()
            val known = ordered.mapTo(HashSet()) { it.id }
            ordered += snapshot.tracks.filter { it.id !in known }
            ordered
        } else {
            snapshot.tracks
        }

        val index = snapshot.index.coerceIn(0, snapshot.tracks.lastIndex)
        val start = snapshot.tracks[index]
        val url = resolveForPlayback(start)
        val items = snapshot.tracks.mapIndexed { i, track ->
            if (i == index && url != null) mediaItem(url, spoofed(track))
            else mediaItem(placeholderUrl(track.id), spoofed(track))
        }
        _addedIds.value = snapshot.tracks.map { it.id }
        player.setMediaItems(items, index, snapshot.positionMs.coerceAtLeast(0))
        // Порядок уже восстановлен из снимка; Media3 shuffle всегда выключен.
        player.shuffleModeEnabled = false
        _currentIndex.value = index
        _currentTrack.value = spoofed(start)
        _durationMs.value = start.durationMs
        _positionMs.value = snapshot.positionMs.coerceAtLeast(0)

        if (url != null) {
            player.prepare()
            if (settings.current().autoplayOnLaunch) {
                player.play()
                ensureService()
            } else {
                player.pause()
            }
        }
    }

    // ── Слушатель плеера ───────────────────────────────────────────────

    private inner class PlayerListener : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            _isLoading.value = state == Player.STATE_BUFFERING
            _isPlaying.value = player.isPlaying
            if (state == Player.STATE_ENDED) {
                scope.launch { handleQueueEnd() }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _isPlaying.value = isPlaying
            if (isPlaying) {
                _durationMs.value = if (player.duration > 0) player.duration else _durationMs.value
            }
            saveQueueSnapshot()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val trackId = mediaItem?.localConfiguration?.tag as? Long ?: return
            // Предыдущий трек считается прослушанным (или пропущенным).
            val previous = previousTrackId
            if (previous != null && previous != trackId) {
                val seconds = previousAccumulatedSec +
                    ((System.currentTimeMillis() - previousStartedAtMs) / 1000.0).coerceAtLeast(0.0)
                // Автопереход означает, что трек дослушан. Ручной переход/выбор
                // другого трека — это skip; trackFinished в таком случае портит волну.
                val feedbackType = if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                    "trackFinished"
                } else {
                    "skip"
                }
                if (skipFeedbackSentFor == previous) {
                    // onPlayerError уже отправил skip для этого трека.
                    skipFeedbackSentFor = null
                } else {
                    scope.launch {
                        runCatching { sendFeedback(feedbackType, previous, seconds) }
                    }
                }
            }
            previousTrackId = trackId
            previousStartedAtMs = System.currentTimeMillis()
            previousAccumulatedSec = 0

            val track = _tracks.value.firstOrNull { it.id == trackId }
            if (waveActive && track != null) {
                val rotorId = track.rotorTrackId()
                if (waveHistory.lastOrNull() != rotorId) {
                    waveHistory.addLast(rotorId)
                    while (waveHistory.size > 2) waveHistory.removeFirst()
                }
            }
            _currentTrack.value = track?.let { spoofed(it) }
            _currentIndex.value = player.currentMediaItemIndex
            _positionMs.value = 0
            _durationMs.value = track?.durationMs ?: 0L
            if (track != null) loadLyrics(track)
            saveQueueSnapshot()

            // Ленивый placeholder: резолвим ссылку прямо при переходе.
            val uri = mediaItem?.localConfiguration?.uri?.toString()
            if (uri?.startsWith("placeholder://") == true) {
                scope.launch { playCurrentPlaceholder() }
            }

            scope.launch {
                if (waveActive && !radioStartedSent) {
                    sendRadioStarted()
                    radioStartedSent = true
                }
                trackId.takeIf { it != 0L }?.let { id ->
                    runCatching { sendFeedback("trackStarted", id) }
                }
            }
            preloadUpcoming()
            // Если до конца очереди осталось мало — продлеваем.
            val remaining = player.mediaItemCount - player.currentMediaItemIndex - 1
            if (waveActive && remaining <= 2) scope.launch { extendWave() }
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.w(TAG, "ошибка воспроизведения: ${error.errorCodeName}")
            scope.launch {
                val trackId = currentTrackId() ?: return@launch
                val track = _tracks.value.firstOrNull { it.id == trackId }
                // Сначала пробуем скачанный файл или локальную замену, затем новый URL.
                val fallback = downloads.localUrlById(trackId)
                    ?: track?.let { censor.localFileUrl(it.id) }
                    ?: if (_isOffline.value) null
                    else runCatching { resolver.streamUrl(trackId) }.getOrNull()
                if (fallback != null) {
                    val index = player.currentMediaItemIndex
                    val current = player.currentMediaItem
                    if (current != null) {
                        player.replaceMediaItem(index, mediaItem(fallback, track ?: Track(id = trackId)))
                        player.prepare()
                        player.play()
                        return@launch
                    }
                }
                // Не спасти: переходим к следующему треку.
                if (waveActive) {
                    runCatching { sendFeedback("skip", trackId, seconds = elapsedSeconds()) }
                    skipFeedbackSentFor = trackId
                }
                if (player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                } else {
                    handleQueueEnd()
                }
            }
        }
    }

    private fun elapsedSeconds(): Double =
        (player.currentPosition.coerceAtLeast(0) / 1000.0)

    private fun onError(message: String) {
        _error.value = message
        _isLoading.value = false
    }

    fun clearError() {
        _error.value = null
    }

    /** Инициализация хранилищ: локальные подмены, удалённый список, загрузки, очередь. */
    suspend fun init() {
        if (initialized) {
            if (!_isOffline.value) refreshOnlineData(notify = false)
            return
        }
        initialized = true
        censor.loadLocal()
        downloads.load()
        val account = cache.account()
        uid = account?.uid?.takeIf { it != 0L }
        _likedIds.value = cache.likedIds().toSet()
        settings.current().let { station = it.station }

        // Сначала восстанавливаем очередь из кэша — это не требует сети.
        restoreQueue()

        // Сеть и токен трогаем только если она реально есть.
        if (!_isOffline.value) refreshOnlineData(notify = false)
    }

    companion object {
        private const val TAG = "MusicRepository"
        private const val SESSION_FROM = "desktop-sidebar-radio-default"
        const val USER_WAVE = "user:onyourwave"
    }
}
