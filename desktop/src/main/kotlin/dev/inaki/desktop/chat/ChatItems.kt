package dev.inaki.desktop.chat

import dev.inaki.app.ui.chat.ChatBubble
import dev.inaki.app.ui.chat.ChatRole
import dev.inaki.app.ui.chat.ChatState
import dev.inaki.app.ui.chat.TimeMark
import dev.inaki.app.ui.chat.TurnActivity
import dev.inaki.app.ui.chat.timeMarks
import dev.inaki.core.outbox.QueuedMessage
import java.time.ZoneId

/** One row of the conversation. */
internal sealed interface ChatItem {
    val key: String

    data object Newer : ChatItem {
        override val key = "newer"
    }

    data object Older : ChatItem {
        override val key = "older"
    }

    /** Still on this computer, waiting to be sent. */
    data class Waiting(val message: QueuedMessage) : ChatItem {
        override val key = "queued-${message.id}"
    }

    /** The agent is on it. */
    data class Working(val turn: TurnActivity) : ChatItem {
        override val key = "turn"
    }

    /** What someone said, or a group of tool calls; [filling] while the agent is adding to it. */
    data class Said(val bubble: ChatBubble, val filling: Boolean = false) : ChatItem {
        override val key get() = bubble.key
    }

    /** Above the first message that was unread when the chat opened. */
    data class NewLine(val count: Int) : ChatItem {
        override val key = "new-messages"
    }

    data class Time(val mark: TimeMark, val of: String) : ChatItem {
        override val key = "mark-$of"
    }
}

/** The rows of the conversation, the newest first. */
internal fun ChatState.items(zone: ZoneId = ZoneId.systemDefault()): List<ChatItem> = buildList {
    if (newerCursor != null) add(ChatItem.Newer)
    queued.asReversed().forEach { add(ChatItem.Waiting(it)) }
    turn?.let { turn ->
        add(ChatItem.Working(turn))
        val filling = turn.items.lastOrNull { it.role != ChatRole.USER }?.takeIf { it.role == ChatRole.TOOLS }?.key
        turn.items.asReversed().forEach { add(ChatItem.Said(it, filling = it.key == filling)) }
    }
    val marks = timeMarks(messages, zone)
    messages.asReversed().forEach { bubble ->
        add(ChatItem.Said(bubble))
        if (bubble.key == newFromKey) add(ChatItem.NewLine(newCount()))
        marks[bubble.key]?.let { add(ChatItem.Time(it, bubble.key)) }
    }
    if (olderCursor != null) add(ChatItem.Older)
}
