package dev.inaki.app.ui.agents

import dev.inaki.app.ui.chat.SlashCommands
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.core.devicetools.AgentKey

/** What the server says about an agent, and where it lives. */
data class AgentInfo(val name: String, val description: String?, val serverAlias: String)

/** What is known of [key]; null when its server does not list it, or is gone. */
fun List<ServerView>.agentInfo(key: AgentKey): AgentInfo? {
    val view = firstOrNull { it.server.id == key.serverId }
    return view?.agents?.firstOrNull { it.id == key.agentId }?.let { AgentInfo(it.name, it.description, view.server.alias) }
}

/** Whether this user is an operator of [serverId]: the role the server last told this device. */
fun List<ServerView>.isOperator(serverId: String): Boolean =
    firstOrNull { it.server.id == serverId }?.server?.pairing?.user?.role == SlashCommands.OPERATOR
