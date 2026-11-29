package com.ymusicfree

import android.app.Application
import android.content.Context
import androidx.media3.common.util.UnstableApi
import com.ymusicfree.data.AccountCache
import com.ymusicfree.data.DeviceAuth
import com.ymusicfree.data.MusicRepository
import com.ymusicfree.data.SettingsStore
import com.ymusicfree.data.TokenStore
import com.ymusicfree.data.YandexApi
import com.ymusicfree.lyrics.LyricsCache
import com.ymusicfree.lyrics.LyricsRepository
import com.ymusicfree.offline.DownloadStore
import com.ymusicfree.playback.AudioEnergyController
import com.ymusicfree.playback.PlayerHolder
import com.ymusicfree.playback.StreamUrlCache
import com.ymusicfree.spoof.FckCensorEngine

/** Приложение-синглтон: единый доступ ко всем слоям. */
class App : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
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
    val playerHolder = PlayerHolder(context)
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
    )
    init {
        // Сетевые ошибки (в т.ч. слабый сигнал) переводят приложение в оффлайн.
        api.onConnectionLost = { music.reportConnectionLost() }
        // Любой успешный запрос возвращает приложение в онлайн.
        api.onConnectionAlive = { music.reportConnectionAlive() }
    }
}

/** Полный контейнер из статического доступа (UI). */
val Context.appContainer: AppContainer
    get() = (applicationContext as App).container
