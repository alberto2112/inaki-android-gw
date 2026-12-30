package dev.inaki.desktop.audio

import dev.inaki.app.data.audio.AudioSettingsStore
import dev.inaki.app.playback.AudioPlayer
import dev.inaki.app.playback.AutoPlayStore

/** What sounds in the app, and what starts by itself. */
class Audio(
    /** The one player: whatever is played goes through it. */
    val player: AudioPlayer,
    /** The queue under [player], to go to the audio before and to the next one. */
    val queue: QueuePlayer,
    val settings: AudioSettingsStore,
    /** The conversations whose audio replies play when they arrive. */
    val listening: AutoPlayStore,
    /** Silence for the microphone. */
    val quiet: Quiet,
)
