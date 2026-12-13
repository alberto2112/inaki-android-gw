package dev.inaki.app.playback

import androidx.media3.common.Player
import dev.inaki.app.data.media.MediaPin
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/** The chat a playing track belongs to: what tapping its notification opens. */
data class ChatTarget(val serverId: String, val sessionId: String, val title: String?)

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
)

/** What is loaded in the player: the track, and whether it is playing or paused. */
data class AudioPlayback(val trackId: String, val playing: Boolean)

/** Where the loaded track is. [durationMs] is null until the player knows the track's length. */
data class AudioProgress(val positionMs: Long, val durationMs: Long?)

/**
 * The one audio player of the app (S7, S8): all audio of the persistent chats goes through it, so
 * two sounds never compete. It plays in the background, with its own notification, and its state is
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
