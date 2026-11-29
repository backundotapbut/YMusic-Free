package com.ymusicfree.playback

import android.content.Intent
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.ymusicfree.App

/**
 * Foreground-сервис воспроизведения.
 *
 * Ничего не рисует вручную: Media3 показывает своё стандартное современное
 * уведомление (обложка, метаданные, перемотка, play/pause, prev/next), а также
 * отдаёт управление экрану блокировки, Bluetooth и Android Auto.
 */
@UnstableApi
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        session = (application as App).container.playerHolder.session
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        // Сессия общая с приложением: не освобождаем её здесь,
        // иначе после перезапуска сервиса UI останется без плеера.
        session = null
        super.onDestroy()
    }
}
