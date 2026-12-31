package dev.inaki.desktop.menu

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import dev.inaki.desktop.resources.Res
import dev.inaki.desktop.resources.menu_key_shift
import org.jetbrains.compose.resources.stringResource

/**
 * Which of [menus] is open, and where in it one is. The focus stays in what was being written, so the
 * window has to give its keys to [take] before anybody else.
 */
internal class OpenMenu(val menus: List<Shown>) {
    var at: Int? by mutableStateOf(null)
        private set
    var marked: Choice? by mutableStateOf(null)
        private set

    /** The pointer is on the name of one, which knows by itself what a click there does. */
    var isOverNames = false

    /** The open one was opened by going over its name, so the click that follows is not to close it. */
    private var passed = false

    private fun open(menu: Int?) {
        at = menu
        marked = null
        passed = false
    }

    fun close() = open(null)

    fun click(menu: Int) = open(if (at == menu && !passed) null else menu)

    /** The pointer goes over the name of [menu]: with one open, it is this one now. */
    fun over(menu: Int) {
        if (at == null || at == menu) return
        open(menu)
        passed = true
    }

    fun mark(choice: Choice?) {
        marked = choice
    }

    fun choose(choice: Choice) {
        close()
        if (choice.can()) choice.go()
    }

    /** With a menu open nothing is written behind it. */
    fun take(event: KeyEvent): Boolean {
        val writes = !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed
        return if (event.type == KeyEventType.KeyDown) take(event.pressed()) else at != null && writes
    }

    /** Whether it was for the menus. */
    fun take(pressed: Pressed): Boolean {
        if (pressed == Pressed(Key.F10)) {
            if (at == null) open(0) else close()
            return true
        }
        val menu = at ?: return false
        if (pressed.control || pressed.alt) {
            close()
            return false
        }
        when (pressed.key) {
            Key.Escape -> close()
            Key.DirectionLeft -> open((menu - 1).mod(menus.size))
            Key.DirectionRight -> open((menu + 1).mod(menus.size))
            Key.DirectionDown -> step(menu, 1)
            Key.DirectionUp -> step(menu, -1)
            Key.Enter, Key.NumPadEnter, Key.Spacebar -> marked?.let(::choose)
        }
        return true
    }

    private fun step(menu: Int, by: Int) {
        val choices = menus[menu].parts.flatten().filter { it.can() }
        if (choices.isEmpty()) return
        val from = choices.indexOf(marked)
        marked = choices[if (from < 0 && by < 0) choices.lastIndex else (from + by).mod(choices.size)]
    }
}

/** The names of the menus in a line, each with its own under it. [takes] is how a click is taken where they are. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun WindowMenu(open: OpenMenu, modifier: Modifier = Modifier, takes: Modifier.(() -> Unit) -> Modifier = { clickable(onClick = it) }) {
    Row(
        modifier
            .onPointerEvent(PointerEventType.Enter) { open.isOverNames = true }
            .onPointerEvent(PointerEventType.Exit) { open.isOverNames = false },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        open.menus.forEachIndexed { i, menu ->
            var isOver by remember { mutableStateOf(false) }
            Box(
                Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (isOver || open.at == i) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f) else Color.Transparent)
                    .onPointerEvent(PointerEventType.Enter) {
                        isOver = true
                        open.over(i)
                    }
                    .onPointerEvent(PointerEventType.Exit) { isOver = false }
                    .takes { open.click(i) }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Text(menu.name, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                DropdownMenu(
                    open.at == i,
                    onDismissRequest = { if (!open.isOverNames) open.close() },
                    // With the focus it would keep the pointer from the names beside, and the keys from the window.
                    properties = PopupProperties(focusable = false),
                ) {
                    menu.parts.forEachIndexed { part, choices ->
                        if (part > 0) HorizontalDivider(Modifier.padding(vertical = 4.dp))
                        choices.forEach { ChoiceLine(it, open) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ChoiceLine(choice: Choice, open: OpenMenu) {
    val can = choice.can()
    val color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (can) 1f else 0.38f)
    Row(
        Modifier
            .widthIn(min = 220.dp)
            .fillMaxWidth()
            .height(32.dp)
            .background(if (open.marked === choice) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f) else Color.Transparent)
            .onPointerEvent(PointerEventType.Enter) { open.mark(choice.takeIf { can }) }
            .clickable(enabled = can) { open.choose(choice) }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(choice.name(), color = color, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        Spacer(Modifier.width(32.dp).weight(1f))
        choice.keys?.let { Text(it.label(stringResource(Res.string.menu_key_shift)), color = color.copy(alpha = color.alpha * 0.7f), style = MaterialTheme.typography.bodySmall, maxLines = 1) }
    }
}
