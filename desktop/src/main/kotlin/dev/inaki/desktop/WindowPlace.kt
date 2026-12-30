package dev.inaki.desktop

import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.width
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

/** Where the window was left and how large, kept in [file] for the next time the app opens. */
class WindowPlace(private val file: File) {
    /** Of the window as such: maximized or in full screen it goes back to this one. */
    private var bounds: DpRect? = null
    private var maximized = false

    /**
     * The window as it was left, as far as it fits in the [screens] there are now (what of each one a
     * window can use): one left on a screen that is gone opens where the system puts it.
     */
    fun restore(screens: List<DpRect>): WindowState {
        val kept = read()
        bounds = kept
        if (kept == null) return WindowState(size = SIZE)
        val screen = screens.firstOrNull { kept.holdsIts(it) }
        val room = screen ?: screens.firstOrNull() ?: return WindowState(size = SIZE)
        val size = DpSize(
            kept.width.coerceIn(min(SMALLEST.width, room.width), room.width),
            kept.height.coerceIn(min(SMALLEST.height, room.height), room.height),
        )
        return WindowState(
            placement = if (maximized) WindowPlacement.Maximized else WindowPlacement.Floating,
            position = if (screen != null) WindowPosition.Absolute(kept.left, kept.top) else WindowPosition.PlatformDefault,
            size = size,
        )
    }

    /** Keeps every change of [state] once it settles, until cancelled. The system may be in [fullScreen] before [state] says so. */
    suspend fun follow(state: WindowState, fullScreen: () -> Boolean = { false }) = snapshotFlow { Triple(state.placement, state.position, state.size) }.collectLatest {
        delay(SETTLES_MS)
        if (!fullScreen()) withContext(Dispatchers.IO) { keep(state) }
    }

    /** Keeps [state] now. One that cannot be written is not worth telling: the window opens as if it were new. */
    @Synchronized
    fun keep(state: WindowState) {
        val position = state.position
        when (state.placement) {
            // It is for a while: the app does not open in it.
            WindowPlacement.Fullscreen -> return
            WindowPlacement.Maximized -> maximized = true
            WindowPlacement.Floating -> {
                if (!position.isSpecified || !state.size.isSpecified) return
                maximized = false
                bounds = DpRect(position.x, position.y, position.x + state.size.width, position.y + state.size.height)
            }
        }
        val kept = bounds ?: return
        val written = Properties().apply {
            setProperty("x", "${kept.left.value}")
            setProperty("y", "${kept.top.value}")
            setProperty("width", "${kept.width.value}")
            setProperty("height", "${kept.height.value}")
            setProperty("maximized", "$maximized")
        }
        try {
            file.parentFile.mkdirs()
            val whole = file.resolveSibling("${file.name}.new")
            whole.outputStream().use { written.store(it, null) }
            Files.move(whole.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (_: IOException) {
        }
    }

    private fun read(): DpRect? {
        val kept = Properties()
        try {
            if (!file.exists()) return null
            file.inputStream().use(kept::load)
        } catch (_: IOException) {
            return null
        } catch (_: IllegalArgumentException) {
            return null
        }
        fun number(name: String) = kept.getProperty(name)?.toFloatOrNull()?.takeIf(Float::isFinite)?.dp
        maximized = kept.getProperty("maximized").toBoolean()
        val left = number("x") ?: return null
        val top = number("y") ?: return null
        return DpRect(left, top, left + (number("width") ?: return null), top + (number("height") ?: return null))
    }

    /** Whether enough of its title bar is on [screen] to take it from there. */
    private fun DpRect.holdsIts(screen: DpRect): Boolean {
        val seen = minOf(right, screen.right) - maxOf(left, screen.left)
        return seen >= GRIP && top >= screen.top - 1.dp && top + TITLE_BAR <= screen.bottom
    }

    private companion object {
        val SIZE = DpSize(1100.dp, 760.dp)
        val SMALLEST = DpSize(480.dp, 360.dp)
        val GRIP = 120.dp
        val TITLE_BAR = 40.dp

        /** A window being dragged or stretched changes many times a second. */
        const val SETTLES_MS = 500L
    }
}
