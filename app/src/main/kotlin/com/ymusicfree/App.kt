package com.ymusicfree

import android.app.Application
import android.content.Context
import android.os.Bundle
import android.view.KeyEvent
import androidx.annotation.DrawableRes
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.SessionCommand
import com.ymusicfree.data.AccountCache
import com.ymusicfree.data.DeviceAuth
import com.ymusicfree.data.MusicRepository
import com.ymusicfree.data.SettingsStore
import com.ymusicfree.data.TokenStore
import com.ymusicfree.data.WaveTrace
import com.ymusicfree.data.YandexApi
import com.ymusicfree.lyrics.LyricsCache
import com.ymusicfree.lyrics.LyricsRepository
import com.ymusicfree.offline.DownloadStore
import com.ymusicfree.data.CensorshipReporter
import com.ymusicfree.playback.AudioCache
import com.ymusicfree.playback.AudioEnergyController
import com.ymusicfree.playback.LikeDislikeNotificationProvider
import com.ymusicfree.playback.PlayerHolder
import com.ymusicfree.playback.StreamUrlCache
import com.ymusicfree.spoof.FckCensorEngine

/** Приложение-синглтон: единый доступ ко всем слоям. */
class App : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        WaveTrace.init(this)
        container = AppContainer(this)
    }

    fun containerToken(): String? = container.tokenStore.accessToken
}

/**
 * Контейнер зависимостей. Создан вручную, чтобы не тянуть Hilt/Dagger.
 */
@UnstableApi
class AppContainer(context: Context) {
    val tokenStore = TokenStore(context)
    val settingsStore = SettingsStore(context)
    val cache = AccountCache(context)
    val api = YandexApi(tokenProvider = { tokenStore.accessToken })
    val deviceAuth = DeviceAuth()
    val censor = FckCensorEngine(context, api)
    val downloads = DownloadStore(context, api, censor, settingsStore)
    val lyrics = LyricsRepository(api)
    val lyricsCache = LyricsCache(context)
    val streamUrlCache = StreamUrlCache(context)
    val audioCache = AudioCache(context)
    val censorshipReporter = CensorshipReporter(context)
    val playerHolder = PlayerHolder(context, audioCache)
    val audioEnergy = AudioEnergyController(context, playerHolder.player)
    val music = MusicRepository(
        context = context,
        player = playerHolder.player,
        connectService = playerHolder::connectService,
        settings = settingsStore,
        api = api,
        censor = censor,
        downloads = downloads,
        lyricsRepo = lyrics,
        lyricsCache = lyricsCache,
        streamUrlCache = streamUrlCache,
        tokenStore = tokenStore,
        cache = cache,
        audioCache = audioCache,
    )
    init {
        // Кнопки лайка/дизлайка в медиа-уведомлении.
        playerHolder.notificationCommandHandler = { action ->
            when (action) {
                LikeDislikeNotificationProvider.COMMAND_LIKE -> {
                    music.toggleLikeCurrent()
                    true
                }
                LikeDislikeNotificationProvider.COMMAND_DISLIKE -> {
                    music.toggleDislikeCurrent()
                    true
                }
                else -> false
            }
        }
        // Переходы из системной медиа-карточки и уведомления ведём через
        // MusicRepository: в конце очереди ExoPlayer сам по себе не переключает
        // трек, а волна должна продлеваться, как и при нажатии в приложении.
        playerHolder.nextTrackHandler = {
            music.next()
            true
        }
        playerHolder.previousTrackHandler = {
            music.previous()
            true
        }
        // Системные медиа-кнопки (уведомление, наушники, Bluetooth, экран
        // блокировки) ведём через MusicRepository: он восстанавливает плеер
        // из IDLE/ENDED и корректно обрабатывает конец очереди и волны.
        playerHolder.mediaButtonHandler = { keyCode ->
            when (keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY -> {
                    music.play()
                    true
                }
                KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                    music.pause()
                    true
                }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> {
                    music.toggle()
                    true
                }
                KeyEvent.KEYCODE_MEDIA_NEXT -> {
                    music.next()
                    true
                }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                    music.previous()
                    true
                }
                KeyEvent.KEYCODE_MEDIA_STOP -> {
                    music.pause()
                    true
                }
                else -> false
            }
        }
        // Android 13+ рисует кнопки медиаплеера в шторке из custom layout
        // сессии, поэтому дублируем лайк/дизлайк и там.
        playerHolder.customLayoutProvider = {
            val trackId = playerHolder.currentTrackId()
            val hasTrack = !trackId.isNullOrBlank()
            val liked = trackId != null && music.likedIds.value.contains(trackId)
            val disliked = trackId != null && music.dislikedIds.value.contains(trackId)
            listOf(
                notificationButton(
                    command = LikeDislikeNotificationProvider.COMMAND_DISLIKE,
                    iconRes = if (disliked) {
                        R.drawable.ic_heart_crossed_filled
                    } else {
                        R.drawable.ic_heart_crossed_outline
                    },
                    label = if (disliked) "Убрать дизлайк" else "Не нравится",
                    enabled = hasTrack,
                ),
                notificationButton(
                    command = LikeDislikeNotificationProvider.COMMAND_LIKE,
                    iconRes = if (liked) {
                        R.drawable.ic_heart_filled
                    } else {
                        R.drawable.ic_heart_outline
                    },
                    label = if (liked) "Убрать лайк" else "Нравится",
                    enabled = hasTrack,
                ),
            )
        }
        playerHolder.refreshCustomLayout()
        // Сетевые ошибки (в т.ч. слабый сигнал) переводят приложение в оффлайн.
        api.onConnectionLost = { music.reportConnectionLost() }
        // Любой успешный запрос возвращает приложение в онлайн.
        api.onConnectionAlive = { music.reportConnectionAlive() }
    }

    private fun notificationButton(
        command: String,
        @DrawableRes iconRes: Int,
        label: String,
        enabled: Boolean,
    ): CommandButton =
        CommandButton.Builder(CommandButton.ICON_UNDEFINED)
            .setCustomIconResId(iconRes)
            .setSessionCommand(SessionCommand(command, Bundle.EMPTY))
            .setDisplayName(label)
            .setEnabled(enabled)
            .build()
}

/** Полный контейнер из статического доступа (UI). */
val Context.appContainer: AppContainer
    get() = (applicationContext as App).container
