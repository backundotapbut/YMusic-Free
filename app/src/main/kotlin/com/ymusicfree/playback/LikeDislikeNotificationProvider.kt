package com.ymusicfree.playback

import android.content.Context
import android.os.Bundle
import androidx.annotation.DrawableRes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.R as Media3R
import com.google.common.collect.ImmutableList
import com.ymusicfree.R

/**
 * Медиа-уведомление с кнопками «не нравится» и «нравится».
 *
 * Слева от «предыдущего» добавляется дизлайк, справа от «следующего» — лайк.
 * В компактном виде (например, овальная плашка на экране блокировки Samsung)
 * всегда остаются только prev / play-pause / next: для них явно задаём
 * индексы компактного вида через extras, а лайк/дизлайк их не имеют и в
 * компактную раскладку не попадают даже в конце очереди.
 *
 * Команды должны быть выданы контроллеру в [MediaSession.Callback.onConnect],
 * иначе нажатие на кнопку не дойдёт до сессии.
 */
@UnstableApi
class LikeDislikeNotificationProvider(
    private val context: Context,
    private val likedIds: () -> Set<String>,
    private val dislikedIds: () -> Set<String>,
) : DefaultMediaNotificationProvider(context) {

    override fun getMediaButtons(
        session: MediaSession,
        playerCommands: Player.Commands,
        customLayout: ImmutableList<CommandButton>,
        showPauseButton: Boolean,
    ): ImmutableList<CommandButton> {
        // Custom layout сессии уже отдаётся системе отдельно (см.
        // PlayerHolder.customLayoutProvider). Сюда его не подмешиваем, иначе
        // лайк/дизлайк продублируются.
        val trackId = session.player.currentMediaItem?.localConfiguration?.tag as? String
        val hasTrack = !trackId.isNullOrBlank()
        val liked = hasTrack && likedIds().contains(trackId)
        val disliked = hasTrack && dislikedIds().contains(trackId)

        // Список строим сами и не зависим от playerCommands: иначе в конце
        // очереди prev/next пропадают, и Samsung подставляет в компактную
        // плашку первый actions (дизлайк). Нажатия всё равно идут через
        // MusicRepository (обработчик медиа-кнопок), который сам решает,
        // продлить волну или повторить очередь.
        val previous = playerButton(
            playerCommand = Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            iconRes = Media3R.drawable.media3_icon_previous,
            label = context.getString(Media3R.string.media3_controls_seek_to_previous_description),
            compactIndex = 0,
        )
        val playPause = playerButton(
            playerCommand = Player.COMMAND_PLAY_PAUSE,
            iconRes = if (showPauseButton) {
                Media3R.drawable.media3_icon_pause
            } else {
                Media3R.drawable.media3_icon_play
            },
            label = context.getString(
                if (showPauseButton) {
                    Media3R.string.media3_controls_pause_description
                } else {
                    Media3R.string.media3_controls_play_description
                },
            ),
            compactIndex = 1,
        )
        val next = playerButton(
            playerCommand = Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            iconRes = Media3R.drawable.media3_icon_next,
            label = context.getString(Media3R.string.media3_controls_seek_to_next_description),
            compactIndex = 2,
        )

        return ImmutableList.Builder<CommandButton>()
            .add(
                thumbButton(
                    command = COMMAND_DISLIKE,
                    iconRes = if (disliked) {
                        R.drawable.ic_heart_crossed_filled
                    } else {
                        R.drawable.ic_heart_crossed_outline
                    },
                    label = if (disliked) "Убрать дизлайк" else "Не нравится",
                    enabled = hasTrack,
                ),
            )
            .add(previous)
            .add(playPause)
            .add(next)
            .add(
                thumbButton(
                    command = COMMAND_LIKE,
                    iconRes = if (liked) {
                        R.drawable.ic_heart_filled
                    } else {
                        R.drawable.ic_heart_outline
                    },
                    label = if (liked) "Убрать лайк" else "Нравится",
                    enabled = hasTrack,
                ),
            )
            .build()
    }

    private fun playerButton(
        playerCommand: Int,
        @DrawableRes iconRes: Int,
        label: String,
        compactIndex: Int,
    ): CommandButton =
        CommandButton.Builder(CommandButton.ICON_UNDEFINED)
            .setCustomIconResId(iconRes)
            .setPlayerCommand(playerCommand)
            .setDisplayName(label)
            .setExtras(
                Bundle().apply {
                    putInt(DefaultMediaNotificationProvider.COMMAND_KEY_COMPACT_VIEW_INDEX, compactIndex)
                },
            )
            .build()

    private fun thumbButton(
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

    companion object {
        const val COMMAND_LIKE = "com.ymusicfree.notification.LIKE"
        const val COMMAND_DISLIKE = "com.ymusicfree.notification.DISLIKE"
    }
}
