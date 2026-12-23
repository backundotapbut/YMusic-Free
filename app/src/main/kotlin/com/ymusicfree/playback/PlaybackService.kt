package com.ymusicfree.playback

import android.content.Intent
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.ymusicfree.App
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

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

    /** Область для подписки на лайки/дизлайки: живёт вместе с сервисом. */
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * Media3 обновляет уведомление только по событиям playback state,
     * playWhenReady, метаданных и timeline. При замене элемента с теми же
     * метаданными (или после сетевого сбоя) событие может не прийти, и
     * уведомление «залипает» на предыдущем треке до паузы. Поэтому обновляем
     * его принудительно на каждый переход и смену метаданных.
     */
    private val notificationListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            // Смена трека меняет и состояние лайка/дизлайка в системном
            // медиаплеере Android 13+.
            (application as? App)?.container?.playerHolder?.refreshCustomLayout()
            refreshNotification()
        }

        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
            refreshNotification()
        }
    }

    override fun onCreate() {
        super.onCreate()
        val container = (application as App).container
        setMediaNotificationProvider(
            LikeDislikeNotificationProvider(
                context = this,
                likedIds = { container.music.likedIds.value },
                dislikedIds = { container.music.dislikedIds.value },
            ),
        )
        val current = container.playerHolder.session
        session = current
        current.player.addListener(notificationListener)
        // После перезапуска сервиса системный медиаплеер должен получить
        // актуальные кнопки лайка/дизлайка для текущего трека.
        container.playerHolder.refreshCustomLayout()
        // Кнопки лайка/дизлайка меняют иконку: пересобираем уведомление
        // при каждом изменении состояния, включая нажатия в самом уведомлении
        // и лайки из UI. Первый (стартовый) снимок пропускаем, чтобы не
        // показывать уведомление до начала воспроизведения.
        serviceScope.launch {
            combine(container.music.likedIds, container.music.dislikedIds) { liked, disliked ->
                liked to disliked
            }
                .drop(1)
                .collect {
                    container.playerHolder.refreshCustomLayout()
                    refreshNotification()
                }
        }
    }

    private fun refreshNotification() {
        val current = session ?: return
        val player = current.player
        // В foreground — только когда реально играем (ready/buffering).
        // Иначе обновляем уведомление, не поднимая сервис в foreground.
        val foreground = player.playWhenReady &&
            (player.playbackState == Player.STATE_READY ||
                player.playbackState == Player.STATE_BUFFERING)
        // Media3 при foreground-обновлении вызывает startForegroundService().
        // Если приложение в фоне (например, после окончания трека, запущенного
        // без подмены, когда волна стартует из сервиса), система может бросить
        // ForegroundServiceStartNotAllowedException. В этом случае безопасно
        // обновляем уведомление без перевода сервиса в foreground.
        try {
            onUpdateNotification(current, foreground)
        } catch (error: RuntimeException) {
            if (foreground) {
                runCatching { onUpdateNotification(current, false) }
            } else {
                runCatching { }
            }
        }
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
        serviceScope.cancel()
        runCatching { (application as? App)?.container?.music?.finalizeCurrentPlayForShutdown() }
        session?.player?.removeListener(notificationListener)
        session = null
        super.onDestroy()
    }
}
