@file:OptIn(UnstableApi::class)

package dev.inaki.app.playback

import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionCommands
import dev.inaki.app.R
import java.io.File

/**
 * What the media notification's controller may do (S8): play, pause, skip [SKIP_MS] back or forward,
 * and read what it shows. Only a cascade adds previous and next ([notificationCommandsFor]).
 */
internal val NOTIFICATION_PLAYER_COMMANDS: Player.Commands = Player.Commands.Builder()
    .add(Player.COMMAND_PLAY_PAUSE)
    .add(Player.COMMAND_GET_CURRENT_MEDIA_ITEM)
    .add(Player.COMMAND_GET_METADATA)
    .add(Player.COMMAND_GET_TIMELINE)
    .add(Player.COMMAND_SEEK_BACK)
    .add(Player.COMMAND_SEEK_FORWARD)
    .build()

/** How far the back and forward buttons go, in the notification and in the mini player. */
internal const val SKIP_MS = 5_000L

/**
 * The buttons of the notification. They are the app's own session commands: the system draws no
 * other button in the slots next to play and pause (Android 13+).
 */
internal enum class NotificationAction(
    val id: String,
    val playerCommand: Int,
    val icon: Int,
    val slot: Int,
    val label: Int,
) {
    SEEK_BACK("dev.inaki.app.SEEK_BACK", Player.COMMAND_SEEK_BACK, CommandButton.ICON_SKIP_BACK_5, CommandButton.SLOT_BACK, R.string.chat_media_back),
    SEEK_FORWARD("dev.inaki.app.SEEK_FORWARD", Player.COMMAND_SEEK_FORWARD, CommandButton.ICON_SKIP_FORWARD_5, CommandButton.SLOT_FORWARD, R.string.chat_media_forward),
    PREVIOUS("dev.inaki.app.PREVIOUS", Player.COMMAND_SEEK_TO_PREVIOUS, CommandButton.ICON_PREVIOUS, CommandButton.SLOT_BACK_SECONDARY, R.string.chat_media_previous),
    NEXT("dev.inaki.app.NEXT", Player.COMMAND_SEEK_TO_NEXT, CommandButton.ICON_NEXT, CommandButton.SLOT_FORWARD_SECONDARY, R.string.chat_media_next),
}

private val MAIN_SLOTS = setOf(CommandButton.SLOT_BACK, CommandButton.SLOT_FORWARD)

internal fun notificationActionOf(id: String): NotificationAction? = NotificationAction.entries.firstOrNull { it.id == id }

internal val NOTIFICATION_SESSION_COMMANDS: SessionCommands = SessionCommands.Builder()
    .apply { NotificationAction.entries.forEach { add(SessionCommand(it.id, Bundle.EMPTY)) } }
    .build()

/** The buttons for [item]: the ones whose player command [notificationCommandsFor] allows. [text] reads a string. */
internal fun notificationButtonsFor(item: MediaItem?, hasNext: Boolean, text: (Int) -> String): List<CommandButton> {
    val commands = notificationCommandsFor(item, hasNext)
    return NotificationAction.entries.filter { commands.contains(it.playerCommand) }.map {
        CommandButton.Builder(it.icon)
            .setSessionCommand(SessionCommand(it.id, Bundle.EMPTY))
            .setDisplayName(text(it.label))
            // Media3 drops a secondary button that cannot go to the overflow.
            .setSlots(*if (it.slot in MAIN_SLOTS) intArrayOf(it.slot) else intArrayOf(it.slot, CommandButton.SLOT_OVERFLOW))
            .build()
    }
}

private const val EXTRA_SERVER_ID = "server_id"
private const val EXTRA_SESSION_ID = "session_id"
private const val EXTRA_CHAT_TITLE = "chat_title"
private const val EXTRA_SPEECH = "speech"
private const val EXTRA_CASCADE = "cascade"
private const val EXTRA_VOICE = "voice"
private const val EXTRA_MESSAGE_ID = "message_id"

/**
 * What the notification may do while [item] is the current one: in a cascade it also skips to the
 * previous audio, and to the next one when [hasNext] is queued (audio-cascade S5); otherwise it
 * has neither. Next follows the playlist, which is what the button acts on: once a
 * cascade ends early nothing more is queued, so it goes away with the last queued one (N2).
 */
