package dev.inaki.app.ui.chat

/** How far one of the person's messages got (message-queue S2). */
enum class MessageTick {
    /** Still on this device. */
    WAITING,

    /** The server has it. */
    RECEIVED,

    /** The agent has it. */
    READ,
}

/** The tick of a message; null for what the agent says. A server that never says when one is read ([tellsRead]) only has it. */
fun ChatBubble.tick(tellsRead: Boolean = true): MessageTick? = when {
    role != ChatRole.USER -> null
    delivery != null -> MessageTick.RECEIVED
    pending -> if (sent) MessageTick.RECEIVED else MessageTick.WAITING
    tellsRead -> MessageTick.READ
    else -> MessageTick.RECEIVED
}
