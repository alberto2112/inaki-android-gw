package dev.inaki.desktop.mac

import com.sun.jna.Callback
import com.sun.jna.Pointer
import com.sun.jna.platform.mac.CoreFoundation.CFStringRef
import dev.inaki.desktop.mac.ObjectiveC.selector
import dev.inaki.desktop.menu.AppMenu
import dev.inaki.desktop.menu.Keys
import dev.inaki.desktop.menu.Line
import dev.inaki.desktop.menu.Menu

/**
 * The menus of the app on the bar of the Mac, beside the two the window library puts there. They are
 * made once: macOS asks for the name of each line and whether it can be used when it needs them.
 */
internal object MenuBar {
    private val app get() = checkNotNull(ObjectiveC.send(ObjectiveC.type("AppKit", "NSApplication"), "sharedApplication"))

    /** What the app does, by the number its line has. */
    private val doable = mutableListOf<Line.Does>()

    // The system calls these two for as long as the app runs, so they are never to be collected.
    private val chosen = object : Chosen {
        override fun invoke(self: Pointer, selector: Pointer, item: Pointer) {
            // It may have changed since it was asked: a key does not wait for a menu to open.
            line(item)?.let { if (it.can()) it.go() }
        }
    }

    private val validate = object : Validate {
        override fun invoke(self: Pointer, selector: Pointer, item: Pointer): Byte {
            val line = line(item) ?: return NO
            val name = line.name()
            val shown = ObjectiveC.send(item, "title")?.let { CFStringRef(it).stringValue() }
            if (name != shown) name(item, name)
            return if (line.can()) YES else NO
        }
    }

    /** Once, on the main thread, with the window made. */
    fun install(menu: AppMenu) {
        // One window: nothing to show in tabs, which macOS would offer in the View menu.
        ObjectiveC.send(ObjectiveC.type("AppKit", "NSWindow"), "setAllowsAutomaticWindowTabbing:", NO)
        val bar = checkNotNull(ObjectiveC.send(app, "mainMenu")) { "The window library made no menu" }
        val target = target()
        completeOwn(bar, menu, target)
        add(bar, made(menu.file, target), FILE_AT)
        menu.rest.forEach { add(bar, made(it, target)) }
        val window = made(menu.window, target)
        add(bar, window)
        ObjectiveC.send(app, "setWindowsMenu:", window)
    }

    /** The menu with the name of the app: what it is about and its settings go first, and the others are hidden after it is. */
    private fun completeOwn(bar: Pointer, menu: AppMenu, target: Pointer) {
        val own = ObjectiveC.send(bar, "itemAtIndex:", 0L)?.let { ObjectiveC.send(it, "submenu") } ?: return
        val hide = ObjectiveC.function(SEND).invokeLong(ObjectiveC.message(own, "indexOfItemWithTarget:andAction:", null, selector("hide:")))
        if (hide >= 0) ObjectiveC.send(own, "insertItem:atIndex:", made(menu.hideOthers, target), hide + 1)
        listOf(menu.about, Line.Apart, menu.settings, Line.Apart).forEachIndexed { i, line ->
            ObjectiveC.send(own, "insertItem:atIndex:", made(line, target), i.toLong())
        }
    }

    private fun add(bar: Pointer, menu: Pointer, at: Long = ObjectiveC.function(SEND).invokeLong(ObjectiveC.message(bar, "numberOfItems"))) {
        val item = made("NSMenuItem")
        ObjectiveC.send(item, "setSubmenu:", menu)
        ObjectiveC.send(bar, "insertItem:atIndex:", item, at)
    }

    /** It asks by itself whether each line can be used, to whoever would do it. */
    private fun made(menu: Menu, target: Pointer): Pointer {
        val made = made("NSMenu")
        name(made, menu.name)
        menu.lines.forEach { ObjectiveC.send(made, "addItem:", made(it, target)) }
        return made
    }

    private fun made(line: Line, target: Pointer): Pointer = when (line) {
        Line.Apart -> checkNotNull(ObjectiveC.send(ObjectiveC.type("AppKit", "NSMenuItem"), "separatorItem"))
        is Line.Does -> made("NSMenuItem").also {
            doable += line
            name(it, line.name())
            keys(it, line.keys)
            ObjectiveC.send(it, "setTag:", doable.lastIndex.toLong())
            ObjectiveC.send(it, "setTarget:", target)
            ObjectiveC.send(it, "setAction:", selector(CHOSEN))
        }
        is Line.System -> made("NSMenuItem").also {
            name(it, line.name)
            keys(it, line.keys)
            ObjectiveC.send(it, "setAction:", selector(line.order))
        }
    }

    private fun made(type: String): Pointer = checkNotNull(ObjectiveC.send(ObjectiveC.type("AppKit", type), "new"))

    private fun name(what: Pointer, name: String) = withText(name) { ObjectiveC.send(what, "setTitle:", it) }

    private fun keys(item: Pointer, keys: Keys?) {
        if (keys == null) return
        withText(keys.key) { ObjectiveC.send(item, "setKeyEquivalent:", it) }
        val with = COMMAND or (if (keys.shift) SHIFT else 0) or (if (keys.option) OPTION else 0) or (if (keys.control) CONTROL else 0)
        ObjectiveC.send(item, "setKeyEquivalentModifierMask:", with)
    }

    private fun withText(text: String, use: (Pointer) -> Unit) {
        val string = CFStringRef.createCFString(text)
        use(string.pointer)
        string.release()
    }

    /** What the lines of the app call when chosen, and before, to know whether they can be. */
    private fun target(): Pointer {
        val type = checkNotNull(
            ObjectiveC.function("objc_allocateClassPair").invokePointer(arrayOf(ObjectiveC.type("Foundation", "NSObject"), "InakiMenu", 0L)),
        ) { "The menu is there already" }
        ObjectiveC.function("class_addMethod").invokeInt(arrayOf(type, selector(CHOSEN), ObjectiveC.pointerTo(chosen), "v@:@"))
        ObjectiveC.function("class_addMethod").invokeInt(arrayOf(type, selector("validateMenuItem:"), ObjectiveC.pointerTo(validate), "c@:@"))
        ObjectiveC.function("objc_registerClassPair").invokeVoid(arrayOf(type))
        // Never released: a menu does not keep it.
        return checkNotNull(ObjectiveC.send(type, "new"))
    }

    private fun line(item: Pointer) = doable.getOrNull(ObjectiveC.function(SEND).invokeLong(ObjectiveC.message(item, "tag")).toInt())

    private interface Chosen : Callback {
        fun invoke(self: Pointer, selector: Pointer, item: Pointer)
    }

    private interface Validate : Callback {
        fun invoke(self: Pointer, selector: Pointer, item: Pointer): Byte
    }

    private const val SEND = "objc_msgSend"
    private const val CHOSEN = "chosen:"

    /** After the menu of the app. */
    private const val FILE_AT = 1L

    /** `NSEventModifierFlags`. */
    private const val SHIFT = 1L shl 17
    private const val CONTROL = 1L shl 18
    private const val OPTION = 1L shl 19
    private const val COMMAND = 1L shl 20

    private const val NO: Byte = 0
    private const val YES: Byte = 1
}
