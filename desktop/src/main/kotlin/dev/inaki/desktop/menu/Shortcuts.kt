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

/**
 * The keys of [menu] where there is no menu bar to take them: Control in the place of Command, and Alt
 * alone in the place of Option and Command, as desktops keep Control and Alt with the arrows for
 * themselves. With the ones a window has there, which are not of the menu.
 */
internal class Shortcuts(menu: AppMenu, onClose: () -> Unit, onQuit: () -> Unit, onFullScreen: () -> Unit) {
    private val does: Map<Pressed, () -> Unit> = buildMap {
        for (line in listOf(menu.settings) + menu.file.lines + menu.rest.flatMap { it.lines }) {
            val keys = (line as? Line.Does)?.keys ?: continue
            put(keys.pressed()) { if (line.can()) line.go() }
        }
        put(Pressed(Key.W, control = true), onClose)
        put(Pressed(Key.Q, control = true), onQuit)
        put(Pressed(Key.F11), onFullScreen)
    }

    internal val all: Set<Pressed> get() = does.keys

    /** Does what [event] asks; whether it is one of these, also when it cannot be done now. */
    fun take(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown || event.isMetaPressed) return false
        return take(Pressed(event.key, event.isCtrlPressed, event.isShiftPressed, event.isAltPressed))
    }

    fun take(pressed: Pressed): Boolean {
        val go = does[pressed] ?: return false
        go()
        return true
    }

    private fun Keys.pressed() = Pressed(KEYS.getValue(key), control = !option, shift = shift, alt = option)

    private companion object {
        val KEYS = mapOf(
            "," to Key.Comma, "1" to Key.One, "2" to Key.Two, "3" to Key.Three,
            "f" to Key.F, "m" to Key.M, "n" to Key.N, "p" to Key.P, "r" to Key.R, "u" to Key.U,
            Keys.UP to Key.DirectionUp, Keys.DOWN to Key.DirectionDown, Keys.LEFT to Key.DirectionLeft, Keys.RIGHT to Key.DirectionRight,
        )
    }
}
