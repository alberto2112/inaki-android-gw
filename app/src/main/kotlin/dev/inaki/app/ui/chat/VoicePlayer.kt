package dev.inaki.app.ui.chat

import android.media.MediaDataSource
import android.media.MediaPlayer

/** Plays a voice note from memory: the audio is never written to disk in the clear (S8). */
interface VoicePlayer {
    /** Plays [audio] from the start, stopping whatever was playing. [onEnd] runs when it finishes or fails. */
    fun play(audio: ByteArray, onEnd: () -> Unit)

    fun stop()
}

class MediaVoicePlayer : VoicePlayer {
    private var player: MediaPlayer? = null

    override fun play(audio: ByteArray, onEnd: () -> Unit) {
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
            media.setDataSource(BytesSource(audio))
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

/** Media read from memory: what is played is never written to disk in the clear. */
internal class BytesSource(private val bytes: ByteArray) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= bytes.size) return -1
        val count = minOf(size, bytes.size - position.toInt())
        System.arraycopy(bytes, position.toInt(), buffer, offset, count)
        return count
    }

    override fun getSize(): Long = bytes.size.toLong()

    override fun close() = Unit
}
