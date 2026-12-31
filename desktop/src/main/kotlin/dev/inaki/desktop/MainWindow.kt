package dev.inaki.desktop

import dev.inaki.desktop.mac.onMac
import dev.inaki.desktop.menu.AppCommands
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
 *
 * With [leavesFullScreenFirst] it is only hidden once [fullScreenLeft] says that it left it.
 */
class MainWindow(private val leavesFullScreenFirst: Boolean = onMac) {
    private var window: NucleusWindow? = null
    private val asked = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val seen = MutableStateFlow(false)
    private val session = MutableStateFlow<Pair<String, String>?>(null)
    private var closing = false
    private var front = false
    private var away = false

    /** Whether somebody may be reading it: it is the one in use, and nobody said they are [away]. */
    val inSight: StateFlow<Boolean> = seen.asStateFlow()

    /** The session (its server and its id) somebody asked for from outside, until [sessionShown]. */
    val wanted: StateFlow<Pair<String, String>?> = session.asStateFlow()

    /** What the system says of it now. On the main thread. */
    val isFullScreen: Boolean get() = window?.isFullscreen == true

    /** What the menu does on the screen it shows; null while the app opens. On the main thread. */
    internal var commands: AppCommands? = null

    /** Told on the main thread when it goes out of sight for being closed. */
    var onHide: () -> Unit = {}

    /** Does what [show] asks to [window], until cancelled. On the main thread. */
    suspend fun follow(window: NucleusWindow): Unit = coroutineScope {
        this@MainWindow.window = window
        launch { window.focusFlow.collect { look(front = it) } }
        asked.collect {
            closing = false
            window.show()
            window.setMinimized(false)
            window.toFront()
            window.requestFocus()
        }
    }

    /**
     * Closes it. In full screen it has to come back first: hidden there, macOS leaves an empty black
     * screen in its place. [fullScreenLeft] ends it, where something tells.
     */
    fun hide() {
        onHide()
        val window = window ?: return
        val fullScreen = window.isFullscreen
        if (fullScreen) window.setFullscreen(false)
        if (fullScreen && leavesFullScreenFirst) closing = true else window.hide()
    }

    /** Takes the whole screen, or gives it back. */
    fun switchFullScreen() {
        window?.let { it.setFullscreen(!it.isFullscreen) }
    }

    fun fullScreenLeft() {
        if (closing) window?.hide()
        closing = false
    }

    /** Brings it back from wherever it is, on [session] if there is one. From any thread. */
    fun show(session: Pair<String, String>? = null) {
        if (session != null) this.session.value = session
        asked.tryEmit(Unit)
    }

    fun sessionShown(session: Pair<String, String>) {
        this.session.compareAndSet(session, null)
    }

    /** Whoever was looking went away (the screen is off or locked, another app is in front), or is back. From any thread. */
    fun away(away: Boolean) = look(away = away)

    @Synchronized
    private fun look(front: Boolean? = null, away: Boolean? = null) {
        front?.let { this.front = it }
        away?.let { this.away = it }
        seen.value = this.front && !this.away
    }
}
