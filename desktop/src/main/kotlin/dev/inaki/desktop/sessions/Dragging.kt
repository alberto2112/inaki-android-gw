package dev.inaki.desktop.sessions

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.inaki.app.ui.sessions.SessionRow
import dev.inaki.app.ui.sessions.SessionsUiState
import dev.inaki.app.ui.sessions.folderItem
import kotlin.math.roundToInt

/** How far the mouse goes before it is a drag: a click that shakes is still a click. */
private val StartsAt = 8.dp

/** How near the top or the bottom of the list a drag scrolls it. */
private val Edge = 40.dp

internal const val ConversationsKey = "conversations"
internal val SessionRow.itemKey get() = "$serverId/$sessionId"
internal fun folderKey(id: Long) = "folder/$id"

/** Where a dragged session would go: a folder, or none of them. */
internal data class Target(val folderId: Long?)

/** A session on its way to a folder, to another one, or out of the one it is in. */
internal class SessionDrag(private val list: LazyListState, private val state: () -> SessionsUiState) {
    var row by mutableStateOf<SessionRow?>(null)
        private set
    var pointer by mutableStateOf(Offset.Zero)

    /** Null where letting go changes nothing. */
    val target: Target? by derivedStateOf {
        val row = row ?: return@derivedStateOf null
        val current = state().book.folderOf(row.folderItem)?.id
        under(pointer)?.takeIf { it.folderId != current }
    }

    /** Whether the dragged session is in a folder, so that it can be taken out. */
    val filed: Boolean by derivedStateOf { row?.let { state().book.folderOf(it.folderItem) } != null }

    /** The session at [position], if it can be dragged. The inbox is in no folder, and with none there is nowhere to go. */
    fun rowAt(position: Offset): SessionRow? {
        val state = state()
        if (state.searching || state.folders.isEmpty()) return null
        val key = keyAt(position) ?: return null
        return (state.folders.flatMap { it.rows } + state.sections.persistent).firstOrNull { it.itemKey == key }
    }

    fun start(row: SessionRow) {
        this.row = row
    }

    fun end() {
        row = null
    }

    private fun keyAt(position: Offset): Any? {
        val layout = list.layoutInfo
        if (!inside(position)) return null
        val y = position.y + layout.viewportStartOffset
        return layout.visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size }?.key
    }

    private fun inside(position: Offset): Boolean {
        val size = list.layoutInfo.viewportSize
        return position.x >= 0 && position.x < size.width && position.y >= 0 && position.y < size.height
    }

    private fun under(position: Offset): Target? {
        if (!inside(position)) return null
        val state = state()
        val key = keyAt(position)
        if (key == null) {
            // The empty room under the last line is out of every folder.
            val last = list.layoutInfo.visibleItemsInfo.lastOrNull() ?: return null
            return Target(null).takeIf { position.y + list.layoutInfo.viewportStartOffset >= last.offset + last.size }
        }
        state.folders.firstOrNull { group -> key == folderKey(group.id) || group.rows.any { it.itemKey == key } }?.let { return Target(it.id) }
        return Target(null).takeIf { key == ConversationsKey || state.sections.persistent.any { it.itemKey == key } }
    }
}

@Composable
internal fun rememberSessionDrag(list: LazyListState, state: SessionsUiState): SessionDrag {
    val latest = rememberUpdatedState(state)
    return remember(list) { SessionDrag(list) { latest.value } }
}

/**
 * Drags the sessions of the list this is around. It is not on each session because the one being dragged
 * can scroll out of sight, and it is not the drag of Compose because with a mouse that one starts at once.
 */
@Composable
internal fun Modifier.dragsSessions(drag: SessionDrag, onDrop: (SessionRow, Target) -> Unit): Modifier {
    val drop by rememberUpdatedState(onDrop)
    return pointerInput(drag) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (!currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
            val row = drag.rowAt(down.position) ?: return@awaitEachGesture
            try {
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) {
                        drag.target?.let { drop(row, it) }
                        break
                    }
                    if (drag.row == null && (change.position - down.position).getDistance() < StartsAt.toPx()) continue
                    drag.pointer = change.position
                    if (drag.row == null) drag.start(row)
                    // Taken, so that letting go does not open the session too.
                    change.consume()
                }
            } finally {
                drag.end()
            }
        }
    }
}

/** Scrolls the list while the session is held near its top or its bottom. */
@Composable
internal fun DragScroll(drag: SessionDrag, list: LazyListState) {
    val edge = with(LocalDensity.current) { Edge.toPx() }
    val speed by remember(drag, list, edge) {
        derivedStateOf {
            val height = list.layoutInfo.viewportSize.height
            when {
                drag.row == null -> 0
                drag.pointer.y < edge -> -1
                drag.pointer.y > height - edge -> 1
                else -> 0
            }
        }
    }
    LaunchedEffect(speed) {
        if (speed == 0) return@LaunchedEffect
        var before = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            // Ten edges a second, whatever the screen refreshes at.
            val step = speed * edge * 10 * (now - before) / 1_000_000_000f
            before = now
            if (step != 0f && list.scrollBy(step) == 0f) break
        }
    }
}

/** The name of the session that is being dragged, beside the mouse. */
@Composable
internal fun Dragged(drag: SessionDrag) {
    val row = drag.row ?: return
    Surface(
        Modifier.offset { IntOffset(drag.pointer.x.roundToInt() + 12.dp.roundToPx(), drag.pointer.y.roundToInt() + 8.dp.roundToPx()) }.widthIn(max = 220.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.inverseSurface,
        shadowElevation = 6.dp,
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (drag.target?.folderId != null) Icon(FolderIcon, contentDescription = null, Modifier.size(16.dp))
            Text(row.name(inbox = false), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
