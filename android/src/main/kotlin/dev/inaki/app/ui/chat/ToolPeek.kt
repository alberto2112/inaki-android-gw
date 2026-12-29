package dev.inaki.app.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/**
 * What the person has open on the tool calls of a conversation: the groups, the calls shown under
 * their line and the full detail of one. It is kept for the whole conversation, not in each group:
 * when the turn ends its groups move from the live trail to the messages, and nothing may close then.
 */
@Stable
internal class ToolPeek(groups: Map<String, Boolean> = emptyMap(), calls: Map<String, Boolean> = emptyMap()) {
    private val groups = mutableStateMapOf<String, Boolean>().apply { putAll(groups) }
    private val calls = mutableStateMapOf<String, Boolean>().apply { putAll(calls) }

    /** The call whose detail is open. [seen] is it as last shown, for when it is not on screen any more. */
    class Detail(val group: String, val position: Int, var seen: ToolRun)

    var detail by mutableStateOf<Detail?>(null)
        private set

    /** Told when the person begins to look at a call, and when they are done with it. */
    var onLook: () -> Unit = {}
    var onDone: () -> Unit = {}

    /** What the person chose for the group; null while they did not. */
    fun isOpen(group: String): Boolean? = groups[group]

    fun setOpen(group: String, open: Boolean) {
        groups[group] = open
        if (open) onLook() else onDone()
    }

    fun isExpanded(group: String, position: Int): Boolean = calls["$group/$position"] == true

    fun toggle(group: String, position: Int) {
        val expanded = !isExpanded(group, position)
        calls["$group/$position"] = expanded
        // Looked at: it does not fold by itself any more.
        groups[group] = true
        if (expanded) onLook() else onDone()
    }

    fun showDetail(group: String, position: Int, tool: ToolRun) {
        groups[group] = true
        detail = Detail(group, position, tool)
        onLook()
    }

    fun closeDetail() {
        detail = null
        onDone()
    }

    companion object {
        val Saver = Saver<ToolPeek, List<Map<String, Boolean>>>(
            save = { listOf(HashMap(it.groups), HashMap(it.calls)) },
            restore = { ToolPeek(it[0], it[1]) },
        )
    }
}

@Composable
internal fun rememberToolPeek(): ToolPeek = rememberSaveable(saver = ToolPeek.Saver) { ToolPeek() }

/** The call as it is now among [bubbles]; as it was last seen when it is not there. */
internal fun ToolPeek.Detail.among(bubbles: List<ChatBubble>): ToolRun {
    val now = bubbles.firstOrNull { it.key == group }?.tools?.getOrNull(position)
    val same = now != null && now.name == seen.name && (seen.args == null || now.args == seen.args)
    return if (same) now else seen
}

/** The detail the person has open, if any, kept up to date with [bubbles]. */
@Composable
internal fun ToolPeekSheet(peek: ToolPeek, bubbles: () -> List<ChatBubble>) {
    val detail = peek.detail ?: return
    val tool = detail.among(bubbles())
    SideEffect { detail.seen = tool }
    ToolCallSheet(tool, onDismiss = peek::closeDetail)
}
