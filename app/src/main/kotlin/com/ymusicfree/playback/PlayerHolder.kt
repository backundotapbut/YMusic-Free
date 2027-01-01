package com.ymusicfree.playback

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.AdtsExtractor
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.ymusicfree.MainActivity

/**
 * Владелец плеера и медиа-сессии.
 *
 * Плеер один на приложение: UI обращается к нему напрямую, сервис — через
 * ту же сессию. Media3 сам строит современное медиа-уведомление с обложкой,
 * метаданными, перемоткой и кнопками управления.
 */
@UnstableApi
class PlayerHolder(context: Context, val audioCache: AudioCache) {

    private val appContext = context.applicationContext

    /** Держим future, чтобы внутренний контроллер не был освобождён сборщиком. */
    private var serviceController: ListenableFuture<MediaController>? = null

    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setMediaSourceFactory(
            DefaultMediaSourceFactory(
                // Аудио читается через дисковый кэш: проигранное и предзагруженное
                // остаётся в SimpleCache, а не держится в памяти.
                audioCache.dataSourceFactory,
                // ADTS/AAC по умолчанию считается неперематываемым: ExoPlayer
                // создаёт SeekMap.Unseekable, и seekTo сбрасывает на 00:00.
                // Constant-bitrate seeking делает такие файлы перематываемыми.
                DefaultExtractorsFactory()
                    .setAdtsExtractorFlags(AdtsExtractor.FLAG_ENABLE_CONSTANT_BITRATE_SEEKING),
            ),
        )
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .setUsage(C.USAGE_MEDIA)
                .build(),
            /* handleAudioFocus = */ true,
        )
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_LOCAL)
        .build()

    private val sessionActivity: PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /**
     * Обработчик кастомных команд из уведомления (лайк/дизлайк).
     *
     * Задаётся контейнером после создания MusicRepository, чтобы PlayerHolder
     * не зависел от слоя данных. Возвращает true, если команда обработана.
     */
    var notificationCommandHandler: ((String) -> Boolean)? = null

    /**
     * Обработчик системных медиа-кнопок (уведомление, наушники, Bluetooth,
     * экран блокировки): получает keyCode из KeyEvent.
     *
     * Возвращает true, если событие обработано. Нужен, чтобы нажатия шли
     * через MusicRepository, который умеет восстановить плеер из IDLE/ENDED
     * и учитывает конец очереди/волны, а не только дергал ExoPlayer напрямую.
     */
    var mediaButtonHandler: ((Int) -> Boolean)? = null

    /**
     * Переход к следующему/предыдущему треку по команде из системы
     * (медиа-карточка, уведомление, экран блокировки, Bluetooth).
     *
     * Возвращает true, если команда обработана. Задаётся контейнером после
     * создания MusicRepository.
     */
    var nextTrackHandler: (() -> Boolean)? = null
    var previousTrackHandler: (() -> Boolean)? = null

    /**
     * Поставщик кнопок для системного медиаплеера (Android 13+).
     *
     * В шторке уведомлений System UI строит кнопки не из actions уведомления,
     * а из custom actions платформенной медиа-сессии. Без custom layout там
     * видны только prev/play/next, поэтому лайк и дизлайк нужно отдавать и сюда.
     */
    var customLayoutProvider: (() -> List<CommandButton>)? = null

    /** Пересобирает custom layout сессии (иконки лайка/дизлайка). */
    fun refreshCustomLayout() {
        val provider = customLayoutProvider ?: return
        val layout = runCatching { provider() }.getOrNull() ?: return
        val looper = session.player.applicationLooper
        if (Looper.myLooper() == looper) {
            runCatching { session.setCustomLayout(layout) }
        } else {
            Handler(looper).post { runCatching { session.setCustomLayout(layout) } }
        }
    }

    private val notificationCommands = listOf(
        SessionCommand(LikeDislikeNotificationProvider.COMMAND_LIKE, Bundle.EMPTY),
        SessionCommand(LikeDislikeNotificationProvider.COMMAND_DISLIKE, Bundle.EMPTY),
    )

    private val sessionCallback = object : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val availableCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                .buildUpon()
                .addSessionCommands(notificationCommands)
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(availableCommands)
                .build()
        }

        override fun onMediaButtonEvent(
            session: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            intent: Intent,
        ): Boolean {
            val keyEvent = intent.extras?.get(Intent.EXTRA_KEY_EVENT) as? KeyEvent
                ?: return false
            // MediaSessionImpl пропускает сюда только ACTION_DOWN, но
            // повторные нажатия (удержание) игнорируем, чтобы не слать
            // лавину переключений трека.
            if (keyEvent.action != KeyEvent.ACTION_DOWN || keyEvent.repeatCount > 0) {
                return true
            }
            return mediaButtonHandler?.invoke(keyEvent.keyCode) == true
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            val handled = notificationCommandHandler?.invoke(customCommand.customAction) == true
            val result = if (handled) {
                SessionResult.RESULT_SUCCESS
            } else {
                SessionResult.RESULT_ERROR_NOT_SUPPORTED
            }
            return Futures.immediateFuture(SessionResult(result))
        }
    }

    /**
     * Обёртка плеера только для [MediaSession].
     *
     * ExoPlayer в конце очереди убирает из доступных команд переход вперёд
     * и назад. Из-за этого System UI (в частности, компактная овальная
     * карточка на экране блокировки Samsung) выбрасывает кнопку «следующий»
     * и подставляет на её место первый custom action — дизлайк. Поэтому для
     * сессии всегда рекламируем обе команды перехода, а сами переходы ведём
     * через MusicRepository: он умеет продлить волну, обработать конец
     * очереди и повтор, а не только дергать ExoPlayer напрямую.
     */
    private val sessionPlayer: Player = object : ForwardingPlayer(player) {
        override fun getAvailableCommands(): Player.Commands {
            val commands = super.getAvailableCommands()
            if (commands.contains(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM) &&
                commands.contains(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            ) {
                return commands
            }
            return commands.buildUpon()
                .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .build()
        }

        override fun isCommandAvailable(command: Int): Boolean =
            getAvailableCommands().contains(command)

        override fun seekToNextMediaItem() {
            if (nextTrackHandler?.invoke() == true) return
            super.seekToNextMediaItem()
        }

        override fun seekToNext() {
            if (nextTrackHandler?.invoke() == true) return
            super.seekToNext()
        }

        override fun seekToPreviousMediaItem() {
            if (previousTrackHandler?.invoke() == true) return
            super.seekToPreviousMediaItem()
        }

        override fun seekToPrevious() {
            if (previousTrackHandler?.invoke() == true) return
            super.seekToPrevious()
        }
    }

    var session: MediaSession = MediaSession.Builder(context, sessionPlayer)
        .setSessionActivity(sessionActivity)
        .setCallback(sessionCallback)
        .build()

    /**
     * Подключает внутренний [MediaController] к [PlaybackService].
     *
     * Без хотя бы одного контроллера [androidx.media3.session.MediaSessionService]
     * не создаёт уведомление и не переходит в foreground: вызов
     * `startForegroundService()` в таком случае падает по таймауту. Контроллер
     * нужен только для жизненного цикла сервиса — управление идёт напрямую
     * через [player].
     */
    fun connectService() {
        if (serviceController != null) return
        val token = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
        val future = MediaController.Builder(appContext, token).buildAsync()
        serviceController = future
        future.addListener(
            {
                // Ошибку подключения не роняем: воспроизведение работает и без
                // уведомления, если система запретила foreground-сервис.
                runCatching { future.get() }
            },
            ContextCompat.getMainExecutor(appContext),
        )
    }

    /** id текущего трека для feedback: берём из tag MediaItem. */
    fun currentTrackId(): String? =
        player.currentMediaItem?.localConfiguration?.tag as? String
}
