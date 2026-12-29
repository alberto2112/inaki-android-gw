package dev.inaki.desktop.chat

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.snapshots.Snapshot

/**
 * Where the list goes when something new is said. While the person is at the end it goes down with
 * it, but never so far that something unread leaves by the top: a long answer is left at its
 * beginning. Once they scroll away it stays where they are, until they are back at the end.
 *
 * Plain fields, read when the content changes: nothing here recomposes.
 */
internal class Follower(private val list: LazyListState) {
    private var following = true

    /** The newest bubble already read. Null: everything. */
    private var floor: String? = null
    private var shown: List<ChatItem>? = null
    private var sent: String? = null
    private var waiting = 0

    /** Places the list for [items], before they are drawn. [margin] is the room left above what is new. */
    fun show(items: List<ChatItem>, margin: Int) {
        val before = shown
        if (before == items) return
        shown = items
        val said = items.filterIsInstance<ChatItem.Said>()
        val last = said.indexOfFirst { it.key.startsWith(SENT_HERE) }
        val lastKey = said.getOrNull(last)?.key
        val queued = items.count { it is ChatItem.Waiting }
        // One that was already there is the newest again when the one after it goes to the queue.
        val sentNow = before != null && lastKey != null && lastKey != sent && before.none { it.key == lastKey }
        val queuedNow = before != null && queued > waiting
        sent = lastKey ?: sent
        waiting = queued
        when {
            sentNow -> {
                following = true
                floor = said.getOrNull(last + 1)?.key
            }
            queuedNow -> {
                following = true
                floor = said.firstOrNull()?.key
            }
            before == null || before.none { it is ChatItem.Said } -> floor = said.firstOrNull()?.key
        }
        if (before == null) return
        // Not observed on purpose: it must not recompose at every step of a scroll.
        val layout = Snapshot.withoutReadObservation { list.layoutInfo }
        if (layout.viewportSize.height == 0) return
        if (following) {
            val at = floor?.let { items.indexOfKey(it) } ?: -1
            // Asked further than the end, the list stops at it: that is when everything new fits.
            if (at >= 0) list.requestScrollToItem(at, margin - layout.viewportEndOffset) else list.requestScrollToItem(0)
        } else {
            // The list keeps its place by its lowest row. If that one is gone, by the next that is still there.
            val visible = layout.visibleItemsInfo
            if (visible.isEmpty() || items.indexOfKey(visible.first().key) >= 0) return
            val kept = visible.firstOrNull { items.indexOfKey(it.key) >= 0 } ?: return
            list.requestScrollToItem(items.indexOfKey(kept.key), -kept.offset)
        }
    }

    /** The person began ([moving]) or ended moving the list. */
    fun moved(moving: Boolean) {
        following = !moving && !list.canScrollBackward
        if (following) floor = shown?.firstOrNull { it is ChatItem.Said }?.key
    }

    /** The list goes somewhere else on its own: it stays there. */
    fun hold() {
        following = false
    }

    private fun List<ChatItem>.indexOfKey(key: Any) = indexOfFirst { it.key == key }

    private companion object {
        /** How the keys of the messages sent from here begin. */
        const val SENT_HERE = "local-"
    }
}
