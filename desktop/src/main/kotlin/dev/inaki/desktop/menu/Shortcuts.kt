package dev.inaki.desktop.menu

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type

/** A key and what is held with it. */
internal data class Pressed(val key: Key, val control: Boolean = false, val shift: Boolean = false, val alt: Boolean = false)

internal fun KeyEvent.pressed() = Pressed(key, isCtrlPressed, isShiftPressed, isAltPressed)

/**
 * The keys of [menus] where the system has no menu bar to take them: Control in the place of Command,
 * and Alt alone in the place of Option and Command, as desktops keep Control and Alt with the arrows
 * for themselves. With the ones a window has there, which are not of the menu of a Mac.
 */
internal class Shortcuts(menus: List<Shown>) {
    private val does: Map<Pressed, Choice> =
        menus.flatMap { it.parts.flatten() }.mapNotNull { choice -> choice.keys?.let { it to choice } }.toMap()

    internal val all: Set<Pressed> get() = does.keys

    /** Does what [event] asks; whether it is one of these, also when it cannot be done now. */
    fun take(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown || event.isMetaPressed) return false
        return take(event.pressed())
    }

    fun take(pressed: Pressed): Boolean {
        val choice = does[pressed] ?: return false
        if (choice.can()) choice.go()
        return true
    }
}
