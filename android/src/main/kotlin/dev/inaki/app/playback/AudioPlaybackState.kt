package dev.inaki.app.playback

import androidx.media3.common.Player

/**
 * The state the chats show for what a player holds: null when nothing is loaded or the track has
 * ended; "playing" while it plays or is about to (buffering).
 */
fun audioPlaybackOf(mediaId: String?, playWhenReady: Boolean, playbackState: Int): AudioPlayback? = when {
    mediaId == null -> null
    playbackState == Player.STATE_ENDED -> null
    else -> AudioPlayback(mediaId, playing = playWhenReady)
}
