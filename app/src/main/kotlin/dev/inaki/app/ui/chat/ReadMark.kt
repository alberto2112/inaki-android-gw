package dev.inaki.app.ui.chat

/**
 * The newest message the person had on screen in one chat (first-unread S1). Opening the chat again
 * while it has unread messages starts right after it. Lives only on this device.
 */
interface ReadMark {
    suspend fun read(): Long?

    /** Keeps [messageId] as the newest message read, in place of the one kept before. */
    suspend fun write(messageId: Long)
}
