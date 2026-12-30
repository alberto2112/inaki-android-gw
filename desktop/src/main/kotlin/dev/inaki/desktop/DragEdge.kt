package dev.inaki.desktop

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.awt.Cursor

/** What is taken with the mouse to share the room between its two sides. */
@Composable
internal fun DragEdge(onDrag: (Dp) -> Unit, modifier: Modifier = Modifier, onDone: () -> Unit = {}, line: @Composable BoxScope.() -> Unit = {}) {
    val density = LocalDensity.current
    val drag = rememberDraggableState { onDrag(with(density) { it.toDp() }) }
    Box(
        modifier.width(EDGE).fillMaxHeight()
            .pointerHoverIcon(PointerIcon(Cursor(Cursor.E_RESIZE_CURSOR)))
            .draggable(drag, Orientation.Horizontal, onDragStopped = { onDone() }),
        contentAlignment = Alignment.CenterEnd,
        content = line,
    )
}

internal val EDGE = 10.dp
