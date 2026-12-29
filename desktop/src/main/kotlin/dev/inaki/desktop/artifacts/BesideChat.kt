package dev.inaki.desktop.artifacts

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.awt.Cursor

/** How wide the person left the panel: the same for every session while the app is open. */
@Stable
internal class PanelWidth {
    private var asked by mutableStateOf<Dp?>(null)

    /** What it takes of [room], leaving enough for the chat; all of it when both do not fit. */
    fun within(room: Dp): Dp =
        if (room < CHAT_LEAST + PANEL_LEAST) room else (asked ?: (room * 0.5f)).coerceIn(PANEL_LEAST, room - CHAT_LEAST)

    fun drag(by: Dp, room: Dp) {
        asked = within(room) - by
    }
}

/**
 * The [chat] with [beside] at its right, and an edge between them to drag. In a narrow window it
 * goes over the chat, which stays as it is underneath.
 */
@Composable
internal fun BesideChat(width: PanelWidth, beside: (@Composable () -> Unit)?, chat: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val room = maxWidth
        val taken = width.within(room)
        val over = taken == room
        Box(Modifier.fillMaxHeight().width(if (beside == null || over) room else room - taken - EDGE)) { chat() }
        if (beside != null) {
            // The same place in the tree however wide it is: moved elsewhere, the page would start again.
            Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(taken)) { beside() }
            if (!over) {
                val density = LocalDensity.current
                val drag = rememberDraggableState { width.drag(with(density) { it.toDp() }, room) }
                Box(
                    Modifier.align(Alignment.CenterEnd).offset(x = -taken).width(EDGE).fillMaxHeight()
                        .pointerHoverIcon(PointerIcon(Cursor(Cursor.E_RESIZE_CURSOR)))
                        .draggable(drag, Orientation.Horizontal)
                        .testTag("panel edge"),
                    contentAlignment = Alignment.CenterEnd,
                ) { VerticalDivider() }
            }
        }
    }
}

private val CHAT_LEAST = 340.dp
private val PANEL_LEAST = 320.dp
private val EDGE = 10.dp
