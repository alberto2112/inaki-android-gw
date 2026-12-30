package dev.inaki.desktop.mac

import com.sun.jna.Callback
import com.sun.jna.Pointer
import com.sun.jna.platform.mac.CoreFoundation.CFStringRef
import dev.inaki.desktop.mac.ObjectiveC.selector

/** The app's icon on the Dock. Everything here is on the main thread. */
internal object Dock {
    private val app by lazy { checkNotNull(ObjectiveC.send(ObjectiveC.type("AppKit", "NSApplication"), "sharedApplication")) }

    /** Puts [count] on the icon, or nothing for none. It asks no permission. */
    fun badge(count: Int) {
        val tile = ObjectiveC.send(app, "dockTile") ?: return
        val label = if (count > 0) CFStringRef.createCFString(count.toString()) else null
        ObjectiveC.send(tile, "setBadgeLabel:", label?.pointer)
        label?.release()
    }

    /**
     * Calls [open] when the icon is clicked and no window is in sight. The windows here are not told:
     * the native side answers the system by itself. Once, with the app running.
     */
    fun onClick(open: () -> Unit) {
        val delegate = checkNotNull(ObjectiveC.send(app, "delegate")) { "The app has not started" }
        val type = ObjectiveC.function("object_getClass").invokePointer(arrayOf(delegate))
        val code = object : Reopen {
            override fun invoke(self: Pointer, selector: Pointer, app: Pointer?, visible: Byte): Byte {
                if (visible == NO) open()
                // The system takes care of the ones in the Dock.
                return YES
            }
        }
        // It replaces the one there is, or adds it.
        ObjectiveC.function("class_replaceMethod")
            .invokePointer(arrayOf(type, selector("applicationShouldHandleReopen:hasVisibleWindows:"), ObjectiveC.pointerTo(code), "c@:@c"))
    }

    private interface Reopen : Callback {
        fun invoke(self: Pointer, selector: Pointer, app: Pointer?, visible: Byte): Byte
    }

    private const val NO: Byte = 0
    private const val YES: Byte = 1
}
