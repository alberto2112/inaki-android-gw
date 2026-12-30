package dev.inaki.desktop

import dev.nucleusframework.application.NucleusWindow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The window, for who needs it from outside. Closed, it is only out of sight: the app goes on behind
 * it, and everything is where it was when it comes back.
 */
class MainWindow {
    private var window: NucleusWindow? = null
    private val asked = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val seen = MutableStateFlow(false)
    private val session = MutableStateFlow<Pair<String, String>?>(null)
    private var front = false
    private var away = false

    /** Whether somebody may be reading it: it is the one in use, and the screen is neither off nor locked. */
    val inSight: StateFlow<Boolean> = seen.asStateFlow()

    /** The session (its server and its id) somebody asked for from outside, until [sessionShown]. */
    val wanted: StateFlow<Pair<String, String>?> = session.asStateFlow()

    /** Told on the main thread when it goes out of sight for being closed. */
    var onHide: () -> Unit = {}

    /** Does what [show] asks to [window], until cancelled. On the main thread. */
    suspend fun follow(window: NucleusWindow): Unit = coroutineScope {
        this@MainWindow.window = window
        launch { window.focusFlow.collect { look(front = it) } }
        asked.collect {
            window.show()
            window.setMinimized(false)
            window.toFront()
            window.requestFocus()
        }
    }

    fun hide() {
        onHide()
        window?.hide()
    }

    /** Brings it back from wherever it is, on [session] if there is one. From any thread. */
    fun show(session: Pair<String, String>? = null) {
        if (session != null) this.session.value = session
        asked.tryEmit(Unit)
    }

    fun sessionShown(session: Pair<String, String>) {
        this.session.compareAndSet(session, null)
    }

    /** The screen went off or was locked, or somebody is back. From any thread. */
    fun away(away: Boolean) = look(away = away)

    @Synchronized
    private fun look(front: Boolean = this.front, away: Boolean = this.away) {
        this.front = front
        this.away = away
        seen.value = front && !away
    }
}
