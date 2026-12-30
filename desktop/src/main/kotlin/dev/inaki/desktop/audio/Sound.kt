package dev.inaki.desktop.audio

import dev.inaki.app.playback.AudioProgress
import dev.nucleusframework.mediaplayer.audio.AudioPlayer
import dev.nucleusframework.mediaplayer.audio.AudioPlayerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

enum class SoundState {
    /** The file is being read; it plays as soon as it can. */
    OPENING,
    PLAYING,
    PAUSED,

    /** It reached its end, or it was closed. */
    ENDED,

    /** It cannot be played, or it broke halfway. */
    FAILED,
    ;

    /** Nothing comes after it. */
    val over get() = this == ENDED || this == FAILED
}

/** One audio file, which starts playing when it is opened. Once over it lets go of everything. */
interface Sound {
    val state: StateFlow<SoundState>

    fun progress(): AudioProgress

    fun play()

    fun pause()

    fun seekTo(positionMs: Long)

    fun close()
}

/** A sound played with the decoders of the system. */
class SystemSound(file: File) : Sound {
    private val player = AudioPlayer()
    private val now = MutableStateFlow(SoundState.OPENING)
    override val state: StateFlow<SoundState> = now

    /** What was asked, which the player follows in its own time: it holds from before the file opens. */
    private var paused = false

    init {
        player.play(file.path)
        // The player only tells its end and its failures through its state.
        CoroutineScope(Dispatchers.Default).launch {
            while (!look()) delay(TICK_MS)
        }
    }

    /** Brings [state] up to date; whether it is over. */
    @Synchronized
    private fun look(): Boolean {
        if (now.value.over) return true
        val length = player.durationMs
        when {
            player.error != null -> end(SoundState.FAILED)
            player.state == AudioPlayerState.BUFFERING || player.currentPosition() == null -> Unit
            // Also at its end: what was paused does not give way to the next one.
            paused -> now.value = SoundState.PAUSED
            player.isPlaying -> now.value = SoundState.PLAYING
            length > 0 && player.positionMs >= length -> end(SoundState.ENDED)
            else -> now.value = SoundState.PAUSED
        }
        return now.value.over
    }

    private fun end(how: SoundState) {
        now.value = how
        player.release()
    }

    override fun progress() = AudioProgress(player.positionMs, player.durationMs.takeIf { it > 0 })

    @Synchronized
    override fun play() {
        if (now.value.over) return
        paused = false
        player.play()
        if (now.value == SoundState.PAUSED) now.value = SoundState.PLAYING
    }

    @Synchronized
    override fun pause() {
        if (now.value.over) return
        paused = true
        player.pause()
        if (now.value == SoundState.PLAYING) now.value = SoundState.PAUSED
    }

    override fun seekTo(positionMs: Long) = player.seekTo(positionMs)

    @Synchronized
    override fun close() {
        if (!now.value.over) end(SoundState.ENDED)
    }

    private companion object {
        const val TICK_MS = 50L
    }
}
