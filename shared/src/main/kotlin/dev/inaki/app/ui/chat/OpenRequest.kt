package dev.inaki.app.ui.chat

import java.io.File

/**
 * A cached file the chat screen is asked to open in the system's app (S9), or to [share] through
 * the system's share sheet. [pin] keeps it in the cache until the other app was started (the chat
 * closes it then).
 */
data class OpenRequest(
    val file: File,
    val name: String,
    val mime: String,
    val pin: AutoCloseable = AutoCloseable {},
    val share: Boolean = false,
)
