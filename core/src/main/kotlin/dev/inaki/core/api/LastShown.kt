package dev.inaki.core.api

/**
 * The newest message of [messages] (oldest first) a person would read: theirs or the agent's,
 * with words or a file; tool calls and their results are skipped.
 */
fun lastShown(messages: List<Message>): Message? = messages.lastOrNull { message ->
    (message.role == "user" || message.role == "assistant") &&
        message.toolCalls.isNullOrEmpty() &&
        (message.content.isNotBlank() || message.attachments.isNotEmpty())
}
