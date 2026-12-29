@file:OptIn(UnstableApi::class)

package dev.inaki.app.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.inaki.app.notifications.AndroidMessageNotificationSurface
import java.io.File

/**
 * Plays the audio of the chats in the background (S7) with a media notification (S8), one audio
 * after another in a cascade (audio-cascade S2): the
 * [ExoPlayer] handles audio focus (a call or another app's stream pauses it, a notification sound
 * ducks it) and pauses when the headphones are unplugged.
 */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(attributesFor(C.AUDIO_CONTENT_TYPE_MUSIC), /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(SKIP_MS)
            .setSeekForwardIncrementMs(SKIP_MS)
            .build()
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                // The track ended: nothing stays loaded, so the notification goes away. A cascade's
                // waits for the next one, which the app appends or, if none comes, unloads it.
                if (playbackState == Player.STATE_ENDED && unloadsWhenEnded(player.currentMediaItem)) player.clearMediaItems()
            }

            // A next audio queued or dropped: the notification's next follows it.
            override fun onTimelineChanged(timeline: Timeline, reason: Int) = updateNotificationCommands()

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                // A voice note is speech, anything else music: the system ducks and pauses accordingly.
                mediaItem?.let { player.setAudioAttributes(attributesFor(audioContentTypeOf(it)), /* handleAudioFocus = */ true) }
                // Tapping the notification opens the chat of the track playing.
                mediaItem?.chatTarget()?.let { session?.setSessionActivity(openChat(it)) }
                updateNotificationCommands()
            }
        })
        session = MediaSession.Builder(this, player)
            .setCallback(Callback(File(cacheDir, "media"), ::getString))
            .build()
    }

    /** Previous and next only while a cascade plays, next only when one is queued (audio-cascade S5, N2). */
    private fun updateNotificationCommands() {
        val current = session ?: return
        val notification = current.mediaNotificationControllerInfo ?: return
        val player = current.player
        val item = player.currentMediaItem
        val hasNext = player.hasNextMediaItem()
        current.setAvailableCommands(notification, NOTIFICATION_SESSION_COMMANDS, notificationCommandsFor(item, hasNext))
        current.setMediaButtonPreferences(notification, ImmutableList.copyOf(notificationButtonsFor(item, hasNext, ::getString)))
    }

    private fun attributesFor(contentType: Int) =
        AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(contentType).build()

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** Swiping the app away stops it, unless it is playing: that is what the notification is for. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    private fun openChat(chat: ChatTarget): PendingIntent =
        AndroidMessageNotificationSurface.openChatIntent(this, chat.serverId, chat.sessionId, chat.title.orEmpty())

    private class Callback(private val mediaRoot: File, private val text: (Int) -> String) : MediaSession.Callback {
        override fun onConnectAsync(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.ConnectionResult> {
            if (!session.isMediaNotificationController(controller)) {
                return super.onConnectAsync(session, controller)
            }
            // The notification may play, pause and skip 5 seconds, and change audio only in a cascade: no scrubbing.
            val item = session.player.currentMediaItem
            val hasNext = session.player.hasNextMediaItem()
            return Futures.immediateFuture(
                MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(NOTIFICATION_SESSION_COMMANDS)
                    .setAvailablePlayerCommands(notificationCommandsFor(item, hasNext))
                    .setMediaButtonPreferences(notificationButtonsFor(item, hasNext, text))
                    .build(),
            )
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            val action = notificationActionOf(customCommand.customAction)
                ?: return super.onCustomCommand(session, controller, customCommand, args)
            when (action) {
                NotificationAction.SEEK_BACK -> session.player.seekBack()
                NotificationAction.SEEK_FORWARD -> session.player.seekForward()
                NotificationAction.PREVIOUS -> session.player.seekToPrevious()
                NotificationAction.NEXT -> session.player.seekToNext()
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> {
            val playable = mediaItems.map { resolvePlayable(it, mediaRoot) }
            if (playable.any { it == null }) {
                return Futures.immediateFailedFuture(UnsupportedOperationException("Only files of the media cache can be played"))
            }
            return Futures.immediateFuture(ImmutableList.copyOf(playable.filterNotNull()))
        }
    }
}
