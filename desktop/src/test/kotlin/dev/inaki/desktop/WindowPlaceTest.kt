package dev.inaki.desktop

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals

class WindowPlaceTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val file by lazy { folder.root.resolve("data/window.properties") }
    private val laptop = DpRect(0.dp, 30.dp, 1440.dp, 900.dp)
    private val beside = DpRect(1440.dp, 0.dp, 3360.dp, 1080.dp)

    private fun leave(state: WindowState) = WindowPlace(file).run {
        restore(listOf(laptop, beside))
        keep(state)
    }

    private fun open(vararg screens: DpRect = arrayOf(laptop, beside)) = WindowPlace(file).restore(screens.toList())

    private fun WindowState.told() = Triple(placement, position, size)

    private val usual = Triple(WindowPlacement.Floating, WindowPosition.PlatformDefault, DpSize(1100.dp, 760.dp))

    private fun floating(x: Int, y: Int, width: Int, height: Int) =
        WindowState(position = WindowPosition(x.dp, y.dp), size = DpSize(width.dp, height.dp))

    @Test
    fun `the first time it has its usual size, where the system puts it`() = assertEquals(usual, open().told())

    @Test
    fun `it opens as it was left, also on another screen`() {
        leave(floating(100, 60, 900, 700))
        assertEquals(floating(100, 60, 900, 700).told(), open().told())
        leave(floating(1600, 20, 1500, 1000))
        assertEquals(floating(1600, 20, 1500, 1000).told(), open().told())
    }

    @Test
    fun `left on a screen that is gone, it comes to the one there is and fits in it`() {
        leave(floating(1600, 20, 1500, 1000))
        assertEquals(Triple(WindowPlacement.Floating, WindowPosition.PlatformDefault, DpSize(1440.dp, 870.dp)), open(laptop).told())
    }

    @Test
    fun `with its title bar out of reach it goes where the system puts it`() {
        for (lost in listOf(floating(1400, 60, 900, 700), floating(-850, 60, 900, 700), floating(100, 880, 900, 700), floating(100, -200, 900, 700))) {
            leave(lost)
            assertEquals(Triple(WindowPlacement.Floating, WindowPosition.PlatformDefault, DpSize(900.dp, 700.dp)), open(laptop).told())
        }
    }

    @Test
    fun `maximized it opens so, and goes back to the size it had`() {
        leave(floating(100, 60, 900, 700))
        leave(WindowState(WindowPlacement.Maximized, position = WindowPosition(0.dp, 30.dp), size = DpSize(1440.dp, 870.dp)))
        assertEquals(Triple(WindowPlacement.Maximized, WindowPosition(100.dp, 60.dp), DpSize(900.dp, 700.dp)), open().told())
        leave(floating(100, 60, 900, 700))
        assertEquals(WindowPlacement.Floating, open().placement)
    }

    @Test
    fun `full screen is not kept`() {
        leave(floating(100, 60, 900, 700))
        leave(WindowState(WindowPlacement.Fullscreen, position = WindowPosition(0.dp, 0.dp), size = DpSize(1440.dp, 900.dp)))
        assertEquals(floating(100, 60, 900, 700).told(), open().told())
    }

    @Test
    fun `it is followed until it settles, but not into full screen`() = runBlocking {
        val place = WindowPlace(file)
        val state = place.restore(listOf(laptop))
        var full = false
        val following = launch { place.follow(state, fullScreen = { full }) }
        suspend fun change(change: () -> Unit) {
            change()
            Snapshot.sendApplyNotifications()
            delay(1_000)
        }
        change {
            state.position = WindowPosition(100.dp, 60.dp)
            state.size = DpSize(900.dp, 700.dp)
        }
        assertEquals(floating(100, 60, 900, 700).told(), open().told())
        // The system tells the size before the placement.
        change {
            full = true
            state.position = WindowPosition(0.dp, 0.dp)
            state.size = DpSize(1440.dp, 930.dp)
        }
        assertEquals(floating(100, 60, 900, 700).told(), open().told())
        following.cancel()
    }

    @Test
    fun `a file that says nothing sensible is as none`() {
        file.parentFile.mkdirs()
        for (broken in listOf("", "x=1\ny=2", "x=a\ny=2\nwidth=3\nheight=4", "x=NaN\ny=2\nwidth=3\nheight=4", "x=\\u00zz")) {
            file.writeText(broken)
            assertEquals(usual, open().told(), broken)
        }
        file.writeText("x=100\ny=60\nwidth=1\nheight=-5")
        assertEquals(DpSize(480.dp, 360.dp), open().size)
    }
}
