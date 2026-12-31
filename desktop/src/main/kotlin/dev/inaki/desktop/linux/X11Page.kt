package dev.inaki.desktop.linux

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.NativeLongByReference
import com.sun.jna.ptr.PointerByReference
import dev.inaki.desktop.artifacts.PageLayer

/**
 * On X11 Nucleus puts a page in a window of its own inside the one of the app, whose id is [window].
 * It gives it the keyboard with the first click, and does not take it back when the click is on the app.
 * To be used from a single thread.
 */
internal class X11Page(private val window: () -> Long?) : PageLayer {
    // Of its own: the one of GTK is not to be touched, and an error in this one ends nothing.
    private val display by lazy { runCatching { X11.INSTANCE.XOpenDisplay(null) }.getOrNull() }

    /** Not on Wayland, where the page is under what the app draws. */
    override val isOver get() = window() != null

    override fun takeKeyboard() {
        val app = window() ?: return
        val display = display ?: return
        val focused = NativeLongByReference()
        X11.INSTANCE.XGetInputFocus(display, focused, IntByReference())
        // Only from a window inside: the one of another app keeps it. So does the one nobody sees where GTK has
        // the keyboard of this one: taken from it, for an instant the app would believe it is not the one in use.
        if (focused.value.id !in inside(display, app) || !isDrawn(display, focused.value)) return
        X11.INSTANCE.XSetInputFocus(display, NativeLong(app, true), TO_PARENT, NativeLong(NOW))
        X11.INSTANCE.XSync(display, 0)
    }

    private fun inside(display: Pointer, window: Long): Set<Long> {
        val children = PointerByReference()
        val count = IntByReference()
        val asked = X11.INSTANCE.XQueryTree(display, NativeLong(window, true), NativeLongByReference(), NativeLongByReference(), children, count)
        val list = children.value
        if (asked == 0 || list == null) return emptySet()
        return try {
            (0 until count.value).mapTo(mutableSetOf()) { list.getNativeLong(it.toLong() * NativeLong.SIZE).id }
        } finally {
            X11.INSTANCE.XFree(list)
        }
    }

    private fun isDrawn(display: Pointer, window: NativeLong): Boolean {
        val depth = IntByReference()
        val rest = List(5) { IntByReference() }
        val told = X11.INSTANCE.XGetGeometry(display, window, NativeLongByReference(), rest[0], rest[1], rest[2], rest[3], rest[4], depth)
        return told != 0 && depth.value > 0
    }

    private val NativeLong.id get() = toLong() and 0xffff_ffffL

    @Suppress("FunctionName")
    private interface X11 : Library {
        fun XOpenDisplay(name: String?): Pointer?
        fun XGetInputFocus(display: Pointer, focused: NativeLongByReference, revertTo: IntByReference): Int
        fun XSetInputFocus(display: Pointer, window: NativeLong, revertTo: Int, time: NativeLong): Int
        fun XQueryTree(
            display: Pointer, window: NativeLong, root: NativeLongByReference, parent: NativeLongByReference,
            children: PointerByReference, count: IntByReference,
        ): Int
        fun XGetGeometry(
            display: Pointer, window: NativeLong, root: NativeLongByReference, x: IntByReference, y: IntByReference,
            width: IntByReference, height: IntByReference, border: IntByReference, depth: IntByReference,
        ): Int
        fun XFree(what: Pointer): Int
        fun XSync(display: Pointer, discard: Int): Int

        companion object {
            val INSTANCE: X11 by lazy { Native.load("libX11.so.6", X11::class.java) }
        }
    }

    private companion object {
        /** `RevertToParent`. */
        const val TO_PARENT = 2

        /** `CurrentTime`. */
        const val NOW = 0L
    }
}
