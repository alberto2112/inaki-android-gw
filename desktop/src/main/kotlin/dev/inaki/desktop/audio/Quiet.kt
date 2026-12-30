package dev.inaki.desktop.audio

import dev.inaki.app.playback.AudioPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Keeps [player] silent while the microphone listens, or the note would record it: what sounds is
 * paused, and so is what would start by itself. It goes on afterwards. On the main thread.
 */
class Quiet(private val player: AudioPlayer, private val scope: CoroutineScope) {
    private var keeping: Job? = null
    private var held: String? = null

    fun keep() {
        if (keeping != null) return
        keeping = scope.launch {
            player.current.collect { playback ->
                if (playback?.playing != true) return@collect
                held = playback.trackId
                player.pause()
            }
        }
    }

    /** The microphone is closed for now: the person may listen to something meanwhile. */
    fun loosen() {
        keeping?.cancel()
        keeping = null
    }

    /** The note is over: what it interrupted goes on, if it is still there. */
    fun end() {
        loosen()
        if (held != null && player.current.value?.trackId == held) player.resume()
        held = null
    }
}
