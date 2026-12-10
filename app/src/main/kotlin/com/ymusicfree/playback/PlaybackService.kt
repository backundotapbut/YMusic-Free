package com.ymusicfree.playback

import android.content.Intent
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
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

    /**
     * Media3 обновляет уведомление только по событиям playback state,
     * playWhenReady, метаданных и timeline. При замене элемента с теми же
     * метаданными (или после сетевого сбоя) событие может не прийти, и
     * уведомление «залипает» на предыдущем треке до паузы. Поэтому обновляем
     * его принудительно на каждый переход и смену метаданных.
     */
    private val notificationListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            refreshNotification()
        }

        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
            refreshNotification()
        }
    }

    override fun onCreate() {
        super.onCreate()
        val current = (application as App).container.playerHolder.session
        session = current
        current.player.addListener(notificationListener)
    }

    private fun refreshNotification() {
        val current = session ?: return
        val player = current.player
        // В foreground — только когда реально играем (ready/buffering).
        // Иначе обновляем уведомление, не поднимая сервис в foreground.
        val foreground = player.playWhenReady &&
            (player.playbackState == Player.STATE_READY ||
                player.playbackState == Player.STATE_BUFFERING)
        onUpdateNotification(current, foreground)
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
        runCatching { (application as? App)?.container?.music?.finalizeCurrentPlayForShutdown() }
        session?.player?.removeListener(notificationListener)
        session = null
        super.onDestroy()
    }
}
