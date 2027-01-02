package com.ymusicfree.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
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
import com.ymusicfree.playback.AudioCache
import com.ymusicfree.playback.StreamResolver
import com.ymusicfree.playback.StreamUrlCache
import com.ymusicfree.spoof.FckCensorEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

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
    val audioCache: AudioCache,
) {
    /** id треков, полностью лежащих в дисковом кэше (иконка в строках треков). */
    val cachedIds: StateFlow<Set<String>> get() = audioCache.cachedIds

    // ExoPlayer можно трогать только из главного потока, поэтому и корутины
    // репозитория живут на Main; сеть и диск уходят в IO внутри suspend-функций.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val resolver = StreamResolver(api, censor, downloads, settings, streamUrlCache) {
        // Ручной офлайн — тоже офлайн: не ходим в сеть за ссылками.
        _isOffline.value || _manualOffline.value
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

    private val _likedIds = MutableStateFlow<Set<String>>(emptySet())
    val likedIds: StateFlow<Set<String>> = _likedIds.asStateFlow()

    private val _dislikedIds = MutableStateFlow<Set<String>>(emptySet())
    val dislikedIds: StateFlow<Set<String>> = _dislikedIds.asStateFlow()

    private val _lyrics = MutableStateFlow<Lyrics?>(null)
    val lyrics: StateFlow<Lyrics?> = _lyrics.asStateFlow()

    private val _lyricsLoading = MutableStateFlow(false)
    val lyricsLoading: StateFlow<Boolean> = _lyricsLoading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()
    private var errorClearJob: Job? = null

    private val _queueSource = MutableStateFlow(QueueSource(QueueKind.OTHER, "Очередь"))
    val queueSource: StateFlow<QueueSource> = _queueSource.asStateFlow()

    private val _shuffleEnabled = MutableStateFlow(false)
    val shuffleEnabled: StateFlow<Boolean> = _shuffleEnabled.asStateFlow()

    /** Режим повтора: 0 — выкл, 1 — очередь, 2 — трек. */
    private val _repeatMode = MutableStateFlow(0)
    val repeatMode: StateFlow<Int> = _repeatMode.asStateFlow()

    /** Оригинальный порядок треков до перемешивания (для корректного shuffle). */
    private var _originalTracks: List<Track> = emptyList()

    /** Событие «сеть вернулась» — ViewModel обновляет плейлисты и экран. */
    private val _networkEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val networkEvents: MutableSharedFlow<Unit> = _networkEvents

    /** Сообщения для баннера UI (например, волна остановилась без сети). */
    private val _userMessages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val userMessages: SharedFlow<String> = _userMessages

    /** Очередь отчётов /plays: переживает потерю сети и перезапуск приложения. */
    private val playReports = PlayReportStore(context)

    // ── Состояние волны ────────────────────────────────────────────────
    private var station: String = USER_WAVE
    private var batchId: String? = null
    /** id активной сессии /rotor/session; null — используется legacy-станция. */
    private var radioSessionId: String? = null
    /** true, пока волна идёт через /rotor/session/... . */
    private var usingSession = false
    /** batchId, к которому относится каждый трек (для feedback после продления). */
    private val trackBatchIds: MutableMap<String, String> = mutableMapOf()
    /** Последние два реально начатых трека в формате id:albumId (старые → новые). */
    private val waveHistory: ArrayDeque<String> = ArrayDeque()
    /** Seeds активной сессии и флаг «настройки менялись» для перезапуска. */
    private var lastWaveSeeds: List<String> = emptyList()
    private var waveSettingsDirty = false
    /** Поле `from` для feedback: зависит от источника волны (плейлист/трек/моя). */
    private var waveFrom: String = SESSION_FROM
    var uid: Long? = null
    private var seenIds: MutableSet<String> = mutableSetOf()
    private var radioStartedSent = false
    private var waveActive = false
    /**
     * Поколение волны: увеличивается при запуске новой волны и при выходе из
     * неё. Асинхронные события (feedback, продление) запоминают поколение и не
     * должны попадать в уже другую сессию.
     */
    private var waveGeneration = 0L
    /** Волну не удалось продлить из-за сети: ждём возврата подключения. */
    private var wavePendingExtend = false
    /** Волна остановилась в конце загруженной пачки именно из-за отсутствия сети. */
    private var waveStoppedOffline = false
    /** Очередь feedback-событий, накопленных без сети в рамках активной волны. */
    private val pendingWaveFeedback = ArrayDeque<PendingWaveFeedback>()
    private var flushingWaveFeedback = false
    /** Следующий переход — служебный (подготовка трека после офлайна), без feedback. */
    private var suppressNextTransitionFeedback = false
    private var previousTrackId: String? = null
    private var previousTrack: Track? = null
    private var previousSource: QueueSource? = null
    /**
     * Сериализует отправку feedback-событий сессии: события создаются в разных
     * корутинах, и без этой блокировки на плохой сети они доходят до сервера
     * вперемешку (skip старого трека после trackStarted нового), что размывает
     * сигнал рекомендаций.
     */
    private val sessionFeedbackMutex = Mutex()
    /** Текущая пара отчётов START/END для сервера Яндекса. */
    private var activePlay: ActivePlay? = null
    private var queueEndHandling = false
    private var extendingWave = false
    private var extendingWaveGeneration = -1L
    /** Для трека, по которому skip уже отправлен из onPlayerError, чтобы не дублировать. */
    private var skipFeedbackSentFor: String? = null
    private var initialized = false
    private var queueRestored = false
    /** Общий результат текущего резолва placeholder'а для перехода и onPlayerError. */
    private var placeholderResolution: CompletableDeferred<Boolean>? = null
    private var lastSnapshotAt = 0L

    // ── Диагностика/защита от ложного офлайна ──────────────────────────
    /** До какого момента не переводим в офлайн: текущий трек уже скачан. */
    private var playbackGraceUntilMs = 0L
    /** Счётчик сетевых сбоев подряд, чтобы не уходить в офлайн с первого. */
    private var connectionFailures = 0
    private var lastConnectionFailureAt = 0L
    /** Результаты фоновых проверок доступности Яндекса. */
    private var probeFailures = 0

    /** id треков, которые реально попали в плейлист плеера (порядок сохранён). */
    private val _addedIds = MutableStateFlow<List<String>>(emptyList())
    val addedIds: StateFlow<List<String>> = _addedIds.asStateFlow()

    init {
        player.addListener(PlayerListener())
        runCatching { audioCache.refresh() }
        registerNetworkMonitor()
        scope.launch {
            settings.current().let { station = it.station }
        }
        // Синхронизируем ручной офлайн из настроек (Datastore) с состоянием репозитория.
        scope.launch {
            settings.flow.collect { settings ->
                _manualOffline.value = settings.manualOffline
                censor.spoofDisabledTracks = settings.spoofDisabledTrackIds
                if (pauseResumeEffect != settings.pauseResumeEffect) {
                    pauseResumeEffect = settings.pauseResumeEffect
                    // Смена эффекта на паузе: возвращаем громкость/скорость и снимаем эквалайзер.
                    if (!player.isPlaying) resetPauseResumeEffectState()
                }
            }
        }
        // Периодическое обновление позиции. Работает и на паузе — иначе
        // перемотка в полноэкранном плеере «отскакивала» назад.
        scope.launch {
            while (true) {
                _positionMs.value = player.currentPosition.coerceAtLeast(0)
                if (player.duration > 0) _durationMs.value = player.duration
                capturePlayPosition()
                // Страховка: если переход был бесшовным и колбэки не пришли,
                // START всё равно уйдёт, пока трек реально играет.
                ensureActivePlayStarted()
                val now = System.currentTimeMillis()
                if (now - lastSnapshotAt > 10_000) {
                    lastSnapshotAt = now
                    if (player.mediaItemCount > 0) saveQueueSnapshot()
                }
                delay(350)
            }
        }
        // Периодическая проверка реальной доступности Яндекса.
        //
        // В офлайне ждём возврата сети. В онлайне проверяем соединение во время
        // воспроизведения: слабая сеть «E» может выглядеть валидной для Android,
        // но не пропускать запросы. Два провала подряд переводят в офлайн.
        scope.launch {
            while (true) {
                delay(20_000)
                if (_manualOffline.value) continue
                if (_isOffline.value) {
                    if (api.probeConnection()) {
                        _isOffline.value = false
                        handleNetworkRestored()
                    }
                } else if (player.isPlaying && !inPlaybackGrace()) {
                    if (api.probeConnection()) {
                        probeFailures = 0
                    } else {
                        probeFailures++
                        if (probeFailures >= 2) enterOffline("фоновая проверка сети")
                    }
                }
            }
        }
        // Дослать отчёты о прослушивании, накопившиеся без сети. Работает и
        // при «формально онлайн», но очень плохом соединении.
        scope.launch {
            while (true) {
                delay(30_000)
                if (!realOffline.value && playReports.hasPending()) {
                    flushPlayReports()
                }
            }
        }
    }

    // ── Воспроизведение ────────────────────────────────────────────────

    /** Сеть недоступна или пользователь включил ручной офлайн. */
    private fun isEffectivelyOffline(): Boolean =
        _isOffline.value || _manualOffline.value

    /** Запуск «Моей волны»: продолжаем живую сессию или создаём новую. */
    suspend fun startWave() {
        val current = settings.current()
        val seeds = waveSeeds(current)
        // Если волна уже играет с теми же настройками, не создаём новую
        // сессию: просто продолжаем текущую (или снимаем паузу).
        val canReuse = waveActive && usingSession && !waveSettingsDirty &&
            !radioSessionId.isNullOrBlank() && seeds == lastWaveSeeds && _tracks.value.isNotEmpty()
        WaveTrace.log(
            "WAVE START",
            "seeds=$seeds lastSeeds=$lastWaveSeeds canReuse=$canReuse waveActive=$waveActive " +
                "usingSession=$usingSession session=$radioSessionId dirty=$waveSettingsDirty " +
                "tracks=${_tracks.value.size} mood=${current.waveMood} diversity=${current.waveDiversity} " +
                "language=${current.waveLanguage} station=${current.station}",
        )
        if (canReuse) {
            if (player.mediaItemCount == 0) {
                setPlaylist(_tracks.value, 0, applyShuffle = false)
            } else if (!player.isPlaying) {
                resumeOrStartPlayback()
            }
            val remaining = player.mediaItemCount - player.currentMediaItemIndex - 1
            WaveTrace.log("WAVE REUSE", "remaining=$remaining extend=${remaining <= 0}")
            if (remaining <= 0) extendWave()
            return
        }

        // Без сети не создаём сессию и не трогаем текущее состояние: старый
        // плейлист/волна должны остаться как были, а ошибка — исчезнуть сама.
        if (isEffectivelyOffline()) {
            WaveTrace.log(
                "WAVE START OFFLINE",
                "seeds=$seeds waveActive=$waveActive usingSession=$usingSession session=$radioSessionId " +
                    "tracks=${_tracks.value.size} mood=${current.waveMood} diversity=${current.waveDiversity} " +
                    "language=${current.waveLanguage} station=${current.station}",
            )
            onError("нет сети для запуска волны")
            return
        }

        // Поколение фиксируем до сети: если за время запроса пользователь
        // запустит другой плейлист/волну, результат не должен перетереть его.
        val startGeneration = waveGeneration
        val newStation = current.station
        _isLoading.value = true
        try {
            val localSeen = mutableSetOf<String>()
            val localBatches = mutableMapOf<String, String>()
            val sessionAttempt = runCatching { api.createWaveSession(seeds) }
            val session = sessionAttempt.getOrNull()
            WaveTrace.log(
                "WAVE SESSION/NEW",
                "seeds=$seeds ok=${sessionAttempt.isSuccess} err=${sessionAttempt.exceptionOrNull()?.message} " +
                    "session=${session?.radioSessionId} batch=${session?.batchId} " +
                    "tracks=${session?.tracks?.size} accepted=${session?.acceptedSeeds} " +
                    "desc=${session?.descriptionSeed} terminated=${session?.terminated} " +
                    "unknown=${session?.unknownSession}",
            )
            val tracks: List<Track>
            var newUsingSession = false
            var newSessionId: String? = null
            var newBatchId: String? = null
            if (session != null && session.radioSessionId.isNotBlank() && session.tracks.isNotEmpty()) {
                newUsingSession = true
                newSessionId = session.radioSessionId
                newBatchId = session.batchId
                tracks = session.tracks.filter { localSeen.add(it.id) }
                if (!session.batchId.isNullOrBlank()) {
                    tracks.forEach { localBatches[it.id] = session.batchId }
                }
                WaveTrace.log(
                    "WAVE SESSION OK",
                    "session=${session.radioSessionId} batch=${session.batchId} tracks=${tracks.size} " +
                        "accepted=${session.acceptedSeeds} desc=${session.descriptionSeed}",
                )
            } else {
                // Старый /rotor/station остаётся запасным путём, если сессии
                // недоступны (например, на старом аккаунте/клиенте).
                WaveTrace.log(
                    "WAVE FALLBACK LEGACY",
                    "reason=session unusable: session=${session?.radioSessionId} " +
                        "tracks=${session?.tracks?.size} accepted=${session?.acceptedSeeds} " +
                        "unknown=${session?.unknownSession} terminated=${session?.terminated} " +
                        "err=${sessionAttempt.exceptionOrNull()?.message}",
                )
                val batch = api.stationTracks(newStation)
                    ?: return onError("не удалось получить очередь волны")
                newBatchId = batch.batchId
                tracks = batch.sequence.mapNotNull { it.track }.filter { localSeen.add(it.id) }
                WaveTrace.log(
                    "WAVE LEGACY OK",
                    "station=$newStation batch=${batch.batchId} rawSeq=${batch.sequence.size} tracks=${tracks.size}",
                )
            }
            if (tracks.isEmpty()) return onError("волна вернула пустую очередь")
            WaveTrace.log(
                "WAVE READY",
                "mode=${if (newUsingSession) "session" else "legacy"} tracks=${tracks.size} " +
                    "ids=${tracks.take(20).joinToString(",") { it.rotorTrackId() }}",
            )
            commitWaveQueue(
                generation = startGeneration,
                tracks = tracks,
                newStation = newStation,
                newSessionId = newSessionId,
                newUsingSession = newUsingSession,
                newBatchId = newBatchId,
                newFrom = SESSION_FROM,
                newSeeds = seeds,
                source = QueueSource(
                    kind = QueueKind.WAVE,
                    title = "Моя волна",
                    subtitle = waveSubtitle(current),
                    coverUri = tracks.firstOrNull()?.cover,
                    context = "radio",
                    contextItem = seeds.joinToString(","),
                    from = SESSION_FROM,
                ),
                startIndex = 0,
                trackBatches = localBatches,
                label = "wave",
            )
        } finally {
            _isLoading.value = false
        }
    }

    /** Запуск «волны на двоих» из выбранной комнаты: seeds multivibe из /wave/rooms. */
    suspend fun startWaveFromRoom(room: com.ymusicfree.data.YandexApi.WaveRoom) {
        if (room.seeds.isEmpty()) return
        if (isEffectivelyOffline()) {
            onError("нет сети для запуска волны")
            return
        }
        val current = settings.current()
        val startGeneration = waveGeneration
        _isLoading.value = true
        try {
            val localSeen = mutableSetOf<String>()
            val session = runCatching { api.createWaveSession(room.seeds) }.getOrNull()
            if (session == null || session.radioSessionId.isBlank() || session.tracks.isEmpty()) {
                return onError("не удалось запустить волну на двоих")
            }
            val tracks = session.tracks.filter { localSeen.add(it.id) }
            commitWaveQueue(
                generation = startGeneration,
                tracks = tracks,
                newStation = current.station,
                newSessionId = session.radioSessionId,
                newUsingSession = true,
                newBatchId = session.batchId,
                newFrom = MULTIWAVE_FROM,
                newSeeds = room.seeds,
                source = QueueSource(
                    kind = QueueKind.WAVE,
                    title = room.name.ifBlank { "Волна на двоих" },
                    subtitle = "Волна на двоих",
                    coverUri = tracks.firstOrNull()?.cover,
                    context = "radio",
                    contextItem = room.seeds.joinToString(","),
                    from = MULTIWAVE_FROM,
                ),
                startIndex = 0,
                trackBatches = emptyMap(),
                label = "wave_room",
            )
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
            val rawTracks = preloadedTracks ?: detail?.tracks?.mapNotNull { it.track } ?: emptyList()
            // Защита от дублей: даже если вышележащий слой (кэш/пагинация/поиск)
            // уже содержит повторы, в очереди один и тот же трек должен быть один раз.
            val tracks = rawTracks.distinctBy { it.id }
            if (tracks.isEmpty()) return onError("плейлист пуст")
            deactivateWave()
            _tracks.value = tracks
            _queueSource.value = QueueSource(
                kind = QueueKind.PLAYLIST,
                title = detail?.title?.ifBlank { "Плейлист" } ?: "Плейлист",
                subtitle = "${tracks.size} треков",
                coverUri = detail?.coverUri ?: tracks.firstOrNull()?.cover,
                context = "playlist",
                contextItem = "$uid:$kind",
                playlistId = "$uid:$kind",
                from = "desktop-playlist-playlist-default",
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
                val merged = wantedIds.mapNotNull { byId[it] ?: cached[it] }.distinctBy { it.id }
                if (merged.isNotEmpty()) cache.mergeLikedTracks(merged)
                merged
            }
            if (tracks.isEmpty()) {
                return onError(if (realOffline.value) "лайкнутые треки не скачаны" else "нет лайкнутых треков")
            }
            deactivateWave()
            _queueSource.value = QueueSource(
                kind = QueueKind.LIKED,
                title = "Мне нравится",
                subtitle = "${ids.size} треков",
                coverUri = tracks.firstOrNull()?.cover,
                context = "playlist",
                contextItem = "$id:$LIKED_PLAYLIST_KIND",
                playlistId = "$id:$LIKED_PLAYLIST_KIND",
                from = "desktop-playlist-playlist-default",
            )
            setPlaylist(tracks, startIndex)
        } finally {
            _isLoading.value = false
        }
    }

    /** Воспроизведение «Мои дизлайки». */
    suspend fun playDisliked(startIndex: Int = 0) {
        _isLoading.value = true
        try {
            val id = uid ?: runCatching { api.accountUid() }.getOrNull()?.also { uid = it }
                ?: return onError("нужен вход в аккаунт")
            val ids = dislikedIdsOrdered(refresh = !realOffline.value)
            if (ids.isEmpty()) return onError("нет дизлайкнутых треков")
            val wantedIds = if (_shuffleEnabled.value) ids else ids.take(50)
            val cached = cache.dislikedTracks().associateBy { it.id }
            val tracks = if (realOffline.value) {
                wantedIds.mapNotNull { cached[it] }
            } else {
                val fetched = runCatching { api.dislikedTracksByIds(id, wantedIds) }
                    .getOrDefault(emptyList())
                val byId = fetched.associateBy { it.id }
                val merged = wantedIds.mapNotNull { byId[it] ?: cached[it] }.distinctBy { it.id }
                if (merged.isNotEmpty()) cache.mergeDislikedTracks(merged)
                merged
            }
            if (tracks.isEmpty()) {
                return onError(if (realOffline.value) "дизлайкнутые треки не скачаны" else "нет дизлайкнутых треков")
            }
            deactivateWave()
            _queueSource.value = QueueSource(
                kind = QueueKind.DISLIKED,
                title = "Мои дизлайки",
                subtitle = "${ids.size} треков",
                coverUri = tracks.firstOrNull()?.cover,
                context = "other",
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

    /**
     * Встраивает несколько треков в очередь сразу после текущего, сохраняя их
     * порядок. Исходный остаток очереди сдвигается за вставленные треки.
     * Ссылки резолвятся лениво при переходе.
     */
    suspend fun playNextAll(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        if (player.mediaItemCount == 0) {
            setPlaylist(tracks, 0)
            return
        }
        val index = (player.currentMediaItemIndex + 1).coerceIn(0, player.mediaItemCount)
        // Добавляем в плейер в обратном порядке, чтобы итоговый порядок совпал с `tracks`.
        for (i in tracks.indices.reversed()) {
            player.addMediaItem(index, mediaItem(placeholderUrl(tracks[i].id), spoofed(tracks[i])))
        }
        val tracksList = _tracks.value.toMutableList()
        val at = index.coerceIn(0, tracksList.size)
        tracksList.addAll(at, tracks)
        _tracks.value = tracksList
        if (_originalTracks.isNotEmpty()) {
            val original = _originalTracks.toMutableList()
            val currentId = currentTrackId()
            val atOrig = original.indexOfFirst { it.id == currentId }
                .takeIf { it >= 0 }
                ?.plus(1)
                ?: original.size
            original.addAll(atOrig.coerceIn(0, original.size), tracks)
            _originalTracks = original
        }
        _addedIds.value = _addedIds.value.toMutableList()
            .also { it.addAll(at, tracks.map { it.id }) }
    }

    /**
     * Добавляет несколько треков в конец очереди, сохраняя их порядок.
     */
    suspend fun addToQueueAll(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        if (player.mediaItemCount == 0) {
            setPlaylist(tracks, 0)
            return
        }
        val index = player.mediaItemCount
        for (track in tracks) {
            player.addMediaItem(index, mediaItem(placeholderUrl(track.id), spoofed(track)))
            index.inc()
        }
        _tracks.value = _tracks.value + tracks
        if (_originalTracks.isNotEmpty()) _originalTracks = _originalTracks + tracks
        _addedIds.value = _addedIds.value + tracks.map { it.id }
    }

    /**
     * Запуск волны на основе плейлиста.
     *
     * Официальный API описывает станцию сущности как `<type>:<id>`, то есть
     * для плейлиста это `playlist:<kind>`. Раньше мы отправляли
     * `playlist:<kind>:<uid>`, и сервер молча игнорировал seed — волна
     * получалась обычной или пустой. Пробуем канонический вариант первым,
     * а формы с uid оставляем запасными для чужих плейлистов.
     */
    suspend fun startWaveFromPlaylist(kind: Long, uid: Long, title: String, coverUri: String?) {
        val newFrom = if (uid != 0L) {
            "desktop-radio-playlist-${uid}_$kind-default"
        } else {
            SESSION_FROM
        }
        if (isEffectivelyOffline()) {
            WaveTrace.log(
                "WAVE PLAYLIST OFFLINE",
                "kind=$kind uid=$uid title=$title from=$newFrom waveActive=$waveActive session=$radioSessionId",
            )
            onError("нет сети для запуска волны")
            return
        }
        val startGeneration = waveGeneration
        _isLoading.value = true
        try {
            val localSeen = mutableSetOf<String>()
            val localBatches = mutableMapOf<String, String>()
            val candidates = buildList {
                // Официальный клиент (HAR) использует `playlist:<uid>_<kind>`.
                if (uid != 0L) add("playlist:${uid}_$kind")
                add("playlist:$kind")
                if (uid != 0L) {
                    add("playlist:$uid:$kind")
                    add("playlist:$kind:$uid")
                }
            }
            WaveTrace.log(
                "WAVE PLAYLIST START",
                "kind=$kind uid=$uid title=$title from=$newFrom",
            )
            var session: com.ymusicfree.data.RotorSessionResult? = null
            var acceptedStation: String? = null
            for (candidate in candidates) {
                val attemptResult = runCatching { api.createWaveSession(listOf(candidate)) }
                val attempt = attemptResult.getOrNull()
                Log.d(
                    TAG,
                    "wave playlist seed=$candidate session=${attempt?.radioSessionId} " +
                        "tracks=${attempt?.tracks?.size} accepted=${attempt?.acceptedSeeds} " +
                        "desc=${attempt?.descriptionSeed}",
                )
                val seedAccepted = attempt != null && (
                    attempt.acceptedSeeds.isEmpty() || attempt.acceptedSeeds.any { it == candidate }
                    )
                WaveTrace.log(
                    "WAVE PLAYLIST SESSION",
                    "seed=$candidate ok=${attemptResult.isSuccess} err=${attemptResult.exceptionOrNull()?.message} " +
                        "session=${attempt?.radioSessionId} batch=${attempt?.batchId} " +
                        "tracks=${attempt?.tracks?.size} accepted=${attempt?.acceptedSeeds} " +
                        "seedAccepted=$seedAccepted desc=${attempt?.descriptionSeed} " +
                        "terminated=${attempt?.terminated} unknown=${attempt?.unknownSession}",
                )
                if (attempt != null && seedAccepted &&
                    attempt.radioSessionId.isNotBlank() && attempt.tracks.isNotEmpty()
                ) {
                    session = attempt
                    acceptedStation = candidate
                    break
                }
            }
            val tracks: List<Track>
            val modeStation: String
            var modeUsingSession = false
            var modeSessionId: String? = null
            var modeBatchId: String? = null
            if (session != null) {
                modeUsingSession = true
                modeSessionId = session.radioSessionId
                modeBatchId = session.batchId
                modeStation = acceptedStation ?: candidates.first()
                tracks = session.tracks.filter { localSeen.add(it.id) }
                if (!session.batchId.isNullOrBlank()) {
                    tracks.forEach { localBatches[it.id] = session.batchId }
                }
                WaveTrace.log(
                    "WAVE PLAYLIST SESSION OK",
                    "station=$modeStation session=${session.radioSessionId} batch=${session.batchId} tracks=${tracks.size}",
                )
            } else {
                // Fallback на старую станцию, если ротор-сессия недоступна.
                WaveTrace.log(
                    "WAVE PLAYLIST FALLBACK LEGACY",
                    "reason=no accepted session seeds candidates=$candidates",
                )
                var batch: StationTracksResult? = null
                var legacyStation: String? = null
                for (candidate in candidates) {
                    val attempt = api.stationTracks(candidate)
                    Log.d(
                        TAG,
                        "wave playlist station=$candidate tracks=${attempt?.sequence?.size}",
                    )
                    WaveTrace.log(
                        "WAVE PLAYLIST STATION",
                        "station=$candidate batch=${attempt?.batchId} seq=${attempt?.sequence?.size}",
                    )
                    if (attempt != null && attempt.sequence.isNotEmpty()) {
                        batch = attempt
                        legacyStation = candidate
                        break
                    }
                }
                if (batch == null) return onError("не удалось получить волну по плейлисту")
                modeBatchId = batch.batchId
                modeStation = legacyStation ?: candidates.first()
                tracks = batch.sequence.mapNotNull { it.track }.filter { localSeen.add(it.id) }
            }
            if (tracks.isEmpty()) return onError("волна по плейлисту вернула пустую очередь")
            WaveTrace.log(
                "WAVE PLAYLIST READY",
                "mode=${if (modeUsingSession) "session" else "legacy"} station=$modeStation tracks=${tracks.size} " +
                    "ids=${tracks.take(20).joinToString(",") { it.rotorTrackId() }}",
            )
            commitWaveQueue(
                generation = startGeneration,
                tracks = tracks,
                newStation = modeStation,
                newSessionId = modeSessionId,
                newUsingSession = modeUsingSession,
                newBatchId = modeBatchId,
                newFrom = newFrom,
                newSeeds = emptyList(),
                source = QueueSource(
                    kind = QueueKind.WAVE,
                    title = title.ifBlank { "Волна по плейлисту" },
                    subtitle = "Сгенерировано из плейлиста · ${tracks.size} треков",
                    coverUri = coverUri ?: tracks.firstOrNull()?.cover,
                    context = "radio",
                    contextItem = if (uid != 0L) "playlist:${uid}_$kind" else "playlist:$kind",
                    from = newFrom,
                ),
                startIndex = -1,
                trackBatches = localBatches,
                label = "playlist",
            )
        } finally {
            _isLoading.value = false
        }
    }

    /** Запуск волны на основе одного трека: используется track:id как seed ротор-сессии. */
    suspend fun startWaveFromTrack(trackId: String, trackTitle: String, coverUri: String?) {
        val newFrom = "desktop-radio-track-$trackId-default"
        if (isEffectivelyOffline()) {
            WaveTrace.log(
                "WAVE TRACK OFFLINE",
                "trackId=$trackId title=$trackTitle from=$newFrom waveActive=$waveActive session=$radioSessionId",
            )
            onError("нет сети для запуска волны")
            return
        }
        val startGeneration = waveGeneration
        val seedStation = "track:$trackId"
        val seed = seedStation
        _isLoading.value = true
        try {
            val localSeen = mutableSetOf<String>()
            val localBatches = mutableMapOf<String, String>()
            WaveTrace.log(
                "WAVE TRACK START",
                "trackId=$trackId title=$trackTitle seed=$seed from=$newFrom",
            )
            val sessionAttempt = runCatching { api.createWaveSession(listOf(seed)) }
            val session = sessionAttempt.getOrNull()
            WaveTrace.log(
                "WAVE TRACK SESSION",
                "seed=$seed ok=${sessionAttempt.isSuccess} err=${sessionAttempt.exceptionOrNull()?.message} " +
                    "session=${session?.radioSessionId} batch=${session?.batchId} " +
                    "tracks=${session?.tracks?.size} accepted=${session?.acceptedSeeds} " +
                    "desc=${session?.descriptionSeed} terminated=${session?.terminated} " +
                    "unknown=${session?.unknownSession}",
            )
            val tracks: List<Track>
            var modeUsingSession = false
            var modeSessionId: String? = null
            var modeBatchId: String? = null
            if (session != null && session.radioSessionId.isNotBlank() && session.tracks.isNotEmpty()) {
                modeUsingSession = true
                modeSessionId = session.radioSessionId
                modeBatchId = session.batchId
                tracks = session.tracks.filter { localSeen.add(it.id) }
                if (!session.batchId.isNullOrBlank()) {
                    tracks.forEach { localBatches[it.id] = session.batchId }
                }
            } else {
                // Fallback на старую станцию, если ротор-сессия недоступна.
                WaveTrace.log(
                    "WAVE TRACK FALLBACK LEGACY",
                    "reason=session unusable: session=${session?.radioSessionId} " +
                        "tracks=${session?.tracks?.size} accepted=${session?.acceptedSeeds} " +
                        "err=${sessionAttempt.exceptionOrNull()?.message}",
                )
                val batch = api.stationTracks(seedStation)
                    ?: return onError("не удалось получить волну по треку")
                modeBatchId = batch.batchId
                tracks = batch.sequence.mapNotNull { it.track }.filter { localSeen.add(it.id) }
                WaveTrace.log(
                    "WAVE TRACK LEGACY OK",
                    "station=$seedStation batch=${batch.batchId} rawSeq=${batch.sequence.size} tracks=${tracks.size}",
                )
            }
            if (tracks.isEmpty()) return onError("волна по треку вернула пустую очередь")
            WaveTrace.log(
                "WAVE TRACK READY",
                "mode=${if (modeUsingSession) "session" else "legacy"} station=$seedStation tracks=${tracks.size} " +
                    "ids=${tracks.take(20).joinToString(",") { it.rotorTrackId() }}",
            )
            commitWaveQueue(
                generation = startGeneration,
                tracks = tracks,
                newStation = seedStation,
                newSessionId = modeSessionId,
                newUsingSession = modeUsingSession,
                newBatchId = modeBatchId,
                newFrom = newFrom,
                newSeeds = emptyList(),
                source = QueueSource(
                    kind = QueueKind.WAVE,
                    title = trackTitle.ifBlank { "Волна по треку" },
                    subtitle = "Сгенерировано из трека · ${tracks.size} треков",
                    coverUri = coverUri ?: tracks.firstOrNull()?.cover,
                    context = "radio",
                    contextItem = "track:$trackId",
                    from = newFrom,
                ),
                startIndex = -1,
                trackBatches = localBatches,
                label = "track",
            )
        } finally {
            _isLoading.value = false
        }
    }

    /**
     * Коммитит успешно полученную волну: до этого момента состояние старой
     * очереди/сессии не меняется. Ссылку стартового трека резолвим тоже до
     * мутаций, чтобы сбой резолва не оставил «волну без плеера».
     */
    private suspend fun commitWaveQueue(
        generation: Long,
        tracks: List<Track>,
        newStation: String,
        newSessionId: String?,
        newUsingSession: Boolean,
        newBatchId: String?,
        newFrom: String,
        newSeeds: List<String>,
        source: QueueSource,
        startIndex: Int,
        trackBatches: Map<String, String>,
        label: String,
    ) {
        if (tracks.isEmpty()) {
            WaveTrace.log("WAVE COMMIT DROP", "label=$label reason=empty tracks generation=$generation")
            return
        }
        if (generation != waveGeneration) {
            WaveTrace.log(
                "WAVE COMMIT DROP",
                "label=$label reason=stale before-resolve generation=$generation current=$waveGeneration " +
                    "waveActive=$waveActive tracks=${tracks.size}",
            )
            return
        }
        val safeStart = startIndex.coerceIn(0, tracks.lastIndex)
        val startTrack = tracks[safeStart]
        val startUrl = resolveForPlayback(startTrack)
        if (generation != waveGeneration) {
            WaveTrace.log(
                "WAVE COMMIT DROP",
                "label=$label reason=stale after-resolve generation=$generation current=$waveGeneration " +
                    "waveActive=$waveActive tracks=${tracks.size}",
            )
            return
        }
        if (startUrl == null) {
            WaveTrace.log(
                "WAVE COMMIT FAIL",
                "label=$label reason=no-start-url generation=$generation track=${startTrack.id}",
            )
            onError("не удалось получить ссылку на стартовый трек")
            return
        }
        deactivateWave()
        forgetPreviousTrack()
        station = newStation
        radioSessionId = newSessionId
        usingSession = newUsingSession
        batchId = newBatchId
        lastWaveSeeds = newSeeds
        waveSettingsDirty = false
        waveFrom = newFrom
        radioStartedSent = false
        seenIds = tracks.mapTo(mutableSetOf()) { it.id }
        trackBatchIds.clear()
        trackBatchIds.putAll(trackBatches)
        waveHistory.clear()
        wavePendingExtend = false
        waveStoppedOffline = false
        waveActive = true
        // Волна не восстанавливается при следующем запуске.
        cache.clearQueue()
        // Волна сама по себе случайная: ручной shuffle ей не нужен.
        _shuffleEnabled.value = false
        _originalTracks = emptyList()
        _tracks.value = tracks
        _queueSource.value = source
        WaveTrace.log(
            "WAVE COMMIT",
            "label=$label generation=$waveGeneration mode=${if (newUsingSession) "session" else "legacy"} " +
                "session=$newSessionId batch=$newBatchId station=$newStation tracks=${tracks.size} " +
                "start=${startTrack.rotorTrackId()}",
        )
        setPlaylist(tracks, startIndex, applyShuffle = false, preResolvedStartUrl = startUrl)
    }

    /**
     * Выход из волны в обычную очередь: увеличивает поколение, чтобы
     * запоздавшие feedback/продление не попали в новую сессию, и закрывает
     * текущее прослушивание, пока известны сессия и батч волны.
     */
    private fun deactivateWave() {
        if (activePlay?.source?.kind == QueueKind.WAVE) {
            capturePlayPosition()
            finalizeActivePlay(changeReason = "other_track")
        }
        waveGeneration++
        resetWaveState()
    }

    private fun resetWaveState() {
        waveActive = false
        radioStartedSent = false
        usingSession = false
        radioSessionId = null
        batchId = null
        trackBatchIds.clear()
        waveHistory.clear()
        seenIds = mutableSetOf()
        lastWaveSeeds = emptyList()
        waveSettingsDirty = false
        waveFrom = SESSION_FROM
        wavePendingExtend = false
        waveStoppedOffline = false
        extendingWave = false
        extendingWaveGeneration = -1L
        skipFeedbackSentFor = null
        pendingWaveFeedback.clear()
    }

    /** Воспроизведение произвольного списка треков. */
    suspend fun playTracks(
        tracks: List<Track>,
        startIndex: Int = 0,
        source: QueueSource? = null,
        keepStart: Boolean = false,
    ) {
        if (tracks.isEmpty()) return
        deactivateWave()
        if (source != null) _queueSource.value = source
        setPlaylist(tracks, startIndex, keepStart = keepStart)
    }

    /** Официальный (не подменённый) URL потока: кэш → get-file-info → download-info. */
    private suspend fun resolveOriginalUrl(track: Track, quality: String): String? {
        streamUrlCache.get(track.id, quality)?.let { return it }
        val url = runCatching {
            val streamUrl = api.getFileInfoUrls(
                track.id,
                quality,
                "mp3",
                isUgc = track.isUgc,
            ).firstOrNull()
            if (streamUrl != null) {
                streamUrl
            } else {
                api.downloadInfo(track.id).maxByOrNull { it.bitrateInKbps }?.let {
                    api.directLink(it.downloadInfoUrl, it.codec)
                }
            }
        }.getOrNull() ?: return null
        streamUrlCache.put(track.id, quality, url)
        return url
    }

    /**
     * Воспроизведение трека в оригинале (без подмены FckCensor) без потери
     * текущей очереди и волны.
     *
     * Трек не заменяет очередь: если он уже есть в плеере, подставляем
     * официальный URL только в его элемент и переходим на него; иначе
     * добавляем трек в конец очереди. Источник очереди и активная сессия
     * волны сохраняются, а следующие переходы снова идут через обычный
     * резолвер (с подменами), если для трека не включён постоянный отказ
     * от подмены.
     */
    suspend fun playTrackOriginal(track: Track) {
        if (_isOffline.value || _manualOffline.value) return onError("для оригинала нужен интернет")
        _isLoading.value = true
        try {
            val quality = runCatching { settings.current().streamQuality }.getOrDefault("hq")
            val url = resolveOriginalUrl(track, quality)
            if (url == null) return onError("не удалось получить ссылку на оригинал")

            val queue = _tracks.value
            val existingIndex = queue.indexOfFirst { it.id == track.id }
            val playableCount = minOf(queue.size, player.mediaItemCount)
            if (queue.isNotEmpty() && existingIndex in 0 until playableCount) {
                // Трек уже в очереди: меняем только его элемент, волна и
                // остальные элементы остаются на месте.
                player.replaceMediaItem(existingIndex, mediaItem(url, spoofed(track)))
                player.shuffleModeEnabled = false
                applyPlayerRepeatMode()
                player.prepare()
                player.seekTo(existingIndex, 0)
                player.play()
                ensureService()
                _currentIndex.value = existingIndex
                _currentTrack.value = spoofed(track)
                applyTrackDuration(track)
            } else if (queue.isEmpty() || player.mediaItemCount == 0) {
                // Очереди нет: единственный трек, источник очереди не меняем.
                _tracks.value = listOf(track)
                _originalTracks = listOf(track)
                _addedIds.value = listOf(track.id)
                player.setMediaItems(listOf(mediaItem(url, spoofed(track))), 0, 0)
                player.shuffleModeEnabled = false
                applyPlayerRepeatMode()
                player.prepare()
                player.seekTo(0, 0)
                player.play()
                ensureService()
                _currentIndex.value = 0
                _currentTrack.value = spoofed(track)
                applyTrackDuration(track)
            } else {
                // Трека нет в очереди: добавляем в конец, сохраняя волну.
                val newIndex = player.mediaItemCount
                player.addMediaItem(mediaItem(url, spoofed(track)))
                _tracks.value = queue + track
                _addedIds.value = _addedIds.value + track.id
                if (_originalTracks.isNotEmpty()) _originalTracks = _originalTracks + track
                player.shuffleModeEnabled = false
                applyPlayerRepeatMode()
                player.prepare()
                player.seekTo(newIndex, 0)
                player.play()
                ensureService()
                _currentIndex.value = newIndex
                _currentTrack.value = spoofed(track)
                applyTrackDuration(track)
            }
            saveQueueSnapshot()
        } finally {
            _isLoading.value = false
        }
    }

    /**
     * Переприменяет подмену после изменения персонального запрета подмены
     * для трека. Если трек играет сейчас, его источник перерезолвивается
     * с сохранением позиции и состояния воспроизведения.
     */
    fun applySpoofOverride(trackId: String) {
        _tracks.value = _tracks.value.map { if (it.id == trackId) spoofed(it) else it }
        _currentTrack.value = _currentTrack.value?.let { if (it.id == trackId) spoofed(it) else it }
        saveQueueSnapshot()
        if (currentTrackId() != trackId) return
        scope.launch {
            val index = player.currentMediaItemIndex
            if (index < 0 || index >= player.mediaItemCount) return@launch
            val track = _tracks.value.firstOrNull { it.id == trackId } ?: return@launch
            // Пока трек не начинал играть, можно просто перерезолвить; иначе
            // сохраняем позицию, чтобы смена источника не отбрасывала к началу.
            val url = resolveForPlayback(track) ?: return@launch
            if (player.currentMediaItemIndex != index ||
                player.currentMediaItem?.localConfiguration?.tag != trackId
            ) {
                return@launch
            }
            val position = player.currentPosition.coerceAtLeast(0)
            val shouldPlay = player.playWhenReady || player.isPlaying
            player.replaceMediaItem(index, mediaItem(url, spoofed(track)))
            player.prepare()
            player.seekTo(index, position)
            if (shouldPlay) player.play()
            _currentTrack.value = spoofed(track)
        }
    }

    suspend fun playAlbum(album: Album, tracks: List<Track>, startIndex: Int = 0) {
        if (tracks.isEmpty()) return onError("альбом пуст")
        deactivateWave()
        _tracks.value = tracks
        _queueSource.value = QueueSource(
            kind = QueueKind.ALBUM,
            title = album.title.ifBlank { "Альбом" },
            subtitle = album.artistNames.ifBlank { album.year?.toString() ?: "Альбом" },
            coverUri = album.cover ?: tracks.firstOrNull()?.cover,
            context = "album",
            contextItem = album.id.takeIf { it != 0L }?.toString(),
            albumId = album.id.takeIf { it != 0L },
            from = "desktop-album-album-default",
        )
        setPlaylist(tracks, startIndex)
    }

    suspend fun playArtist(artist: Artist, tracks: List<Track>, startIndex: Int = 0) {
        if (tracks.isEmpty()) return onError("у исполнителя нет доступных треков")
        deactivateWave()
        _tracks.value = tracks
        _queueSource.value = QueueSource(
            kind = QueueKind.ARTIST,
            title = artist.name.ifBlank { "Исполнитель" },
            subtitle = "${tracks.size} треков",
            coverUri = artist.coverUri ?: tracks.firstOrNull()?.cover,
            context = "artist",
            contextItem = artist.id.takeIf { it != 0L }?.toString(),
            from = "desktop-artist-artist-default",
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
        deactivateWave()
        _tracks.value = tracks
        _queueSource.value = QueueSource(
            kind = QueueKind.DOWNLOADED,
            title = "Скачанные",
            subtitle = "${tracks.size} треков",
            coverUri = tracks.firstOrNull()?.cover,
            context = "other",
        )
        setPlaylist(tracks, 0)
    }

    /** Подключает Media3-контроллер, чтобы сервис показал уведомление. */
    private fun ensureService() {
        runCatching { connectService() }
    }

    /**
     * Выход из IDLE/ENDED и запуск воспроизведения.
     *
     * У ExoPlayer `prepare()` — no-op, если плеер уже не в IDLE, поэтому
     * повторный вызов безопасен. Без `prepare()` после ошибки или конца
     * очереди `play()` лишь выставляет playWhenReady и звук не начинается.
     */
    private fun prepareAndPlay() {
        player.prepare()
        player.play()
        ensureService()
    }

    /** Продолжает воспроизведение; после STATE_ENDED сначала перематывает на начало текущего трека. */
    private fun resumeOrStartPlayback() {
        if (player.mediaItemCount == 0) return
        if (player.playbackState == Player.STATE_ENDED) {
            player.seekTo(player.currentMediaItemIndex.coerceAtLeast(0), 0L)
        }
        prepareAndPlay()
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
     * @param preResolvedStartUrl уже полученная ссылка стартового трека (коммит
     *                             волны резолвит её до смены состояния).
     */
    private suspend fun setPlaylist(
        tracks: List<Track>,
        startIndex: Int,
        applyShuffle: Boolean = true,
        keepStart: Boolean = false,
        preResolvedStartUrl: String? = null,
    ) {
        if (tracks.isEmpty()) {
            return onError("нет треков для воспроизведения")
        }
        // Единая точка защиты очереди от дублей: перемешивание, переходы
        // next/previous и список очереди работают по `_tracks`, поэтому
        // повтор id здесь гарантированно превращался бы в «размножение»
        // треков после shuffle. Ручное «добавить в очередь» идёт мимо
        // setPlaylist и по-прежнему может добавить трек повторно.
        val uniqueTracks = tracks.distinctBy { it.id }

        val shuffle = applyShuffle && _shuffleEnabled.value
        val queue = when {
            !shuffle -> uniqueTracks
            keepStart && startIndex >= 0 -> shuffledKeepingIndex(uniqueTracks, startIndex)
            else -> uniqueTracks.shuffled()
        }

        // Решаем URL только для стартового трека немедленно.
        // Остальные получают заглушку и резолвятся лениво при переходе.
        // Резолв — до любых мутаций: если сети/ссылки нет, старая очередь
        // и текущее воспроизведение остаются нетронутыми.
        val safeStart = if (shuffle && !keepStart) 0 else startIndex.coerceIn(0, queue.lastIndex)
        val startTrack = queue[safeStart]
        val startUrl = preResolvedStartUrl ?: resolveForPlayback(startTrack)
        if (startUrl == null) {
            return onError("не удалось получить ссылку на стартовый трек")
        }

        // Новая очередь — закрываем прослушивание предыдущего трека как
        // other_track, иначе его END потеряется при замене media items.
        capturePlayPosition()
        finalizeActivePlay(changeReason = "other_track")

        if (applyShuffle) _originalTracks = uniqueTracks
        _tracks.value = queue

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
        player.setMediaItems(items, safeStart, 0)
        // Всегда false: порядок очереди задаём сами через `queue`.
        player.shuffleModeEnabled = false
        applyPlayerRepeatMode()
        player.prepare()
        player.play()
        ensureService()
        _currentIndex.value = player.currentMediaItemIndex
        _currentTrack.value = addedTracks.getOrNull(player.currentMediaItemIndex)
            ?: addedTracks.getOrNull(safeStart)
            ?: addedTracks.firstOrNull()
        applyTrackDuration(_currentTrack.value)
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
                // Пока шёл резолв, очередь могли заменить (новая волна/плейлист):
                // не подменяем чужой элемент по старому индексу.
                if (index < player.mediaItemCount &&
                    player.getMediaItemAt(index).localConfiguration?.tag == track.id
                ) {
                    player.replaceMediaItem(index, mediaItem(url, spoofed(track)))
                }
            }
            // Небольшая пауза между запросами, чтобы не нагружать сервер.
            delay(200)
        }
    }

    /** Задача последовательной предзагрузки грядущих треков очереди в дисковый кэш. */
    private var cachePrefetchJob: Job? = null

    /**
     * Последовательно (не более одной загрузки разом, как и у текущего трека)
     * складывает грядущие треки очереди в дисковый кэш. При смене текущего
     * трека задача отменяется и запускается заново — приоритет у текущего.
     */
    private fun restartCachePrefetch() {
        cachePrefetchJob?.cancel()
        val currentId = currentTrackId() ?: return
        val queue = _tracks.value
        val start = queue.indexOfFirst { it.id == currentId }
        if (start < 0) return
        val upcoming = queue.drop(start + 1).take(8)
        if (upcoming.isEmpty()) return
        cachePrefetchJob = scope.launch {
            for (track in upcoming) {
                if (!isActive) break
                if (audioCache.isCached(track.id) || downloads.isDownloaded(track.id)) continue
                val url = runCatching { resolveForPlayback(track) }.getOrNull() ?: continue
                if (!url.startsWith("http", ignoreCase = true)) continue
                withContext(Dispatchers.IO) {
                    audioCache.preload(url, track.id) { !isActive }
                }
                if (!isActive) break
            }
        }
    }

    /**
     * Запускает конкретный трек очереди. Ищем по id в таймлайне плеера:
     * часть треков может быть недоступна и не попадать в MediaItem.
     */
    fun jumpTo(trackId: String) {
        val index = (0 until player.mediaItemCount)
            .firstOrNull { player.getMediaItemAt(it).localConfiguration?.tag as? String == trackId }
        if (index != null) {
            capturePlayPosition()
            player.seekTo(index, 0)
            prepareAndPlay()
            _currentIndex.value = index
            _currentTrack.value = _tracks.value.firstOrNull { it.id == trackId }?.let { spoofed(it) }
        }
    }

    suspend fun resolveForPlayback(track: Track): String? = resolver.resolve(track)

    /**
     * Применяет подмену метаданных к треку.
     * Возвращает тот же трек, если спуфа нет.
     */
    fun spoofed(track: Track): Track = censor.spoofTrack(track) ?: track

    /**
     * Выставляет длительность трека для UI.
     *
     * У удалённых треков и локальных подмен `durationMs` часто равен 0, а
     * ExoPlayer не всегда знает длительность (например, для ADTS AAC).
     * В таком случае читаем её из локального файла через MediaMetadataRetriever.
     */
    private fun applyTrackDuration(track: Track?) {
        val known = track?.durationMs ?: 0L
        if (known > 0) {
            _durationMs.value = known
            return
        }
        _durationMs.value = 0L
        val id = track?.id ?: return
        scope.launch {
            val ms = localDurationMs(id) ?: return@launch
            if (currentTrackId() == id) {
                _durationMs.value = ms
                Log.d(TAG, "local duration for $id: ${ms}ms")
            }
        }
    }

    private suspend fun localDurationMs(trackId: String): Long? = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val url = censor.localFileUrl(trackId) ?: return@withContext null
        val path = Uri.parse(url).path ?: return@withContext null
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(path)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.takeIf { it > 0 }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun placeholderUrl(trackId: String): String = "$PLACEHOLDER_URL_PREFIX$trackId"

    /** Схема URI для трассировки без утечки пути/параметров ссылки. */
    private fun uriSchemeOf(uri: String?): String {
        if (uri == null) return "none"
        return uri.substringBefore(":", missingDelimiterValue = "none")
    }

    /**
     * URI, который ExoPlayer реально пытался открыть при ошибке, из DataSpec.
     * Нужен, чтобы отличить устаревшую ошибку старого placeholder'а от ошибки
     * уже подставленного реального URL.
     */
    private fun failedDataSourceUri(error: PlaybackException): String? {
        var cause: Throwable? = error.cause
        val visited = HashSet<Throwable>()
        while (cause != null && visited.add(cause)) {
            if (cause is HttpDataSource.HttpDataSourceException) {
                return cause.dataSpec.uri.toString()
            }
            cause = cause.cause
        }
        return null
    }

    /** Уникальный id для каждого MediaItem: по нему MediaSession обновляет уведомление. */
    private var mediaItemSeq = 0L

    private fun mediaItem(url: String, track: Track): MediaItem {
        val coverUri = track.cover?.let { coverId ->
            val coverUrl = YandexApi.coverUrl(coverId)
            // Сначала ищем локально кэшированную обложку, чтобы медиа-уведомление
            // и фон полноэкранного плеера не качали её повторно.
            val localFile = File(context.cacheDir, "import/cover_${track.id}.jpg")
            if (localFile.exists()) Uri.fromFile(localFile) else Uri.parse(coverUrl)
        }

        return MediaItem.Builder()
            // Пустой mediaId у всех элементов не даёт Media3 понять, что
            // текущий трек сменился, и уведомление может «залипнуть» на
            // предыдущих метаданных. Индекс делает id уникальным даже для
            // дублей одного трека в очереди.
            .setMediaId("${track.id}:${mediaItemSeq++}")
            .setUri(url)
            .setTag(track.id)
            .apply {
                // Сетевые ссылки читаются через дисковый кэш по стабильному ключу
                // трека: повторное прослушивание и предзагрузка не качают заново.
                if (url.startsWith("http", ignoreCase = true)) {
                    setCustomCacheKey(audioCache.cacheKey(track.id))
                }
            }
            .setMediaMetadata(
                androidx.media3.common.MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.artistNames)
                    .setAlbumTitle(track.albumTitle)
                    .setArtworkUri(coverUri)
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .build(),
            )
            .build()
    }

    /** Трек, который проигрывается сейчас. */
    fun currentTrackId(): String? =
        player.currentMediaItem?.localConfiguration?.tag as? String
            ?: _currentTrack.value?.id

    fun play() {
        if (player.mediaItemCount == 0) {
            scope.launch { playCurrentFromState() }
            return
        }
        val uri = player.currentMediaItem?.localConfiguration?.uri?.toString()
        if (uri?.startsWith("placeholder://") == true) {
            // Резолвер сам подготовит и запустит плеер после замены элемента.
            player.play()
            ensureService()
            scope.launch { playCurrentPlaceholder() }
            return
        }
        resumeWithEffect()
    }

    fun pause() = applyPauseEffect()

    fun toggle() {
        if (player.mediaItemCount == 0) {
            scope.launch { playCurrentFromState() }
            return
        }
        val uri = player.currentMediaItem?.localConfiguration?.uri?.toString()
        if (uri?.startsWith("placeholder://") == true) {
            player.play()
            ensureService()
            scope.launch { playCurrentPlaceholder() }
            return
        }
        if (player.isPlaying) {
            applyPauseEffect()
        } else {
            resumeWithEffect()
        }
    }

    // ── Эффект при паузе/продолжении ───────────────────────────────────

    /** Текущий эффект паузы/продолжения из настроек ("none"/"fade"/"slowdown"/"underwater"). */
    @Volatile
    private var pauseResumeEffect: String = "none"
    private var pauseResumeEffectJob: Job? = null
    private var underwaterEqualizer: Equalizer? = null
    private var underwaterBass: BassBoost? = null

    private suspend fun rampVolume(from: Float, to: Float, durationMs: Long) {
        val steps = (durationMs / 20L).coerceAtLeast(1L).toInt()
        for (i in 1..steps) {
            runCatching { player.volume = from + (to - from) * (i.toFloat() / steps) }
            delay(20L)
        }
        runCatching { player.volume = to }
    }

    private suspend fun rampSpeed(from: Float, to: Float, durationMs: Long) {
        val steps = (durationMs / 20L).coerceAtLeast(1L).toInt()
        for (i in 1..steps) {
            val speed = from + (to - from) * (i.toFloat() / steps)
            runCatching { player.setPlaybackSpeed(speed) }
            delay(20L)
        }
        runCatching { player.setPlaybackSpeed(to) }
    }

    /** Пауза с выбранным эффектом (затухание/замедление/«под водой»). */
    private fun applyPauseEffect() {
        val effect = pauseResumeEffect
        pauseResumeEffectJob?.cancel()
        if (effect == "none" || !player.isPlaying) {
            player.pause()
            return
        }
        pauseResumeEffectJob = scope.launch {
            when (effect) {
                "fade" -> {
                    rampVolume(player.volume.coerceIn(0f, 1f), 0f, 320L)
                    player.pause()
                }
                "slowdown" -> {
                    rampSpeed(player.playbackParameters.speed.coerceIn(0.5f, 1f), 0.55f, 320L)
                    rampVolume(player.volume.coerceIn(0f, 1f), 0f, 80L)
                    player.pause()
                }
                "underwater" -> {
                    enableUnderwaterEffects()
                    rampVolume(player.volume.coerceIn(0f, 1f), 0f, 320L)
                    player.pause()
                }
                else -> player.pause()
            }
        }
    }

    /** Продолжение воспроизведения с обратным эффектом. */
    private fun resumeWithEffect() {
        val effect = pauseResumeEffect
        pauseResumeEffectJob?.cancel()
        if (effect == "none") {
            runCatching { player.volume = 1f; player.setPlaybackSpeed(1f) }
            disableUnderwaterEffects()
            resumeOrStartPlayback()
            return
        }
        pauseResumeEffectJob = scope.launch {
            when (effect) {
                "fade" -> {
                    runCatching { player.volume = 0f }
                    resumeOrStartPlayback()
                    rampVolume(0f, 1f, 300L)
                }
                "slowdown" -> {
                    runCatching {
                        player.volume = 1f
                        player.setPlaybackSpeed(0.55f)
                    }
                    resumeOrStartPlayback()
                    rampSpeed(0.55f, 1f, 450L)
                }
                "underwater" -> {
                    enableUnderwaterEffects()
                    runCatching { player.volume = 0f }
                    resumeOrStartPlayback()
                    rampVolume(0f, 1f, 300L)
                    delay(220L)
                    disableUnderwaterEffects()
                }
                else -> resumeOrStartPlayback()
            }
        }
    }

    /** Сбрасывает эффект паузы при смене трека/остановке. */
    private fun resetPauseResumeEffectState() {
        pauseResumeEffectJob?.cancel()
        runCatching {
            if (player.volume != 1f) player.volume = 1f
            if (player.playbackParameters.speed != 1f) player.setPlaybackSpeed(1f)
        }
        disableUnderwaterEffects()
    }

    /** Эквалайзер + бас-буст на аудиосессии плеера: звук «как под водой». */
    private fun enableUnderwaterEffects() {
        if (underwaterEqualizer != null) return
        runCatching {
            val sessionId = player.audioSessionId
            val eq = Equalizer(0, sessionId)
            val range = eq.bandLevelRange
            val low = range[0].toInt()
            val high = range[1].toInt()
            val bands = eq.numberOfBands.toInt()
            for (i in 0 until bands) {
                val centerHz = eq.getCenterFreq(i.toShort()) / 1000
                val level = when {
                    centerHz < 250 -> (high * 0.55f).toInt()
                    centerHz < 1500 -> 0
                    else -> (low * 0.7f).toInt()
                }.coerceIn(low, high)
                eq.setBandLevel(i.toShort(), level.toShort())
            }
            eq.enabled = true
            underwaterEqualizer = eq
        }
        runCatching {
            val bass = BassBoost(0, player.audioSessionId)
            bass.setStrength(650)
            bass.enabled = true
            underwaterBass = bass
        }
    }

    private fun disableUnderwaterEffects() {
        runCatching {
            underwaterEqualizer?.enabled = false
            underwaterEqualizer?.release()
        }
        underwaterEqualizer = null
        runCatching {
            underwaterBass?.enabled = false
            underwaterBass?.release()
        }
        underwaterBass = null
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
        applyPlayerRepeatMode()
        player.prepare()
        player.play()
        ensureService()
        _currentIndex.value = index
        _currentTrack.value = spoofed(track)
        applyTrackDuration(track)
    }

    /**
     * Резолвит текущий placeholder и продолжает воспроизведение.
     *
     * Возвращает true, если удалось подставить реальный URL. Пока идёт
     * резолв, повторные вызовы (в том числе из onPlayerError) ждут тот же
     * результат, а не запускают параллельный запрос и не пропускают трек.
     */
    private suspend fun playCurrentPlaceholder(): Boolean {
        placeholderResolution?.let { return it.await() }
        val deferred = CompletableDeferred<Boolean>()
        placeholderResolution = deferred
        try {
            // Пока идёт сетевой запрос, пользователь или плеер может перейти
            // на другой placeholder. Тогда не возвращаемся к старому индексу,
            // а сразу резолвим актуальный текущий элемент.
            for (attempt in 0 until 4) {
                val index = player.currentMediaItemIndex
                if (index < 0 || index >= player.mediaItemCount) return false
                val item = player.getMediaItemAt(index)
                val trackId = item.localConfiguration?.tag as? String ?: return false
                val uri = item.localConfiguration?.uri?.toString()
                if (uri?.startsWith("placeholder://") != true) return false
                val track = _tracks.value.firstOrNull { it.id == trackId } ?: return false
                val url = resolveForPlayback(track)
                // Текущий элемент сменился за время резолва — не трогаем его.
                if (player.currentMediaItemIndex != index ||
                    player.currentMediaItem?.localConfiguration?.tag != trackId
                ) {
                    continue
                }
                if (url == null) return false
                val position = player.currentPosition.coerceAtLeast(0)
                val wasPlaying = player.playWhenReady
                player.replaceMediaItem(index, mediaItem(url, spoofed(track)))
                player.prepare()
                player.seekTo(index, position)
                if (wasPlaying || player.playbackState == Player.STATE_IDLE) player.play()
                deferred.complete(true)
                return true
            }
            return false
        } finally {
            if (!deferred.isCompleted) deferred.complete(false)
            placeholderResolution = null
        }
    }

    /**
     * Длительность для перемотки: ExoPlayer не знает длительность некоторых
     * локальных файлов (ADTS AAC), поэтому берём значение, посчитанное по файлу.
     */
    private fun playbackDurationMs(): Long {
        val playerDuration = player.duration
        if (playerDuration > 0) return playerDuration
        return _durationMs.value.takeIf { it > 0 }
            ?: _currentTrack.value?.durationMs?.takeIf { it > 0 }
            ?: 0L
    }

    fun seekTo(positionMs: Long) {
        if (player.mediaItemCount == 0) {
            val max = _currentTrack.value?.durationMs ?: 0L
            _positionMs.value = positionMs.coerceIn(0, max.coerceAtLeast(0))
            return
        }
        val max = playbackDurationMs()
        val target = if (max > 0) {
            positionMs.coerceIn(0, max)
        } else {
            positionMs.coerceAtLeast(0)
        }
        activePlay?.let { if (it.started) it.seek = true }
        player.seekTo(target)
        _positionMs.value = target
    }

    fun seekBy(deltaMs: Long) {
        val max = playbackDurationMs()
        val raw = player.currentPosition + deltaMs
        val target = if (max > 0) raw.coerceIn(0, max) else raw.coerceAtLeast(0)
        seekTo(target)
    }

    fun next() {
        if (player.mediaItemCount == 0) {
            stepIdle(1)
            return
        }
        if (player.hasNextMediaItem()) {
            capturePlayPosition()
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
            capturePlayPosition()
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
        applyTrackDuration(tracks[target])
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

    fun toggleRepeat() {
        val next = (_repeatMode.value + 1) % 3
        _repeatMode.value = next
        applyPlayerRepeatMode()
        saveQueueSnapshot()
    }

    /**
     * Повтор на уровне плеера: иначе ExoPlayer просто переходит к следующему
     * треку, и режим «повтор трека» работает только в конце очереди.
     */
    private fun applyPlayerRepeatMode() {
        player.repeatMode = if (waveActive) {
            // Волна продлевается сама, ей не нужен повтор очереди.
            Player.REPEAT_MODE_OFF
        } else {
            when (_repeatMode.value) {
                1 -> Player.REPEAT_MODE_ALL
                2 -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
        }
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
            val id = item.localConfiguration?.tag as? String ?: return@mapNotNull null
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
        applyTrackDuration(target[newIndex])
        _positionMs.value = currentPosition
        saveQueueSnapshot()
    }

    // ── Лайки / дизлайки ───────────────────────────────────────────────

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

    /** Загружает id дизлайкнутых треков с сервера. */
    suspend fun loadDislikedIds() {
        if (realOffline.value) {
            val cached = cache.dislikedIds()
            if (cached.isNotEmpty()) _dislikedIds.value = cached.toSet()
            return
        }
        val id = uid ?: runCatching { api.accountUid() }.getOrNull()?.also { uid = it } ?: return
        val fetched = runCatching { api.allDislikedTrackIds(id) }.getOrNull() ?: return
        _dislikedIds.value = fetched.toSet()
        cache.saveDislikedIds(fetched)
    }

    suspend fun refreshLikedIds() {
        loadLikedIds()
        loadDislikedIds()
    }

    /** Сбрасывает всё, что привязано к аккаунту (при выходе). */
    fun clearAccountState() {
        uid = null
        _likedIds.value = emptySet()
        _dislikedIds.value = emptySet()
        _lyrics.value = null
        clearError()
    }

    /**
     * Упорядоченный список id лайкнутых треков.
     * При refresh=true и наличии сети обновляет кэш; иначе отдаёт последний известный.
     */
    suspend fun likedIdsOrdered(refresh: Boolean = false): List<String> {
        if (refresh && !_isOffline.value) {
            val id = uid ?: runCatching { api.accountUid() }.getOrNull()?.also { uid = it }
            if (id != null) {
                val fetched = runCatching { api.allLikedTrackIds(id) }.getOrNull()
                if (fetched != null) {
                    _likedIds.value = fetched.toSet()
                    cache.saveLikedIds(fetched)
                    return fetched.distinct()
                }
            }
        }
        return cache.likedIds().ifEmpty { _likedIds.value.toList() }.distinct()
    }

    /** Упорядоченный список id дизлайкнутых треков. */
    suspend fun dislikedIdsOrdered(refresh: Boolean = false): List<String> {
        if (refresh && !_isOffline.value) {
            val id = uid ?: runCatching { api.accountUid() }.getOrNull()?.also { uid = it }
            if (id != null) {
                val fetched = runCatching { api.allDislikedTrackIds(id) }.getOrNull()
                if (fetched != null) {
                    _dislikedIds.value = fetched.toSet()
                    cache.saveDislikedIds(fetched)
                    return fetched.distinct()
                }
            }
        }
        return cache.dislikedIds().ifEmpty { _dislikedIds.value.toList() }.distinct()
    }

    /**
     * Ставит/снимает лайк. Лайк и дизлайк взаимоисключающие: при лайке
     * дизлайк снимается, при дизлайке — лайк.
     */
    fun toggleLike(track: Track) {
        val id = track.id
        val wasLiked = _likedIds.value.contains(id)
        val wasDisliked = _dislikedIds.value.contains(id)
        // Снимок волны на момент нажатия: пока идёт запрос лайка, волна
        // может смениться, и feedback не должен уйти в чужую сессию.
        val waveSnapshot = feedbackSnapshot(id)
        // Оптимистично меняем состояние, чтобы иконка реагировала мгновенно.
        _likedIds.value = if (wasLiked) _likedIds.value - id else _likedIds.value + id
        if (!wasLiked && wasDisliked) _dislikedIds.value = _dislikedIds.value - id
        scope.launch {
            val account = uid ?: runCatching { api.accountUid() }.getOrNull()?.also { uid = it }
            if (account == null || realOffline.value) {
                // Не вошли или нет сети: откатываем и подсказываем.
                _likedIds.value = if (wasLiked) _likedIds.value + id else _likedIds.value - id
                if (!wasLiked && wasDisliked) _dislikedIds.value = _dislikedIds.value + id
                showError(
                    if (realOffline.value) {
                        "для лайка нужен интернет"
                    } else {
                        "нужен вход в аккаунт, чтобы ставить лайки"
                    },
                )
                return@launch
            }
            val ok = if (wasLiked) {
                api.unlikeTrack(id, account)
            } else {
                if (wasDisliked) runCatching { api.undislikeTrack(id, account) }
                api.likeTrack(id, account)
            }
            if (!ok) {
                // Откатываем оптимистичное изменение без баннера ошибки —
                // состояние синхронизируется при следующем запуске.
                _likedIds.value = if (wasLiked) _likedIds.value + id else _likedIds.value - id
                if (!wasLiked && wasDisliked) _dislikedIds.value = _dislikedIds.value + id
                return@launch
            }
            // Держим кэш id в актуальном состоянии.
            val ordered = cache.likedIds().toMutableList()
            if (wasLiked) ordered.remove(id) else if (!ordered.contains(id)) ordered.add(0, id)
            cache.saveLikedIds(ordered)
            if (!wasLiked && wasDisliked) {
                val disliked = cache.dislikedIds().toMutableList()
                disliked.remove(id)
                cache.saveDislikedIds(disliked)
            }
            // Для сессии волны поддерживаются события unlike/undislike.
            // У старой станции их нет — там просто молчим при снятии.
            val waveType = when {
                !wasLiked -> "like"
                waveSnapshot.usingSession -> "unlike"
                else -> null
            }
            WaveTrace.log(
                "ACTION LIKE",
                "track=$id title=${track.title} wasLiked=$wasLiked wasDisliked=$wasDisliked " +
                    "waveActive=$waveActive waveType=$waveType usingSession=$usingSession " +
                    "snapshotActive=${waveSnapshot.active} snapshotGen=${waveSnapshot.generation} " +
                    "currentGen=$waveGeneration session=$radioSessionId station=$station",
            )
            if (waveType != null) sendFeedback(waveType, id, snapshot = waveSnapshot)
        }
    }

    /** Ставит/снимает дизлайк. Дизлайк автоматически снимает лайк. */
    fun toggleDislike(track: Track) {
        val id = track.id
        val wasDisliked = _dislikedIds.value.contains(id)
        val wasLiked = _likedIds.value.contains(id)
        val waveSnapshot = feedbackSnapshot(id)
        val clickSeconds = if (id == currentTrackId()) elapsedSeconds() else 0.0
        _dislikedIds.value = if (wasDisliked) _dislikedIds.value - id else _dislikedIds.value + id
        if (!wasDisliked && wasLiked) _likedIds.value = _likedIds.value - id
        scope.launch {
            val account = uid ?: runCatching { api.accountUid() }.getOrNull()?.also { uid = it }
            if (account == null || realOffline.value) {
                _dislikedIds.value = if (wasDisliked) _dislikedIds.value + id else _dislikedIds.value - id
                if (!wasDisliked && wasLiked) _likedIds.value = _likedIds.value + id
                showError(
                    if (realOffline.value) {
                        "для дизлайка нужен интернет"
                    } else {
                        "нужен вход в аккаунт, чтобы ставить дизлайки"
                    },
                )
                return@launch
            }
            val ok = if (wasDisliked) {
                api.undislikeTrack(id, account)
            } else {
                if (wasLiked) runCatching { api.unlikeTrack(id, account) }
                api.dislikeTrack(id, account)
            }
            if (!ok) {
                _dislikedIds.value = if (wasDisliked) _dislikedIds.value + id else _dislikedIds.value - id
                if (!wasDisliked && wasLiked) _likedIds.value = _likedIds.value + id
                return@launch
            }
            val ordered = cache.dislikedIds().toMutableList()
            if (wasDisliked) ordered.remove(id) else if (!ordered.contains(id)) ordered.add(0, id)
            cache.saveDislikedIds(ordered)
            if (!wasDisliked && wasLiked) {
                val liked = cache.likedIds().toMutableList()
                liked.remove(id)
                cache.saveLikedIds(liked)
            }
            val waveType = when {
                !wasDisliked -> "dislike"
                waveSnapshot.usingSession -> "undislike"
                else -> null
            }
            val seconds = if (waveType == "dislike") clickSeconds else null
            WaveTrace.log(
                "ACTION DISLIKE",
                "track=$id title=${track.title} wasDisliked=$wasDisliked wasLiked=$wasLiked " +
                    "waveActive=$waveActive waveType=$waveType usingSession=$usingSession " +
                    "snapshotActive=${waveSnapshot.active} snapshotGen=${waveSnapshot.generation} " +
                    "currentGen=$waveGeneration seconds=$seconds session=$radioSessionId station=$station",
            )
            if (waveType != null) sendFeedback(waveType, id, seconds, snapshot = waveSnapshot)
        }
    }

    /** Лайк текущего трека из медиа-уведомления. */
    fun toggleLikeCurrent() {
        _currentTrack.value?.let { toggleLike(it) }
    }

    /** Дизлайк текущего трека из медиа-уведомления. */
    fun toggleDislikeCurrent() {
        _currentTrack.value?.let { toggleDislike(it) }
    }

    // ── Замена трека / обложки для удалённых треков ──────────────────────

    /** Заменяет аудио трека на локальный файл (для удалённых с Яндекса треков). */
    suspend fun replaceTrackAudio(trackId: String, source: File, remoteFirst: Boolean) {
        censor.setLocalAudio(trackId, source, remoteFirst)
    }

    /** Заменяет обложку трека на локальный файл. Возвращает URI сохранённой картинки. */
    suspend fun replaceTrackCover(trackId: String, source: File, original: Track? = null): String? =
        censor.setLocalCover(trackId, source, original)

    /** Заменяет название трека. */
    suspend fun replaceTrackTitle(trackId: String, title: String, original: Track? = null) =
        censor.setLocalTitle(trackId, title, original)

    suspend fun clearTrackTitle(trackId: String) = censor.clearLocalTitle(trackId)

    suspend fun clearTrackCover(trackId: String) = censor.clearLocalCover(trackId)

    /** Переприменяет подмены к очереди и текущему треку без перезагрузки списков. */
    fun applyLocalSpoof(trackId: String) {
        _tracks.value = _tracks.value.map {
            if (it.id == trackId) spoofed(it) else it
        }
        _currentTrack.value = _currentTrack.value?.let {
            if (it.id == trackId) spoofed(it) else it
        }
        saveQueueSnapshot()
    }

    /** Удаляет все подмены для трека (возвращает к оригиналу). */
    suspend fun removeTrackReplacement(trackId: String) {
        censor.removeAllLocal(trackId)
    }

    // ── Feedback «Моей волны» ──────────────────────────────────────────

    private data class FeedbackSnapshot(
        val generation: Long,
        val active: Boolean,
        val usingSession: Boolean,
        val sessionId: String?,
        val station: String,
        val batchId: String?,
        val from: String,
    )

    private data class PendingWaveFeedback(
        val type: String,
        val trackId: String,
        val seconds: Double?,
        val snapshot: FeedbackSnapshot,
    )

    private fun feedbackSnapshot(trackId: String): FeedbackSnapshot = FeedbackSnapshot(
        generation = waveGeneration,
        active = waveActive,
        usingSession = usingSession,
        sessionId = radioSessionId,
        station = station,
        batchId = if (usingSession) trackBatchIds[trackId] ?: batchId else batchId,
        from = waveFrom,
    )

    /**
     * Проверяет, что событие всё ещё относится к текущей активной волне.
     * Возвращает причину отказа или null, если событие можно отправлять.
     */
    private fun feedbackDropReason(snapshot: FeedbackSnapshot): String? = when {
        !snapshot.active -> "snapshot-inactive"
        !waveActive -> "wave-inactive"
        snapshot.generation != waveGeneration -> "generation-changed"
        snapshot.usingSession -> when {
            snapshot.sessionId.isNullOrBlank() -> "no-session"
            !usingSession || radioSessionId != snapshot.sessionId -> "session-changed"
            else -> null
        }
        else -> when {
            usingSession -> "mode-changed"
            station != snapshot.station -> "station-changed"
            snapshot.batchId == null -> "no-batch"
            else -> null
        }
    }

    private suspend fun sendFeedback(
        type: String,
        trackId: String,
        seconds: Double? = null,
        snapshot: FeedbackSnapshot = feedbackSnapshot(trackId),
    ) {
        val dropReason = feedbackDropReason(snapshot)
        if (dropReason != null) {
            WaveTrace.log(
                "FEEDBACK DROP",
                "type=$type track=$trackId reason=$dropReason gen=${snapshot.generation} " +
                    "currentGen=$waveGeneration snapshotActive=${snapshot.active} waveActive=$waveActive " +
                    "snapshotMode=${if (snapshot.usingSession) "session" else "legacy"} " +
                    "mode=${if (usingSession) "session" else "legacy"} snapshotSession=${snapshot.sessionId} " +
                    "session=$radioSessionId",
            )
            return
        }
        // Ротор-сессия знает только каталожные trackId. События UGC-треков
        // сервер отклоняет с HTTP 400 («trackId is not an integer»): это шум,
        // а не сигнал, поэтому не отправляем их вовсе — ни сейчас, ни из
        // офлайн-очереди.
        val rotorId = _tracks.value.firstOrNull { it.id == trackId }?.rotorTrackId() ?: trackId
        if (!ROTOR_ID_REGEX.matches(rotorId)) {
            WaveTrace.log(
                "FEEDBACK DROP",
                "type=$type track=$trackId reason=non-rotor-track rotorId=$rotorId",
            )
            return
        }
        if (isEffectivelyOffline()) {
            enqueueWaveFeedback(type, trackId, seconds, snapshot)
            return
        }
        if (snapshot.usingSession) {
            val sessionId = snapshot.sessionId ?: return
            val track = _tracks.value.firstOrNull { it.id == trackId }
            val length = track?.durationMs?.takeIf { it > 0 }?.div(1000.0)
            WaveTrace.log(
                "FEEDBACK SESSION",
                "type=$type track=$trackId rotorId=$rotorId session=$sessionId batch=${snapshot.batchId} " +
                    "played=$seconds length=${if (type == "trackFinished") length else null} from=${snapshot.from}",
            )
            val ok = sessionFeedbackMutex.withLock {
                api.waveSessionFeedback(
                    sessionId = sessionId,
                    type = type,
                    batchId = snapshot.batchId,
                    trackId = rotorId,
                    totalPlayedSeconds = seconds,
                    trackLengthSeconds = if (type == "trackFinished") length else null,
                    from = snapshot.from,
                )
            }
            WaveTrace.log("FEEDBACK RESULT", "type=$type track=$rotorId session ok=$ok")
            return
        }
        val batch = snapshot.batchId ?: return
        val label = fromLabel(snapshot.from)
        WaveTrace.log(
            "FEEDBACK LEGACY",
            "type=$type track=$trackId station=${snapshot.station} batch=$batch played=${seconds?.toInt()} from=$label",
        )
        val ok = api.feedback(snapshot.station, batch, type, trackId, seconds?.toInt(), from = label)
        WaveTrace.log("FEEDBACK RESULT", "type=$type track=$trackId legacy ok=$ok")
    }

    private fun enqueueWaveFeedback(
        type: String,
        trackId: String,
        seconds: Double?,
        snapshot: FeedbackSnapshot,
    ) {
        if (pendingWaveFeedback.size >= MAX_PENDING_WAVE_FEEDBACK) {
            pendingWaveFeedback.removeFirst()
        }
        pendingWaveFeedback.addLast(PendingWaveFeedback(type, trackId, seconds, snapshot))
        WaveTrace.log(
            "FEEDBACK QUEUED",
            "type=$type track=$trackId seconds=$seconds queued=${pendingWaveFeedback.size} " +
                "gen=${snapshot.generation} mode=${if (snapshot.usingSession) "session" else "legacy"} " +
                "session=${snapshot.sessionId}",
        )
    }

    /** Досылает feedback, накопленный без сети, пока волна ещё та же. */
    private suspend fun flushWaveFeedback() {
        if (flushingWaveFeedback || pendingWaveFeedback.isEmpty()) return
        if (isEffectivelyOffline() || !waveActive) return
        flushingWaveFeedback = true
        try {
            WaveTrace.log(
                "FEEDBACK FLUSH START",
                "queued=${pendingWaveFeedback.size} gen=$waveGeneration session=$radioSessionId",
            )
            while (pendingWaveFeedback.isNotEmpty()) {
                if (isEffectivelyOffline() || !waveActive) break
                val event = pendingWaveFeedback.removeFirst()
                sendFeedback(event.type, event.trackId, event.seconds, event.snapshot)
            }
        } finally {
            flushingWaveFeedback = false
            WaveTrace.log(
                "FEEDBACK FLUSH END",
                "remaining=${pendingWaveFeedback.size} active=$waveActive offline=${isEffectivelyOffline()}",
            )
        }
    }

    private fun fromLabel(from: String): String =
        if (from == SESSION_FROM) "desktop-radio-user-$uid" else from

    private suspend fun sendRadioStarted(snapshot: FeedbackSnapshot) {
        val dropReason = feedbackDropReason(snapshot)
        if (dropReason != null) {
            WaveTrace.log(
                "RADIO STARTED DROP",
                "reason=$dropReason gen=${snapshot.generation} currentGen=$waveGeneration " +
                    "active=$waveActive snapshotActive=${snapshot.active}",
            )
            return
        }
        if (isEffectivelyOffline()) {
            WaveTrace.log(
                "RADIO STARTED OFFLINE",
                "gen=${snapshot.generation} mode=${if (snapshot.usingSession) "session" else "legacy"} " +
                    "session=${snapshot.sessionId} batch=${snapshot.batchId}",
            )
            return
        }
        if (snapshot.usingSession) {
            val sessionId = snapshot.sessionId ?: return
            // У radioStarted нет batchId/trackId — только событие и from.
            val ok = api.waveSessionFeedback(sessionId, "radioStarted", from = snapshot.from)
            WaveTrace.log("RADIO STARTED", "mode=session session=$sessionId from=${snapshot.from} ok=$ok")
            return
        }
        val batch = snapshot.batchId ?: return
        val label = fromLabel(snapshot.from)
        val ok = api.feedbackRadioStarted(snapshot.station, batch, from = label)
        WaveTrace.log("RADIO STARTED", "mode=legacy station=${snapshot.station} batch=$batch from=$label ok=$ok")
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
    private suspend fun extendWave(): Boolean {
        // Не запускаем несколько продлений одной волны одновременно: иначе
        // пачки дублируются, а batchId перезаписывается и feedback уходит не
        // к той партии. Продление новой волны не блокируется хвостом старой.
        val generation = waveGeneration
        if (!waveActive) {
            WaveTrace.log("EXTEND SKIP", "reason=wave inactive generation=$generation")
            return false
        }
        if (extendingWave && extendingWaveGeneration == generation) {
            WaveTrace.log("EXTEND SKIP", "reason=already extending generation=$generation")
            return false
        }
        // Без сети не тратим время на таймауты: запомним, что пачку нужно
        // дозагрузить, и сделаем это после возврата подключения.
        if (isEffectivelyOffline()) {
            wavePendingExtend = true
            WaveTrace.log("EXTEND OFFLINE", "pending=true session=$radioSessionId mode=${if (usingSession) "session" else "legacy"}")
            return false
        }
        extendingWave = true
        extendingWaveGeneration = generation
        return try {
            val sessionId = radioSessionId
            val modeUsingSession = usingSession
            val queue = waveQueue()
            val remaining = player.mediaItemCount - player.currentMediaItemIndex - 1
            WaveTrace.log(
                "EXTEND START",
                "mode=${if (modeUsingSession && !sessionId.isNullOrBlank()) "session" else "legacy"} " +
                    "session=$sessionId station=$station queue=$queue remaining=$remaining " +
                    "batch=$batchId generation=$generation",
            )
            val added = if (modeUsingSession && !sessionId.isNullOrBlank()) {
                val next = api.waveSessionTracks(sessionId, queue)
                WaveTrace.log(
                    "EXTEND SESSION RESP",
                    "session=$sessionId next=${next != null} unknownSession=${next?.unknownSession} " +
                        "terminated=${next?.terminated} batch=${next?.batchId} tracks=${next?.tracks?.size} " +
                        "accepted=${next?.acceptedSeeds} desc=${next?.descriptionSeed}",
                )
                if (!waveActive || generation != waveGeneration) {
                    WaveTrace.log(
                        "EXTEND DROP",
                        "stage=session-resp generation=$generation current=$waveGeneration active=$waveActive",
                    )
                    false
                } else if (next == null || next.unknownSession) {
                    // Сессия истекла/недоступна: возвращаемся на старую станцию,
                    // чтобы волна не остановилась.
                    WaveTrace.log(
                        "EXTEND FALLBACK LEGACY",
                        "reason=${if (next == null) "no response" else "unknownSession"} oldSession=$sessionId station=$station",
                    )
                    usingSession = false
                    radioSessionId = null
                    batchId = null
                    trackBatchIds.clear()
                    extendLegacyWave(generation)
                } else {
                    appendWaveBatch(next.tracks, next.batchId, generation)
                }
            } else {
                extendLegacyWave(generation)
            }
            if (!waveActive || generation != waveGeneration) {
                WaveTrace.log(
                    "EXTEND DROP",
                    "stage=result added=$added generation=$generation current=$waveGeneration active=$waveActive",
                )
                false
            } else {
                WaveTrace.log(
                    "EXTEND RESULT",
                    "added=$added mode=${if (usingSession) "session" else "legacy"} " +
                        "tracks=${_tracks.value.size} mediaItems=${player.mediaItemCount} batch=$batchId",
                )
                if (added) {
                    wavePendingExtend = false
                    preloadUpcoming()
                }
                added
            }
        } catch (error: Exception) {
            WaveTrace.log("EXTEND ERR", "error=${error::class.java.simpleName}: ${error.message}")
            Log.w(TAG, "не удалось продлить волну: ${error.message}")
            if (waveActive && generation == waveGeneration) wavePendingExtend = true
            false
        } finally {
            // Сбрасываем флаг только если его не перехватило продление новой волны.
            if (extendingWaveGeneration == generation) {
                extendingWave = false
                extendingWaveGeneration = -1L
            }
        }
    }

    private suspend fun extendLegacyWave(generation: Long): Boolean {
        if (!waveActive || generation != waveGeneration) {
            WaveTrace.log(
                "EXTEND LEGACY DROP",
                "reason=stale generation=$generation current=$waveGeneration active=$waveActive",
            )
            return false
        }
        val modeStation = station
        val lastPlayed = currentTrackId() ?: run {
            WaveTrace.log("EXTEND LEGACY", "dropped: no current track station=$modeStation")
            return false
        }
        WaveTrace.log("EXTEND LEGACY REQ", "station=$modeStation queue=$lastPlayed")
        val next = api.stationTracks(modeStation, queue = lastPlayed)
        if (!waveActive || generation != waveGeneration) {
            WaveTrace.log(
                "EXTEND LEGACY DROP",
                "reason=stale-after-resp generation=$generation current=$waveGeneration active=$waveActive",
            )
            return false
        }
        if (next == null) {
            WaveTrace.log("EXTEND LEGACY RESP", "station=$modeStation response=null")
            return false
        }
        val tracks = next.sequence.mapNotNull { it.track }
        WaveTrace.log(
            "EXTEND LEGACY RESP",
            "station=$modeStation batch=${next.batchId} rawSeq=${next.sequence.size} " +
                "tracks=${tracks.size} ids=${tracks.take(20).joinToString(",") { it.rotorTrackId() }}",
        )
        return appendWaveBatch(tracks, next.batchId, generation)
    }

    private suspend fun appendWaveBatch(
        tracks: List<Track>,
        newBatchId: String?,
        generation: Long,
    ): Boolean {
        if (!waveActive || generation != waveGeneration) {
            WaveTrace.log(
                "APPEND BATCH DROP",
                "reason=stale generation=$generation current=$waveGeneration active=$waveActive incoming=${tracks.size}",
            )
            return false
        }
        val duplicates = tracks.count { it.id in seenIds }
        val resolved = tracks
            .filter { it.id !in seenIds }
            .mapNotNull { track ->
                resolveForPlayback(track)?.let { url -> track to mediaItem(url, spoofed(track)) }
            }
        if (!waveActive || generation != waveGeneration) {
            WaveTrace.log(
                "APPEND BATCH DROP",
                "reason=stale-after-resolve generation=$generation current=$waveGeneration active=$waveActive resolved=${resolved.size}",
            )
            return false
        }
        WaveTrace.log(
            "APPEND BATCH",
            "incoming=${tracks.size} duplicates=$duplicates resolved=${resolved.size} " +
                "batch=$newBatchId mode=${if (usingSession) "session" else "legacy"} " +
                "freshIds=${resolved.take(20).joinToString(",") { it.first.rotorTrackId() }}",
        )
        val playable = resolved
        if (playable.isEmpty()) return false
        batchId = newBatchId
        val fresh = playable.map { it.first }
        fresh.forEach { seenIds.add(it.id) }
        if (usingSession) rememberTrackBatch(fresh, newBatchId)
        _tracks.value = _tracks.value + fresh
        _addedIds.value = _addedIds.value + fresh.map { it.id }
        player.addMediaItems(playable.map { it.second })
        return true
    }

    /** Последние два начатых трека; если истории ещё нет — текущий. */
    private fun waveQueue(): List<String> {
        if (waveHistory.isNotEmpty()) return waveHistory.toList()
        val currentId = currentTrackId() ?: return emptyList()
        val track = _tracks.value.firstOrNull { it.id == currentId }
        return listOf(track?.rotorTrackId() ?: currentId.toString())
    }

    /**
     * Предзагрузка ближайших треков очереди. Раньше она скачивала треки
     * навсегда (появлялась галочка «скачано»), теперь грядущие треки просто
     * складываются в дисковый кэш и не путаются со «скачанными».
     */
    private fun preloadUpcoming() {
        restartCachePrefetch()
    }

    // ── Реакция на потерю сети ─────────────────────────────────────────

    /**
     * Мониторинг сети.
     *
     * Android считает сеть доступной, даже если она еле живая (например, «E»).
     * Поэтому недостаточно смотреть только на `onLost`: дополнительно требуем
     * флаг VALIDATED и периодически проверяем реальный ответ Яндекса.
     * При этом смена Wi-Fi ↔ мобильная сеть не должна мгновенно сбрасывать
     * воспроизведение — даём пять секунд и защитное окно для скачанного трека.
     */
    private fun registerNetworkMonitor() {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        _isOffline.value = !hasInternet(manager)
        manager.registerNetworkCallback(
            request,
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    scope.launch {
                        if (!hasInternet(manager)) return@launch
                        probeFailures = 0
                        if (_isOffline.value) {
                            _isOffline.value = false
                            handleNetworkRestored()
                        }
                    }
                }

                override fun onCapabilitiesChanged(
                    network: Network,
                    networkCapabilities: NetworkCapabilities,
                ) {
                    val validated = networkCapabilities.hasCapability(
                        NetworkCapabilities.NET_CAPABILITY_INTERNET,
                    ) && networkCapabilities.hasCapability(
                        NetworkCapabilities.NET_CAPABILITY_VALIDATED,
                    )
                    scope.launch {
                        if (validated) {
                            probeFailures = 0
                            if (_isOffline.value) {
                                _isOffline.value = false
                                handleNetworkRestored()
                            }
                            return@launch
                        }
                        // Сеть формально есть, но интернет не подтверждён.
                        // Даём пять секунд на нормализацию, затем проверяем.
                        delay(5_000)
                        if (_isOffline.value || hasInternet(manager)) return@launch
                        awaitPlaybackGrace()
                        if (_isOffline.value || hasInternet(manager)) return@launch
                        if (!api.probeConnection()) enterOffline("сеть без подтверждённого интернета")
                    }
                }

                override fun onLost(network: Network) {
                    scope.launch {
                        // Не переходим в офлайн мгновенно: при смене типа сети
                        // активная сеть может на мгновение стать null, а затем
                        // вернуться с интернетом.
                        delay(5_000)
                        if (_isOffline.value) return@launch
                        if (hasInternet(manager)) return@launch
                        awaitPlaybackGrace()
                        if (_isOffline.value || hasInternet(manager)) return@launch
                        if (api.probeConnection()) return@launch
                        enterOffline("сеть потеряна")
                    }
                }
            },
        )
    }

    private fun hasInternet(manager: ConnectivityManager): Boolean {
        val active = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(active) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /** Текущий трек уже лежит на устройстве — сеть ему не нужна. */
    private suspend fun currentTrackIsDownloaded(): Boolean {
        val id = currentTrackId() ?: return false
        return downloads.isDownloaded(id) || downloads.localUrlById(id) != null
    }

    private fun inPlaybackGrace(): Boolean = System.currentTimeMillis() < playbackGraceUntilMs

    /** Защитное окно после старта скачанного трека: не уходим в офлайн сразу. */
    private fun markPlaybackGrace(durationMs: Long = 8_000) {
        playbackGraceUntilMs = maxOf(playbackGraceUntilMs, System.currentTimeMillis() + durationMs)
    }

    private suspend fun awaitPlaybackGrace() {
        val remaining = playbackGraceUntilMs - System.currentTimeMillis()
        if (remaining > 0 && currentTrackIsDownloaded()) delay(remaining)
    }

    private suspend fun enterOffline(reason: String) {
        if (_manualOffline.value || _isOffline.value) return
        Log.w(TAG, "переход в офлайн: $reason")
        _isOffline.value = true
        handleNetworkLost()
    }

    /** Реальная проверка соединения с Яндексом. */
    suspend fun checkYandexConnectivity(): Boolean = api.probeConnection()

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
            // Выключили ручной офлайн — ведём себя как при возврате сети:
            // досылаем накопленный feedback и продлеваем волну, если нужно.
            if (!enabled && !_isOffline.value) handleNetworkRestored()
        }
    }

    /**
     * Сообщает о сетевой ошибке из API-клиента.
     *
     * Один сбой ничего не значит: Яндекс может оборвать TLS, а слабая сеть —
     * «мигнуть». Переводим в офлайн только после двух сбоев подряд или если
     * быстрая проверка тоже не проходит. Пока играет скачанный трек, даём
     * защитное окно, чтобы волна не сбрасывалась зря.
     */
    fun reportConnectionLost() = scope.launch {
        if (_manualOffline.value || _isOffline.value) return@launch
        val now = System.currentTimeMillis()
        // Сбои, разнесённые во времени, не складываем в одну серию.
        if (now - lastConnectionFailureAt > 30_000) connectionFailures = 0
        connectionFailures++
        lastConnectionFailureAt = now
        if (connectionFailures < 2) return@launch
        awaitPlaybackGrace()
        if (_manualOffline.value || _isOffline.value) return@launch
        if (api.probeConnection()) {
            connectionFailures = 0
            return@launch
        }
        enterOffline("два сетевых сбоя подряд")
    }

    /** Сообщает об успешном запросе: сбрасываем счётчики и возвращаемся в онлайн. */
    fun reportConnectionAlive() = scope.launch {
        connectionFailures = 0
        probeFailures = 0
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
            source = QueueSource(
                QueueKind.DOWNLOADED,
                "Скачанные",
                "офлайн",
                record.coverUri,
                context = "other",
            ),
        )
    }

    private suspend fun handleNetworkRestored() {
        flushPlayReports()
        refreshOnlineData(notify = true)
        refreshQueueSubstitutions()
        if (!waveActive) {
            flushWaveFeedback()
            return
        }
        val generation = waveGeneration
        val remaining = player.mediaItemCount - player.currentMediaItemIndex - 1
        if (wavePendingExtend || remaining <= 0) {
            WaveTrace.log(
                "NETWORK RESTORED",
                "wave pending=$wavePendingExtend remaining=$remaining stoppedOffline=$waveStoppedOffline " +
                    "playing=${player.isPlaying} generation=$generation",
            )
            val extended = runCatching { extendWave() }.getOrDefault(false)
            if (extended && waveActive && generation == waveGeneration &&
                waveStoppedOffline && !player.isPlaying
            ) {
                // Готовим следующий трек, но не включаем звук самовольно:
                // пользователь мог специально оставить паузу.
                suppressNextTransitionFeedback = true
                player.seekToNextMediaItem()
                waveStoppedOffline = false
            }
        }
        // Досылаем те feedback, которые не попали в батч extendWave.
        flushWaveFeedback()
    }

    /** Обновляет токен, аккаунт и лайки. Вызывается только при наличии сети. */
    private suspend fun refreshOnlineData(notify: Boolean) {
        if (_isOffline.value) return
        runCatching { tokenStore.getToken() }
        runCatching { censor.loadRemote() }
        val account = runCatching { api.accountInfo() }.getOrNull()
        if (account != null) {
            uid = account.uid
            cache.saveAccount(account.uid, account.name)
        }
        loadLikedIds()
        loadDislikedIds()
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
        for (index in currentIndex until end) {
            val item = player.getMediaItemAt(index)
            val tag = item.localConfiguration?.tag as? String ?: continue
            val track = _tracks.value.firstOrNull { it.id == tag } ?: continue
            val url = resolveForPlayback(track) ?: continue
            val existing = item.localConfiguration?.uri?.toString()
            if (existing == url) continue
            val isCurrent = index == currentIndex
            // Активно играющий (или буферизующий) текущий трек не трогаем:
            // replaceMediaItem перезапускает элемент, и слышна пауза ~0.5 с,
            // а уведомление теряет актуальные метаданные. Новая ссылка
            // применится при следующем переходе. Placeholder текущего трека
            // (player в IDLE) заменять можно — он ещё не звучит.
            if (isCurrent && player.playWhenReady && player.playbackState != Player.STATE_IDLE) {
                continue
            }
            val position = if (isCurrent) player.currentPosition.coerceAtLeast(0) else 0L
            val wasIdlePlaying = isCurrent &&
                player.playbackState == Player.STATE_IDLE && player.playWhenReady
            player.replaceMediaItem(index, mediaItem(url, spoofed(track)))
            if (isCurrent && (player.playbackState != Player.STATE_IDLE || wasIdlePlaying)) {
                player.prepare()
                player.seekTo(index, position)
                if (wasIdlePlaying) player.play()
            }
        }
    }

    // ── Конец очереди ──────────────────────────────────────────────────

    /**
     * Единая точка окончания очереди:
     *  - волна — продлеваем;
     *  - иначе учитываем repeatMode: 0 — настройка, 1 — очередь, 2 — трек.
     */
    private suspend fun handleQueueEnd() {
        if (queueEndHandling) return
        queueEndHandling = true
        try {
            if (waveActive) {
                val generation = waveGeneration
                WaveTrace.log(
                    "QUEUE END",
                    "mode=wave offline=${realOffline.value} index=${player.currentMediaItemIndex} " +
                        "items=${player.mediaItemCount} tracks=${_tracks.value.size} " +
                        "session=$radioSessionId batch=$batchId generation=$generation",
                )
                if (realOffline.value) {
                    stopWaveOffline()
                    WaveTrace.log("QUEUE END", "wave stopped offline")
                    return
                }
                val extended = extendWave()
                if (!waveActive || generation != waveGeneration) {
                    WaveTrace.log(
                        "QUEUE END DROP",
                        "mode=wave generation=$generation current=$waveGeneration active=$waveActive extended=$extended",
                    )
                    return
                }
                val hasNext = player.hasNextMediaItem()
                WaveTrace.log(
                    "QUEUE END",
                    "extended=$extended hasNext=$hasNext index=${player.currentMediaItemIndex} " +
                        "items=${player.mediaItemCount}",
                )
                if (hasNext) {
                    player.seekToNextMediaItem()
                    prepareAndPlay()
                } else {
                    wavePendingExtend = true
                    player.pause()
                    _userMessages.tryEmit(
                        "Не удалось продлить волну. Проверьте подключение.",
                    )
                }
                return
            }
            WaveTrace.log(
                "QUEUE END",
                "mode=regular waveActive=false repeat=${_repeatMode.value} " +
                    "setting=${settings.current().queueEndBehaviour} index=${player.currentMediaItemIndex} " +
                    "items=${player.mediaItemCount}",
            )
            // Сначала проверяем UI repeatMode (0=off, 1=queue, 2=track)
            when (_repeatMode.value) {
                1 -> { // repeat queue
                    if (player.mediaItemCount > 0) {
                        player.seekTo(0, 0)
                        prepareAndPlay()
                    }
                    return
                }
                2 -> { // repeat track
                    val index = player.currentMediaItemIndex
                    if (index >= 0 && player.mediaItemCount > 0) {
                        player.seekTo(index, 0)
                        prepareAndPlay()
                    }
                    return
                }
                else -> {} // fall through to setting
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
                        prepareAndPlay()
                    }
                }
            }
        } finally {
            queueEndHandling = false
        }
    }

    /**
     * Волна закончила загруженную пачку, а сети нет. Не крутим бесконечные
     * таймауты и не очищаем очередь: останавливаемся и ждём подключения.
     * После возврата сети пачка догрузится, пользователь сможет продолжить.
     */
    private fun stopWaveOffline() {
        wavePendingExtend = true
        waveStoppedOffline = true
        player.pause()
        _userMessages.tryEmit(
            "Нет сети — волна остановлена. Продолжит, когда появится подключение.",
        )
    }

    // ── Тексты песен ───────────────────────────────────────────────────

    /**
     * Текущая позиция плеера без ожидания очередного тика `positionMs` (он
     * обновляется раз в ~350 мс). Нужна для плавной пословной подсветки текста.
     */
    fun currentPlayerPositionMs(): Long = runCatching { player.currentPosition.coerceAtLeast(0) }.getOrDefault(0L)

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
                val cacheUsable = cached != null &&
                    cached.plain.isNotBlank() &&
                    !cached.plain.equals("null", ignoreCase = true)
                // Пока читали кэш/ходили в сеть, пользователь мог переключить
                // трек — тогда результат для старого трека показывать нельзя.
                fun stillCurrent(): Boolean = _currentTrack.value?.id == track.id
                // Старый кэш LRCLIB с построчной синхронизацией пробуем улучшить до
                // пословной: она появилась позже, а кэш хранится вечно.
                val canUpgradeToWords = cached != null &&
                    cached.source == "lrclib" &&
                    cached.synced &&
                    !cached.wordSynced
                if (cacheUsable && cached != null) {
                    if (!stillCurrent()) return@launch
                    _lyrics.value = if (!current.syncLyrics) {
                        cached.copy(synced = false, lines = emptyList())
                    } else {
                        cached
                    }
                    _lyricsLoading.value = false
                    // Синхронизированный кэш окончательный (кроме случая выше, когда
                    // ищем пословную версию). А вот обычный текст (например, старый
                    // LRCLIB без меток) пробуем улучшить до синхронизированного из
                    // другого источника, если есть сеть.
                    if ((cached.synced && !canUpgradeToWords) || _isOffline.value || !current.syncLyrics) {
                        return@launch
                    }
                }
                if (_isOffline.value) return@launch
                if (!cacheUsable) _lyricsLoading.value = true
                val result = runCatching { lyricsRepo.lyrics(track, current.lyricsSource) }.getOrNull()
                val found = (result as? LyricsRepository.Result.Found)?.lyrics
                // Иногда сервер отдаёт строку "null" — это не текст песни.
                val cleaned = found?.takeIf { lyrics ->
                    val plain = lyrics.plain.trim()
                    plain.isNotEmpty() && !plain.equals("null", ignoreCase = true)
                }
                if (cleaned != null) {
                    val hasBetterSync = cleaned.synced && cached?.synced != true
                    val hasWordsUpgrade = cleaned.wordSynced && cached?.wordSynced != true
                    val shouldReplace = !cacheUsable || hasBetterSync || hasWordsUpgrade
                    if (shouldReplace) {
                        // Сохраняем в кэш.
                        scope.launch { runCatching { lyricsCache.put(cleaned) } }
                    }
                    // Не перетираем уже показанный синхронизированный текст
                    // обычным, если синхронизации нет.
                    if ((hasBetterSync || hasWordsUpgrade || !cacheUsable) && stillCurrent()) {
                        _lyrics.value = if (!current.syncLyrics) {
                            cleaned.copy(synced = false, lines = emptyList())
                        } else {
                            cleaned
                        }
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
        WaveTrace.log("WAVE FILTERS", "requested mood=$mood diversity=$diversity language=$language dirty=true")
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
            repeatMode = _repeatMode.value,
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

        deactivateWave()
        // Старый снимок мог сохранить очередь с дублями (до исправления) —
        // чистим при восстановлении, чтобы они не всплыли в UI очереди.
        val restoredTracks = snapshot.tracks.distinctBy { it.id }
        if (restoredTracks.isEmpty()) return
        _tracks.value = restoredTracks
        _queueSource.value = snapshot.source
        _shuffleEnabled.value = snapshot.shuffle
        _repeatMode.value = snapshot.repeatMode
        _originalTracks = if (snapshot.originalIds.isNotEmpty()) {
            val byId = restoredTracks.associateBy { it.id }
            val ordered = snapshot.originalIds.mapNotNull { byId[it] }
                .distinctBy { it.id }
                .toMutableList()
            val known = ordered.mapTo(HashSet()) { it.id }
            ordered += restoredTracks.filter { it.id !in known }
            ordered
        } else {
            restoredTracks
        }

        val index = snapshot.index.coerceIn(0, restoredTracks.lastIndex)
        val start = restoredTracks[index]
        val url = resolveForPlayback(start)
        val items = restoredTracks.mapIndexed { i, track ->
            if (i == index && url != null) mediaItem(url, spoofed(track))
            else mediaItem(placeholderUrl(track.id), spoofed(track))
        }
        _addedIds.value = restoredTracks.map { it.id }
        player.setMediaItems(items, index, snapshot.positionMs.coerceAtLeast(0))
        // Порядок уже восстановлен из снимка; Media3 shuffle всегда выключен.
        player.shuffleModeEnabled = false
        applyPlayerRepeatMode()
        _currentIndex.value = index
        _currentTrack.value = spoofed(start)
        applyTrackDuration(start)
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

    // ── Отчёты о прослушивании ─────────────────────────────────────────

    /**
     * Начинает новую пару START/END. Сам START уходит только когда плеер
     * реально начал играть — до этого трек мог не резолвиться.
     */
    private fun beginPlay(trackId: String) {
        val track = _tracks.value.firstOrNull { it.id == trackId } ?: return
        activePlay = ActivePlay(
            track = track,
            source = _queueSource.value,
            index = player.currentMediaItemIndex,
            lastPositionMs = player.currentPosition.coerceAtLeast(0),
        )
    }

    /**
     * Отправляет START, как только плеер реально заиграл.
     *
     * Вызывается не только из onIsPlayingChanged: при бесшовном переходе
     * Media3 не меняет isPlaying (следующий трек уже загружен), поэтому
     * колбэк не срабатывает. Без явного вызова START нового трека терялся
     * бы вместе с END: finalizeActivePlay не отправляет END, пока не был
     * отправлен START.
     */
    private fun ensureActivePlayStarted() {
        val play = activePlay ?: return
        if (play.started || play.ended) return
        if (!player.isPlaying) return
        val now = System.currentTimeMillis()
        play.started = true
        play.startedAtMs = now
        play.lastResumeAtMs = now
        play.startPositionMs = player.currentPosition.coerceAtLeast(0)
        play.lastPositionMs = play.startPositionMs
        // Правдивая метрика: трек считается сыгранным из кэша, только если он
        // уже целиком лежал в кэше/скачанном на момент старта, а не докачался по ходу.
        play.fromCache = isTrackCached(play.track) || audioCache.isCached(play.track.id)
        val source = play.source
        val sessionId = if (source.kind == QueueKind.WAVE && waveActive) {
            radioSessionId
        } else {
            null
        }
        val batch = if (source.kind == QueueKind.WAVE && waveActive) {
            trackBatchIds[play.track.id] ?: batchId
        } else {
            null
        }
        play.startJob = scope.launch {
            runCatching {
                playReports.add(
                    "start",
                    play.playId,
                    api.buildPlayStart(
                        playId = play.playId,
                        track = play.track,
                        source = source,
                        radioSessionId = sessionId,
                        batchId = batch,
                        trackLengthSeconds = player.duration
                            .takeIf { it > 0 }
                            ?.div(1000.0),
                        fromCache = play.fromCache,
                    ),
                )
            }
        }
        // Отправляем сразу, не дожидаясь следующего трека.
        play.startJob?.let { job ->
            scope.launch {
                job.join()
                flushPlayReports()
            }
        }
    }

    /** Запоминает последнюю позицию, пока плеер ещё на текущем элементе. */
    private fun capturePlayPosition() {
        val play = activePlay ?: return
        if (player.mediaItemCount == 0) return
        if (player.currentMediaItemIndex != play.index) return
        val position = player.currentPosition.coerceAtLeast(0)
        play.lastPositionMs = position
        if (play.started && position > 0) play.maxStage = "play"
    }

    /**
     * Закрывает текущую пару START/END. END отправляется ровно один раз;
     * START всегда уходит раньше END (ждём job старта).
     *
     * Возвращает реально прослушанные секунды трека — те же данные, что уходят
     * в отчёт о воспроизведении. Feedback волны обязан использовать именно их:
     * настенные часы с паузами годятся только для отчёта, а не для сигнала
     * рекомендаций (пауза не должна считаться прослушиванием).
     * null — если пара не была начата или уже закрыта.
     */
    private fun finalizeActivePlay(
        changeReason: String,
        completed: Boolean = false,
        isRepeated: Boolean = false,
    ): Double? {
        val play = activePlay ?: return null
        if (play.ended) return null
        play.ended = true
        activePlay = null
        if (!play.started) return null

        val now = System.currentTimeMillis()
        var playedMs = play.accumulatedMs
        if (play.lastResumeAtMs > 0) {
            playedMs += (now - play.lastResumeAtMs).coerceAtLeast(0)
            play.lastResumeAtMs = 0
        }
        capturePositionFor(play)
        val positionMs = play.lastPositionMs.coerceAtLeast(0)
        val positionDeltaMs = (positionMs - play.startPositionMs).coerceAtLeast(0)
        // Без перемоток позиция точнее «настенных» часов: буферизация не
        // съедает прослушанное время. С перемоткой считаем реально игравшее.
        val listenedMs = if (play.seek) playedMs else maxOf(playedMs, positionDeltaMs)
        val lengthSec = (play.track.durationMs / 1000.0).takeIf { it > 1.0 }
            ?: (player.duration.takeIf { it > 0 }?.div(1000.0) ?: 1.0)
        val totalSec = (listenedMs / 1000.0).coerceIn(0.0, lengthSec)
        val endSec = when {
            completed -> lengthSec
            play.source.kind == QueueKind.WAVE -> totalSec
            else -> (positionMs / 1000.0).coerceIn(0.0, lengthSec)
        }
        val source = play.source
        val sessionId = if (source.kind == QueueKind.WAVE && waveActive) radioSessionId else null
        val batch = if (source.kind == QueueKind.WAVE && waveActive) {
            trackBatchIds[play.track.id] ?: batchId
        } else {
            null
        }
        val startJob = play.startJob
        val startTimestamp = play.startTimestamp
        val maxStage = play.maxStage
        val endPayload = api.buildPlayEnd(
            playId = play.playId,
            track = play.track,
            source = source,
            startTimestamp = startTimestamp,
            totalPlayedSeconds = totalSec,
            endPositionSeconds = endSec,
            changeReason = changeReason,
            maxPlayerStage = maxStage,
            seek = play.seek,
            pause = play.pause,
            isRepeated = isRepeated,
            radioSessionId = sessionId,
            batchId = batch,
            trackLengthSeconds = lengthSec,
            fromCache = play.fromCache,
        )
        scope.launch {
            runCatching {
                // START должен попасть в очередь раньше END с тем же playId.
                startJob?.join()
                playReports.add("end", play.playId, endPayload)
            }
            flushPlayReports()
        }
        return totalSec
    }

    /** Трек играет из скачанного файла/кэша, а не из сети. */
    private fun isTrackCached(track: Track): Boolean = downloads.isDownloaded(track.id)

    /** Отправляет накопившиеся отчёты, если сеть доступна. */
    private suspend fun flushPlayReports() {
        if (realOffline.value) return
        runCatching { playReports.flush { api.sendPlayPayload(it) } }
    }

    private fun capturePositionFor(play: ActivePlay) {
        if (player.mediaItemCount == 0) return
        if (player.currentMediaItemIndex != play.index) return
        play.lastPositionMs = player.currentPosition.coerceAtLeast(0)
    }

    private fun transitionChangeReason(reason: Int, previousIndex: Int, newIndex: Int): String =
        when (reason) {
            Player.MEDIA_ITEM_TRANSITION_REASON_AUTO,
            Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> "finish"
            Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> when {
                previousIndex >= 0 && newIndex < previousIndex -> "back_skip"
                previousIndex >= 0 && newIndex > previousIndex -> "skip"
                else -> "other_track"
            }
            else -> "other_track"
        }

    /**
     * Best-effort END при остановке сервиса: иначе последний трек перед
     * закрытием приложения не попадёт в историю.
     */
    fun finalizeCurrentPlayForShutdown() {
        capturePlayPosition()
        finalizeActivePlay(changeReason = "other_track")
    }

    // ── Слушатель плеера ───────────────────────────────────────────────

    private inner class PlayerListener : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            _isLoading.value = state == Player.STATE_BUFFERING
            _isPlaying.value = player.isPlaying
            if (state == Player.STATE_ENDED) {
                // Последний трек в очереди доигрался — onMediaItemTransition
                // может не сработать (нет следующего трека), поэтому закрываем
                // пару START/END здесь, а не только на переходе.
                finalizeActivePlay(
                    changeReason = "finish",
                    completed = true,
                )
                scope.launch { handleQueueEnd() }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _isPlaying.value = isPlaying
            if (isPlaying) {
                _durationMs.value = if (player.duration > 0) player.duration else _durationMs.value
                if (activePlay == null) {
                    val trackId = player.currentMediaItem?.localConfiguration?.tag as? String
                    if (trackId != null) beginPlay(trackId)
                }
                ensureActivePlayStarted()
                activePlay?.let { play ->
                    // После паузы возвращаемся к накоплению времени.
                    if (play.started && play.lastResumeAtMs == 0L) {
                        play.lastResumeAtMs = System.currentTimeMillis()
                    }
                }
                // Пользователь продолжил воспроизведение — волна больше не
                // считается остановленной из-за сети.
                waveStoppedOffline = false
            } else {
                activePlay?.let { play ->
                    if (play.started && play.lastResumeAtMs > 0) {
                        val now = System.currentTimeMillis()
                        play.accumulatedMs += (now - play.lastResumeAtMs).coerceAtLeast(0)
                        play.lastResumeAtMs = 0
                        if (!player.playWhenReady) play.pause = true
                    }
                }
            }
            saveQueueSnapshot()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val trackId = mediaItem?.localConfiguration?.tag as? String ?: return
            val transitionGeneration = waveGeneration
            val suppressFeedback = suppressNextTransitionFeedback
            suppressNextTransitionFeedback = false
            val previousIndex = activePlay?.index ?: -1
            val newIndex = player.currentMediaItemIndex
            val sameEntity = activePlay?.let {
                !it.ended && it.index == newIndex && it.track.id == trackId
            } == true
            val auto = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
            val transitionTrack = _tracks.value.firstOrNull { it.id == trackId }
            WaveTrace.log(
                "TRANSITION",
                "reason=${transitionReasonName(reason)} index=$newIndex/${player.mediaItemCount} " +
                    "track=${transitionTrack?.rotorTrackId() ?: trackId} title=${transitionTrack?.title} " +
                    "sameEntity=$sameEntity suppress=$suppressFeedback waveActive=$waveActive " +
                    "prevTrack=$previousTrackId items=${player.mediaItemCount}",
            )
            // Замена placeholder на реальный URL (или другая правка плейлиста
            // вокруг текущего элемента) — не новый старт трека. Иначе повторно
            // уходил trackStarted и сбрасывалось время текущего трека.
            if (sameEntity) return
            // Новый трек всегда стартует без эффектов паузы предыдущего.
            resetPauseResumeEffectState()
            // Закрываем пару START/END предыдущего трека: авто-переход — finish,
            // ручной — skip/back_skip. Для повтора трека isRepeated=true.
            val finalizedPlayedSec = finalizeActivePlay(
                changeReason = transitionChangeReason(reason, previousIndex, newIndex),
                completed = auto,
                isRepeated = reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT,
            )
            // Предыдущий трек считается прослушанным (или пропущенным) только в волне.
            val previous = previousTrackId
            if (previous != null && previous != trackId && !suppressFeedback && waveActive) {
                // Честное время прослушивания: паузы не считаются прослушиванием.
                // Настенные часы раньше давали trackFinished с «прослушанными»
                // часами (трек 2 мин — 32 884 с) и портили модель рекомендаций.
                val seconds = finalizedPlayedSec ?: 0.0
                // Автопереход означает, что трек дослушан. Ручной переход/выбор
                // другого трека — это skip; trackFinished в таком случае портит волну.
                val feedbackType = if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                    "trackFinished"
                } else {
                    "skip"
                }
                if (skipFeedbackSentFor == previous) {
                    // onPlayerError уже отправил skip для этого трека.
                    WaveTrace.log(
                        "TRANSITION FEEDBACK",
                        "type=$feedbackType track=$previous skipped=alreadySentByError",
                    )
                    skipFeedbackSentFor = null
                } else {
                    WaveTrace.log(
                        "TRANSITION FEEDBACK",
                        "type=$feedbackType track=$previous seconds=$seconds " +
                            "reason=${transitionReasonName(reason)}",
                    )
                    val snapshot = feedbackSnapshot(previous)
                    scope.launch {
                        runCatching { sendFeedback(feedbackType, previous, seconds, snapshot) }
                    }
                }
            }
            // Запоминаем трек и источник перед обновлением.
            previousTrack = _tracks.value.firstOrNull { it.id == trackId }
            previousSource = _queueSource.value
            previousTrackId = trackId
            beginPlay(trackId)
            // Бесшовный автопереход не вызывает onIsPlayingChanged,
            // поэтому START нового трека запускаем здесь же.
            ensureActivePlayStarted()

            // Скачанный трек не требует сети: даём защитное окно, чтобы
            // фоновые проверки не перевели приложение в офлайн сразу после
            // старта волны или обычного воспроизведения.
            if (downloads.isDownloaded(trackId)) markPlaybackGrace()

            val track = _tracks.value.firstOrNull { it.id == trackId }
            if (waveActive && track != null) {
                val rotorId = track.rotorTrackId()
                // UGC-треков в истории волны быть не должно: их id (UUID)
                // сервер не принимает в feedback и в очереди продления.
                if (ROTOR_ID_REGEX.matches(rotorId) && waveHistory.lastOrNull() != rotorId) {
                    waveHistory.addLast(rotorId)
                    while (waveHistory.size > 2) waveHistory.removeFirst()
                }
            }
            _currentTrack.value = track?.let { spoofed(it) }
            _currentIndex.value = player.currentMediaItemIndex
            _positionMs.value = 0
            applyTrackDuration(track)
            if (track != null) loadLyrics(track)
            saveQueueSnapshot()

            // Ленивый placeholder: резолвим ссылку прямо при переходе.
            val uri = mediaItem?.localConfiguration?.uri?.toString()
            if (uri?.startsWith("placeholder://") == true) {
                scope.launch { playCurrentPlaceholder() }
            }

            scope.launch {
                if (waveActive && transitionGeneration == waveGeneration) {
                    if (!radioStartedSent) {
                        val startedSnapshot = feedbackSnapshot(trackId)
                        sendRadioStarted(startedSnapshot)
                        if (waveActive && transitionGeneration == waveGeneration) {
                            radioStartedSent = true
                        }
                    }
                    if (waveActive && transitionGeneration == waveGeneration) {
                        trackId.takeIf { it.isNotBlank() }?.let { id ->
                            val snapshot = feedbackSnapshot(id)
                            runCatching { sendFeedback("trackStarted", id, snapshot = snapshot) }
                        }
                    }
                }
            }
            preloadUpcoming()
            restartCachePrefetch()
            // Если до конца очереди осталось мало — продлеваем.
            val remaining = player.mediaItemCount - player.currentMediaItemIndex - 1
            if (waveActive) {
                WaveTrace.log(
                    "TRANSITION END",
                    "track=${track?.rotorTrackId() ?: trackId} index=${player.currentMediaItemIndex} " +
                        "items=${player.mediaItemCount} remaining=$remaining history=${waveHistory.toList()} " +
                        "radioStartedSent=$radioStartedSent",
                )
            }
            if (waveActive && remaining <= 0) scope.launch { extendWave() }
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.w(TAG, "ошибка воспроизведения: ${error.errorCodeName}")
            scope.launch {
                val trackId = currentTrackId() ?: return@launch
                val track = _tracks.value.firstOrNull { it.id == trackId }
                val networkAllowed = !_isOffline.value && !_manualOffline.value
                val replacementConfigured =
                    track != null && censor.hasConfiguredAudioReplacement(trackId, track)
                val currentUri = player.currentMediaItem?.localConfiguration?.uri?.toString()
                val failedUri = failedDataSourceUri(error)
                val placeholderFailed = failedUri?.startsWith("placeholder://") == true
                WaveTrace.log(
                    "PLAYER ERROR",
                    "track=$trackId code=${error.errorCodeName} uriScheme=${uriSchemeOf(currentUri)} " +
                        "failedUriScheme=${uriSchemeOf(failedUri)} placeholderFailed=$placeholderFailed " +
                        "waveActive=$waveActive mode=${if (usingSession) "session" else "legacy"} " +
                        "session=$radioSessionId",
                )

                // ExoPlayer не умеет играть схему placeholder:// и сообщает
                // об ошибке ещё до того, как резолвер успел получить ссылку
                // (особенно у UGC-треков с несколькими сетевыми попытками).
                // Это не ошибка трека: дожидаемся резолва, а не пропускаем его.
                if (currentUri?.startsWith("placeholder://") == true) {
                    Log.d(TAG, "placeholder playback error, awaiting URL for $trackId")
                    if (playCurrentPlaceholder()) return@launch
                } else if (placeholderFailed) {
                    // Ошибка относится к старому placeholder'у, который резолвер
                    // уже заменил реальным URL, пока onPlayerError ждал доставки
                    // на главный поток. Это не ошибка нового источника: тот же
                    // трек не пропускаем, устаревшую ошибку другого трека игнорируем.
                    val failedTrackId = failedUri?.removePrefix("placeholder://track/")
                    val currentTag = player.currentMediaItem?.localConfiguration?.tag as? String
                    if (failedTrackId != null && failedTrackId == currentTag) {
                        // На случай, если ExoPlayer уже успел зафиксировать
                        // состояние ошибки, заново готовим текущий элемент.
                        player.prepare()
                        player.play()
                    }
                    return@launch
                }

                // Сначала только источники подмены: скачанная подмена, локальный
                // файл, desktop-правило, затем удалённый URL при наличии сети.
                // Оригинал здесь нельзя брать: он может быть зацензурен.
                val spoofCandidates = mutableListOf<String>()
                if (track != null && !censor.isSpoofDisabled(trackId)) {
                    downloads.localSpoofUrlById(trackId)?.let { spoofCandidates += it }
                    censor.localFileUrl(trackId)?.let { spoofCandidates += it }
                    censor.desktopAudioReplacement(track)?.let { spoofCandidates += it }
                    if (networkAllowed) {
                        (censor.audioReplacement(trackId, track = track)
                            as? FckCensorEngine.AudioReplacement.Url)
                            ?.takeIf { it.remote }?.url?.let { spoofCandidates += it }
                    }
                }
                // Не повторяем URL, на котором уже упали: иначе бесконечный цикл.
                val spoofFallback = spoofCandidates.firstOrNull { it != currentUri }

                // Локальный файл уже не работает: если текущий источник — именно
                // скачанный файл, предлагать его снова бессмысленно (битый файл
                // падает каждый раз: PARSING_CONTAINER_MALFORMED из-за дырки в
                // загрузке, либо DECODING_FAILED для подменённого файла). Идём в
                // сеть и удаляем запись, чтобы трек перекачался заново.
                val downloadRecord = downloads.downloadedTrack(trackId)
                val localUrl = downloads.localUrlById(trackId)
                val localFileFailed = downloadRecord != null &&
                    localUrl != null && localUrl == currentUri

                // Оригинал — только если подмена вообще не настроена.
                val networkUrl = if (networkAllowed) {
                    runCatching {
                        resolver.streamUrl(trackId, isUgc = track?.isUgc == true)
                    }.getOrNull()
                } else {
                    null
                }
                val originalFallback = if (spoofFallback == null && !replacementConfigured) {
                    if (localFileFailed) {
                        networkUrl?.takeIf { it != currentUri }
                    } else {
                        (localUrl ?: networkUrl)?.takeIf { it != currentUri }
                    }
                } else {
                    null
                }
                if (localFileFailed) {
                    WaveTrace.log(
                        "DOWNLOAD CORRUPT",
                        "track=$trackId file=${uriSchemeOf(currentUri)} fallbackFound=${originalFallback != null} " +
                            "removing record networkAllowed=$networkAllowed",
                    )
                    scope.launch { runCatching { downloads.delete(trackId) } }
                }

                val fallback = spoofFallback ?: originalFallback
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
                // Повторные onPlayerError по тому же треку не должны слать
                // дубликат skip: фиксируем отправку до перехода.
                // Закрываем пару отчётов до skip-события: его totalPlayedSeconds
                // должен быть честным (без времени паузы/буферизации), иначе
                // сервер получает мусорный сигнал и портит рекомендации.
                capturePlayPosition()
                val playedSeconds = finalizeActivePlay(changeReason = "skip") ?: elapsedSeconds()
                if (waveActive && skipFeedbackSentFor != trackId) {
                    val snapshot = feedbackSnapshot(trackId)
                    skipFeedbackSentFor = trackId
                    scope.launch {
                        runCatching { sendFeedback("skip", trackId, playedSeconds, snapshot) }
                    }
                }
                if (player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                    prepareAndPlay()
                } else {
                    handleQueueEnd()
                }
            }
        }
    }

    private fun elapsedSeconds(): Double =
        (player.currentPosition.coerceAtLeast(0) / 1000.0)

    private fun transitionReasonName(reason: Int): String = when (reason) {
        Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED -> "playlist_changed"
        Player.MEDIA_ITEM_TRANSITION_REASON_AUTO -> "auto"
        Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> "seek"
        Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> "repeat"
        else -> "other($reason)"
    }

    /** Показывает ошибку и сам снимает её через несколько секунд (или по тапу). */
    private fun showError(message: String, ttlMs: Long = 8_000) {
        _error.value = message
        errorClearJob?.cancel()
        errorClearJob = scope.launch {
            delay(ttlMs)
            if (_error.value == message) _error.value = null
        }
    }

    private fun onError(message: String) {
        showError(message)
        _isLoading.value = false
    }

    fun clearError() {
        errorClearJob?.cancel()
        errorClearJob = null
        _error.value = null
    }

    /** Инициализация хранилищ: локальные подмены, удалённый список, загрузки, очередь. */
    suspend fun init() {
        if (initialized) {
            if (!_isOffline.value) {
                refreshOnlineData(notify = false)
                flushPlayReports()
            }
            return
        }
        initialized = true
        censor.loadLocal()
        downloads.load()
        val account = cache.account()
        uid = account?.uid?.takeIf { it != 0L }
        _likedIds.value = cache.likedIds().toSet()
        _dislikedIds.value = cache.dislikedIds().toSet()
        settings.current().let { station = it.station }

        // Сначала восстанавливаем очередь из кэша — это не требует сети.
        restoreQueue()

        // Сеть и токен трогаем только если она реально есть.
        if (!_isOffline.value) {
            refreshOnlineData(notify = false)
            // Отчёты, оставшиеся с прошлого запуска без сети.
            flushPlayReports()
        }
    }

    /** Скачивает байты обложки по URL (для сохранения в галерею). */
    suspend fun downloadCoverBytes(url: String): ByteArray? =
        api.downloadBytes(url)

    companion object {
        private const val TAG = "MusicRepository"
        private const val SESSION_FROM = "desktop-sidebar-radio-default"
        private const val MULTIWAVE_FROM = "desktop-own_collection-multiwave-radio-default"
        /** kind серверного плейлиста «Мне нравится» (не путать с локальным -1). */
        private const val LIKED_PLAYLIST_KIND = 3L
        const val USER_WAVE = "user:onyourwave"
        private const val MAX_PENDING_WAVE_FEEDBACK = 120
        private const val PLACEHOLDER_URL_PREFIX = "placeholder://track/"
        /**
         * Ротор-сессия принимает только каталожные trackId: число или
         * `id:albumId`. UGC-треки (UUID) сервер отклоняет с HTTP 400, поэтому
         * такие id не отправляются в feedback и не попадают в очередь продления.
         */
        private val ROTOR_ID_REGEX = Regex("^\\d+(:\\d+)?$")
    }
}

/**
 * Состояние одной пары отчётов START/END о прослушивании.
 * `playId` общий: без него сервер не связывает начало и конец.
 */
private data class ActivePlay(
    val playId: String = java.util.UUID.randomUUID().toString(),
    val track: Track,
    val source: QueueSource,
    val startTimestamp: String = java.time.Instant.now().toString(),
    val index: Int,
    var started: Boolean = false,
    var ended: Boolean = false,
    var startedAtMs: Long = 0L,
    var lastResumeAtMs: Long = 0L,
    var accumulatedMs: Long = 0L,
    var startPositionMs: Long = 0L,
    var lastPositionMs: Long = 0L,
    var seek: Boolean = false,
    var pause: Boolean = false,
    var maxStage: String = "prepare",
    var startJob: Job? = null,
    var fromCache: Boolean = false,
)