internal fun notificationCommandsFor(item: MediaItem?, hasNext: Boolean): Player.Commands {
    if (item?.isCascade() != true) return NOTIFICATION_PLAYER_COMMANDS
    val commands = NOTIFICATION_PLAYER_COMMANDS.buildUpon().add(Player.COMMAND_SEEK_TO_PREVIOUS)
    if (hasNext) commands.add(Player.COMMAND_SEEK_TO_NEXT)
    return commands.build()
}

/**
 * Whether [item], having ended, is unloaded at once (and its notification with it). A cascade's
 * stays loaded: the app may still be downloading the next one, which it appends and plays, or it
 * unloads it when nothing comes (audio-cascade B1).
 */
internal fun unloadsWhenEnded(item: MediaItem?): Boolean = item?.isCascade() != true

private fun MediaItem.isCascade(): Boolean = mediaMetadata.extras?.getBoolean(EXTRA_CASCADE) == true

/** The item the service plays for [this]: its title is the file name, its text the session or agent. */
internal fun AudioTrack.toMediaItem(): MediaItem = MediaItem.Builder()
    .setMediaId(id)
    // The session keeps only what its callback resolves (see [resolvePlayable]), so the address
    // travels as request metadata.
    .setUri(Uri.fromFile(file))
    .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(Uri.fromFile(file)).build())
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(subtitle)
            .setExtras(
                Bundle().apply {
                    putString(EXTRA_SERVER_ID, chat.serverId)
                    putString(EXTRA_SESSION_ID, chat.sessionId)
                    chat.title?.let { putString(EXTRA_CHAT_TITLE, it) }
                    putBoolean(EXTRA_SPEECH, speech)
                    putBoolean(EXTRA_CASCADE, cascade)
                    putBoolean(EXTRA_VOICE, voice)
                    messageId?.let { putLong(EXTRA_MESSAGE_ID, it) }
                },
            )
            .build(),
    )
    .build()

/** How the system should treat the item's sound: speech for a voice note, music for any other audio. */
internal fun audioContentTypeOf(item: MediaItem): Int =
    if (item.mediaMetadata.extras?.getBoolean(EXTRA_SPEECH) == true) C.AUDIO_CONTENT_TYPE_SPEECH else C.AUDIO_CONTENT_TYPE_MUSIC

/** The chat a track belongs to, read back from its metadata; null for an item that carries none. */
internal fun MediaItem.chatTarget(): ChatTarget? {
    val extras = mediaMetadata.extras ?: return null
    val server = extras.getString(EXTRA_SERVER_ID) ?: return null
    val session = extras.getString(EXTRA_SESSION_ID) ?: return null
    return ChatTarget(server, session, extras.getString(EXTRA_CHAT_TITLE))
}

/** What the mini player says of the item, read back from its metadata; null for an item of no chat. */
internal fun MediaItem.trackInfo(): TrackInfo? {
    val chat = chatTarget() ?: return null
    val extras = mediaMetadata.extras
    return TrackInfo(
        title = mediaMetadata.title?.toString().orEmpty(),
        subtitle = mediaMetadata.artist?.toString(),
        chat = chat,
        voice = extras?.getBoolean(EXTRA_VOICE) == true,
        messageId = extras?.takeIf { it.containsKey(EXTRA_MESSAGE_ID) }?.getLong(EXTRA_MESSAGE_ID),
    )
}

/**
 * The item as the service can play it, or null if it is not a file inside [root], the media
 * cache: a controller can ask for any address, and the service must not read anything else.
 */
internal fun resolvePlayable(item: MediaItem, root: File): MediaItem? {
    val uri = item.requestMetadata.mediaUri ?: item.localConfiguration?.uri ?: return null
    if (uri.scheme != "file") return null
    val path = uri.path ?: return null
    val file = runCatching { File(path).canonicalFile }.getOrNull() ?: return null
    val base = runCatching { root.canonicalFile }.getOrNull() ?: return null
    if (!file.path.startsWith(base.path + File.separator) || !file.isFile) return null
    return item.buildUpon().setUri(Uri.fromFile(file)).build()
}
