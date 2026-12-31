package dev.inaki.desktop.menu

import androidx.compose.ui.input.key.Key
import dev.inaki.desktop.resources.*
import org.jetbrains.compose.resources.getString

/** A line of the menus of the window. As in [Line.Does], its name and whether it [can] be done are asked when they are needed. */
internal class Choice(val name: () -> String, val keys: Pressed?, val can: () -> Boolean, val go: () -> Unit)

/** A menu of the window, in [parts] with something between them. */
internal class Shown(val name: String, val parts: List<List<Choice>>)

/**
 * What [menu] has, for a window that shows it itself: with the keys of [Shortcuts], and what the system
 * does on a Mac done here.
 */
internal suspend fun windowMenus(menu: AppMenu, onClose: () -> Unit, onQuit: () -> Unit, onFullScreen: () -> Unit): List<Shown> {
    val quit = getString(Res.string.menu_quit)
    val view = getString(Res.string.menu_view_window)

    fun choice(line: Line): Choice? = when (line) {
        is Line.Does -> Choice(line.name, line.keys?.pressed(), line.can, line.go)
        is Line.System -> when (line.order) {
            CLOSE -> Choice({ line.name }, Pressed(Key.W, control = true), { true }, onClose)
            FULL_SCREEN -> Choice({ line.name }, Pressed(Key.F11), { true }, onFullScreen)
            else -> null
        }
        Line.Apart -> null
    }

    fun parts(lines: List<Line>): List<List<Choice>> {
        val parts = mutableListOf(mutableListOf<Choice>())
        for (line in lines) if (line == Line.Apart) parts += mutableListOf<Choice>() else choice(line)?.let(parts.last()::add)
        return parts.filter { it.isNotEmpty() }
    }

    // It ends with closing the window: the settings go before, and quitting after, as on a Mac they are in the menu of the app.
    val file = parts(menu.file.lines)
    val ends = file.last() + Choice({ quit }, Pressed(Key.Q, control = true), { true }, onQuit)
    // The first of the rest is the one of what is on screen, which only a Mac calls as it does.
    return listOf(Shown(menu.file.name, file.dropLast(1) + listOf(listOfNotNull(choice(menu.settings)), ends))) + menu.rest.mapIndexed { i, it -> Shown(if (i == 0) view else it.name, parts(it.lines)) }
}

/** Control in the place of Command, and Alt alone in the place of Option and Command. */
private fun Keys.pressed() = Pressed(KEYS.getValue(key), control = !option, shift = shift, alt = option)

private val KEYS = mapOf(
    "," to Key.Comma, "1" to Key.One, "2" to Key.Two, "3" to Key.Three,
    "f" to Key.F, "m" to Key.M, "n" to Key.N, "p" to Key.P, "r" to Key.R, "u" to Key.U,
    Keys.UP to Key.DirectionUp, Keys.DOWN to Key.DirectionDown, Keys.LEFT to Key.DirectionLeft, Keys.RIGHT to Key.DirectionRight,
)

/** How it is written beside what it does. [shift] is the name that key has in the person's language. */
internal fun Pressed.label(shift: String): String =
    listOfNotNull("Ctrl".takeIf { control }, "Alt".takeIf { alt }, shift.takeIf { this.shift }, LABELS.getValue(key)).joinToString("+")

private val LABELS = KEYS.entries.associate { (name, key) -> key to name.uppercase() } + mapOf(
    Key.W to "W", Key.Q to "Q", Key.F11 to "F11",
    Key.DirectionUp to "↑", Key.DirectionDown to "↓", Key.DirectionLeft to "←", Key.DirectionRight to "→",
)
