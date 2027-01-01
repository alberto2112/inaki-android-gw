package dev.inaki.app.ui.servers

import dev.inaki.core.api.Agent
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerStatus

/**
 * A server as the screens show it: [status] is null until the app has asked it, [version] until
 * the server announces one. With [listsDevices] the person can see and remove their devices there.
 */
data class ServerView(
    val server: Server,
    val agents: List<Agent>,
    val status: ServerStatus?,
    val version: String? = null,
    val listsDevices: Boolean = false,
)
