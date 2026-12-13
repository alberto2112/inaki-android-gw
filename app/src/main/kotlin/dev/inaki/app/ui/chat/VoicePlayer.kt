package dev.inaki.app.ui.chat

import android.media.MediaPlayer
import java.io.File

/** Plays an audio file from the media cache (S5). */
interface VoicePlayer {
    /** Plays [audio] from the start, stopping whatever was playing. [onEnd] runs when it finishes or fails. */
    fun play(audio: File, onEnd: () -> Unit)

    fun stop()
}

class MediaVoicePlayer : VoicePlayer {
    private var player: MediaPlayer? = null

    override fun play(audio: File, onEnd: () -> Unit) {
        stop()
        val media = MediaPlayer()
        player = media
        val finish = {
            if (player === media) stop()
            onEnd()
        }
        media.setOnCompletionListener { finish() }
        media.setOnErrorListener { _, _, _ ->
            finish()
            true
        }
        media.setOnPreparedListener { it.start() }
        try {
            media.setDataSource(audio.path)
            media.prepareAsync()
        } catch (e: Exception) {
            finish()
        }
    }

    override fun stop() {
        player?.release()
        player = null
    }
}
