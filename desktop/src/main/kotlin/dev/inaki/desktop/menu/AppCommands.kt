package dev.inaki.desktop.menu

import dev.inaki.desktop.audio.Audio
import dev.inaki.desktop.audio.SKIP_MS
import dev.inaki.desktop.audio.skip
import dev.inaki.desktop.library.LibraryCommands
import dev.inaki.desktop.sessions.SessionCommands

/** What the menu of the app and its keys do. On the main thread. */
internal class AppCommands(
    val sessions: SessionCommands,
    val library: LibraryCommands,
    private val audio: Audio,
    private val canShowServers: () -> Boolean,
    val onServers: () -> Unit,
    private val canShowSettings: () -> Boolean,
    val onSettings: () -> Unit,
    /** Opens the instructions of a session. */
    val onInstructions: (Pair<String, String>) -> Unit,
) {
    val mayShowServers get() = canShowServers()
    val mayShowSettings get() = canShowSettings()

    /** In what is on screen: the files of the library, or the sessions. */
    fun search() = if (library.isOnScreen) library.searching = true else sessions.search()

    private val player get() = audio.player
    private val neighbours get() = audio.queue.neighbours.value

    val hasSound get() = player.current.value != null
    val isPlaying get() = player.current.value?.playing == true
    val hasPrevious get() = neighbours.previous
    val hasNext get() = neighbours.next

    fun playOrPause() = if (isPlaying) player.pause() else player.resume()
    fun previous() = audio.queue.previous()
    fun next() = audio.queue.next()
    fun stop() = player.stop()
    fun back() = player.skip(-SKIP_MS)
    fun forward() = player.skip(SKIP_MS)
}
