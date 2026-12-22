package dev.inaki.app.playback

import androidx.media3.common.Player
import dev.inaki.app.data.media.MediaPin
import dev.inaki.core.api.FilesQuery
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/** The chat a playing track belongs to: what tapping its notification opens. */
data class ChatTarget(val serverId: String, val sessionId: String, val title: String?)

/**
 * The id of the track of a server's file: the chats and the library use the same one, so both show
 * what plays (audio-cascade S8), whoever started it.
 */
fun audioTrackId(serverId: String, sessionId: String, fileId: String) = "$serverId/$sessionId$FILE_MARK$fileId"

/** The file id of a track made by [audioTrackId]; null for any other id. */
fun fileIdOfTrack(trackId: String): String? = trackId.substringAfterLast(FILE_MARK, "").ifEmpty { null }

private const val FILE_MARK = "/file:"

/** What the notification says of a chat: its title, and the text under the file's name. */
data class TrackLabel(val title: String?, val subtitle: String?)

/**
 * Where a cascade takes the audios that follow the one played (audio-cascade S2, S3): a list
 * of [serverId], walked in the order of [query]. The cascade asks it for audio only, one past the last one queued.
 */
data class CascadeFrom(
    val serverId: String,
    /** The filters of the list and the order to play it in; paging fields are ignored. */
    val query: FilesQuery,
    /** By session id: how the notification names the chat of each audio. */
    val chats: Map<String, TrackLabel> = emptyMap(),
)

/**
 * One audio file to play. [id] is unique across servers and chats. [pin] keeps [file] in the media
 * cache: the player takes it over and closes it when the track is no longer the current one.
 */
class AudioTrack(
    val id: String,
    val file: File,
    /** The file's name (the notification's title). */
    val title: String,
    /** The session's title or the agent's name (the notification's text). */
    val subtitle: String?,
    val chat: ChatTarget,
    val pin: MediaPin,
    /** A voice note: the system handles it as speech (a call or a navigation prompt treats it differently from music). */
    val speech: Boolean = false,
    /** Part of a cascade: the notification offers previous and next (audio-cascade S5). */
    val cascade: Boolean = false,
    /** The message it came in, when known: where the mini player's name leads. */
    val messageId: Long? = null,
    /** The person sent it as a voice note: the mini player says so instead of its file name, however it is played. */
    val voice: Boolean = speech,
) {
    /** The same track, as part of a cascade. */
    fun inCascade() = AudioTrack(id, file, title, subtitle, chat, pin, speech, cascade = true, messageId, voice)
}

/** What the mini player says of a track, wherever it was started from. */
data class TrackInfo(
    val title: String,
    val subtitle: String?,
    val chat: ChatTarget,
    val voice: Boolean,
    val messageId: Long?,
)

/** What is loaded in the player: the track, and whether it is playing or paused. [info] is null when the track carries none. */
data class AudioPlayback(val trackId: String, val playing: Boolean, val info: TrackInfo? = null)

/** Where the loaded track is. [durationMs] is null until the player knows the track's length. */
data class AudioProgress(val positionMs: Long, val durationMs: Long?)

/**
 * The one audio player of the app (S7, S8): all audio of the persistent chats and the library goes
 * through it, so two sounds never compete. It plays in the background, with its own notification, and its state is
 * what the chats show.
 */
interface AudioPlayer {
    /** The track loaded now, or null when nothing is (never started, stopped, or it ended). */
    val current: StateFlow<AudioPlayback?>

    /**
     * Plays [track] from the start, replacing what was loaded. False when it cannot be played. The
     * player owns the track's pin once this returns; if it is cancelled first, the caller closes it.
     */
    suspend fun play(track: AudioTrack): Boolean

    /**
     * Plays [track] and, while the cascade switch is on, the audios that follow it in [after], one
     * after another (audio-cascade S2, S3). A player without cascades plays [track] alone.
     */
    suspend fun play(track: AudioTrack, after: CascadeFrom?): Boolean = play(track)

    /**
     * Queues [track] after the last one loaded, to start when the ones before it end. The player
     * owns its pin from then on, also when it refuses: false when nothing is loaded to follow.
     */
    suspend fun append(track: AudioTrack): Boolean {
        track.pin.close()
        return false
    }

    /**
     * A cascade walks the audios of [sessionId] of [serverId] oldest first: a new audio of that chat
     * joins it by itself (audio-cascade S2), so nobody else should queue it (audio-autoplay S4).
     */
    fun follows(serverId: String, sessionId: String): Boolean = false

    /** Continues a paused track. */
    fun resume()

    /** Pauses the playing track: it stays loaded, where it was. */
    fun pause()

    /** Moves the loaded track to [positionMs], playing or paused. */
    fun seekTo(positionMs: Long)

    /** Where the loaded track is now, or null when nothing is loaded. Read on the main thread. */
    fun progress(): AudioProgress?

    /** Stops and unloads, which also removes the notification. */
    fun stop()
}

/**
 * The state the chats show for what a player holds: null when nothing is loaded or the track has
 * ended; "playing" while it plays or is about to (buffering).
 */
fun audioPlaybackOf(mediaId: String?, playWhenReady: Boolean, playbackState: Int): AudioPlayback? = when {
    mediaId == null -> null
    playbackState == Player.STATE_ENDED -> null
    else -> AudioPlayback(mediaId, playing = playWhenReady)
}
