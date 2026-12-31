package dev.inaki.desktop.linux

import com.sun.jna.Memory
import com.sun.jna.NativeLibrary
import com.sun.jna.NativeLong
import com.sun.jna.platform.unix.X11
import com.sun.jna.ptr.IntByReference
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** Only where there is an X11 screen. */
class X11PageTest {
    private lateinit var x: X11
    private lateinit var display: X11.Display

    @Before
    fun connect() {
        assumeTrue(onLinux && System.getenv("DISPLAY") != null)
        x = X11.INSTANCE
        display = x.XOpenDisplay(null)
    }

    @After
    fun close() {
        if (::display.isInitialized) x.XCloseDisplay(display)
    }

    private fun window(inside: X11.Window = x.XDefaultRootWindow(display)): X11.Window =
        x.XCreateSimpleWindow(display, inside, 0, 0, 50, 50, 0, 0, 0).also {
            // Shown at once and with the keyboard where the test puts it, whatever the desktop does.
            call("XChangeWindowAttributes", display, it, NativeLong(X11.CWOverrideRedirect.toLong()), itsOwnMaster)
            x.XMapWindow(display, it)
            x.XSync(display, false)
        }

    /** An `XSetWindowAttributes` with `override_redirect`: the one of JNA writes a truth X11 does not take. */
    private val itsOwnMaster by lazy { Memory(112).apply { clear(); setInt(88, 1) } }

    private fun focus(on: X11.Window) {
        call("XSetInputFocus", display, on, X11.RevertToParent, NativeLong(0))
        x.XSync(display, false)
    }

    private fun focused(): X11.Window = X11.WindowByReference().also { call("XGetInputFocus", display, it, IntByReference()) }.value

    /** What JNA does not bring. */
    private fun call(name: String, vararg with: Any?) = NativeLibrary.getInstance("libX11.so.6").getFunction(name).invokeInt(with)

    @Test
    fun `the app takes the keyboard from the page inside it`() {
        val app = window()
        val page = window(inside = app)
        focus(page)
        X11Page { app.toLong() }.takeKeyboard()
        assertEquals(app, focused())
    }

    @Test
    fun `it stays where GTK keeps it for the app, a window nobody sees`() {
        val app = window()
        val kept = X11.Window(call("XCreateWindow", display, app, -1, -1, 1, 1, 0, 0, X11.InputOnly, null, NativeLong(0), null).toLong())
        x.XMapWindow(display, kept)
        focus(kept)
        X11Page { app.toLong() }.takeKeyboard()
        assertEquals(kept, focused())
    }

    @Test
    fun `it does not take it from another app`() {
        val app = window()
        val other = window()
        focus(other)
        X11Page { app.toLong() }.takeKeyboard()
        assertEquals(other, focused())
    }

    @Test
    fun `without a window of X11 there is nothing over the app`() {
        val page = X11Page { null }
        assertFalse(page.isOver)
        page.takeKeyboard()
    }
}
