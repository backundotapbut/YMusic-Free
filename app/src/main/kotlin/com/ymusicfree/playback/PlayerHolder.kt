package com.ymusicfree.playback

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.AdtsExtractor
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionToken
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
class PlayerHolder(context: Context) {

    private val appContext = context.applicationContext

    /** Держим future, чтобы внутренний контроллер не был освобождён сборщиком. */
    private var serviceController: ListenableFuture<MediaController>? = null

    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setMediaSourceFactory(
            DefaultMediaSourceFactory(
                DefaultDataSource.Factory(context),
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

    var session: MediaSession = MediaSession.Builder(context, player)
        .setSessionActivity(sessionActivity)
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
    fun currentTrackId(): Long? =
        player.currentMediaItem?.localConfiguration?.tag as? Long
}
