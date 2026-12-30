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

    fun keep() = watch { playing ->
        held = playing
        player.pause()
    }

    /** The microphone is closed for now: the person may listen to something meanwhile, and then what sounds is up to them. */
    fun loosen() {
        if (keeping != null) watch { held = null }
    }

    private fun watch(sounds: (String) -> Unit) {
        keeping?.cancel()
        keeping = scope.launch { player.current.collect { if (it?.playing == true) sounds(it.trackId) } }
    }

    /** The note is over: what it interrupted goes on, if it is still there. */
    fun end() {
        keeping?.cancel()
        keeping = null
        if (held != null && player.current.value?.trackId == held) player.resume()
        held = null
    }
}
