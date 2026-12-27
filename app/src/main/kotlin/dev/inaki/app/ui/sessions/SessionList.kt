package dev.inaki.app.ui.sessions

import dev.inaki.app.notifications.AttachmentKind
import dev.inaki.app.notifications.messagePreview
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.core.api.Agent
import dev.inaki.core.api.Message
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.ephemeral.Ephemeral
import dev.inaki.core.servers.CachedSession
import dev.inaki.core.servers.ServerStatus
import java.time.OffsetDateTime
import java.util.Locale
import dev.inaki.core.devicetools.ListenedSession

enum class SessionFilter { ALL, PERSISTENT, EPHEMERAL }

/** The two tabs of the list when servers are not in tabs (chat-list-cards S3). */
enum class SessionKind { PERSISTENT, EPHEMERAL }

enum class OverallStatus { CONNECTED, CHECKING, OFFLINE, ATTENTION, UNPAIRED }

data class SessionRow(
    val serverId: String,
    val sessionId: String,
    val title: String?,
    val agentName: String,
    val serverAlias: String?,
    val updatedAt: String,
    /** Unread messages the server confirmed: the badge. */
    val unread: Int,
    val working: Boolean,
    /** A read state asked for and not confirmed by the server yet (sending, or waiting for network). */
    val wanted: Boolean? = null,
    /** The request is on its way right now: another swipe waits for it. */
    val sending: Boolean = false,
    /** The newest message a person would read, when the list shows it (chat-list-cards S7). */
    val lastMessage: Message? = null,
    /** The session's agent, whose avatar the row shows (per-agent-device-tools S13). */
    val agentId: String = "",
    /** Its SMS subscription, over or not (listen-sms S8, S9). */
    val sms: ListenedSession? = null,
) {
    /** What the person asked for, shown at once as a bold title; the server's word otherwise. */
    val shownUnread: Boolean get() = wanted ?: (unread > 0)

    /** A spinner instead of the badge until the server confirms. */
    val confirming: Boolean get() = wanted != null
}

/** An ephemeral of this device (S9). */
data class EphemeralRow(
    val serverId: String,
    val ephId: String,
    val title: String?,
    val agentName: String,
    val serverAlias: String?,
    val updatedAt: Long,
    /** The newest message a person would read, when the list shows it (chat-list-cards S7). */
    val lastMessage: Message? = null,
    /** The ephemeral's agent, whose avatar the row shows (per-agent-device-tools S13). */
    val agentId: String = "",
)

/** One tab of the sessions screen when servers are shown in tabs (server-tabs S2). */
data class ServerTab(
    val serverId: String,
    val alias: String,
    val status: ServerStatus?,
    /** Some session of this server is shown unread. */
    val unread: Boolean,
    /** Unread messages of this server, as the server confirmed them (chat-list-cards S5). */
    val count: Int = 0,
)

/** One tab of the sessions screen when sessions are grouped by agent. */
data class AgentTab(
    val key: AgentKey,
    val name: String,
    /** The server alias, when another agent on another server has the same name. */
    val serverAlias: String?,
    /** The agent's server status: the agent answers when its server does. */
    val status: ServerStatus?,
    /** Some session of this agent is shown unread. */
    val unread: Boolean,
    /** Unread messages of this agent, as the server confirmed them. */
    val count: Int = 0,
) {
    /** The tab's text: the name, with the alias when the name alone is ambiguous. */
    val label: String get() = listOfNotNull(name, serverAlias).joinToString(" · ")
}

/** Every agent of [servers], in the user's saved tab order; those it does not name keep their order, last. */
fun agentsInSavedOrder(servers: List<ServerView>, order: List<AgentKey>): List<Pair<ServerView, Agent>> {
    val rank = order.withIndex().associate { (i, key) -> key to i }
    return servers.flatMap { view -> view.agents.map { view to it } }
        .sortedBy { (view, agent) -> rank[AgentKey(view.server.id, agent.id)] ?: Int.MAX_VALUE }
}

/** The servers in the user's saved tab order; those it does not name keep their order, last. */
fun List<ServerView>.inSavedOrder(order: List<String>): List<ServerView> {
    val rank = order.withIndex().associate { (i, id) -> id to i }
    return sortedBy { rank[it.server.id] ?: Int.MAX_VALUE }
}

data class SessionSections(
    val inbox: List<SessionRow>,
    val persistent: List<SessionRow>,
    val ephemeral: List<EphemeralRow> = emptyList(),
)

/**
 * The rows of the sessions screen, in the stores' order (newest first). Sessions and
 * ephemerals of a server that is no longer loaded are dropped. With [onlyServer], only that
 * server's rows, without the alias that would repeat on every one. With [onlyAgent], only
 * that agent's rows.
 */
fun sessionSections(
    sessions: List<CachedSession>,
    servers: List<ServerView>,
    filter: SessionFilter,
    query: String,
    ephemerals: List<Ephemeral> = emptyList(),
    onlyServer: String? = null,
    onlyAgent: AgentKey? = null,
): SessionSections {
    val byId = servers.filter { onlyServer == null || it.server.id == onlyServer }.associateBy { it.server.id }
    fun ofAgent(serverId: String, agentId: String) = onlyAgent == null || onlyAgent == AgentKey(serverId, agentId)
    val showAlias = servers.size > 1 && onlyServer == null
    val needle = query.trim().lowercase(Locale.ROOT)
    fun agentName(view: ServerView, agentId: String) = view.agents.firstOrNull { it.id == agentId }?.name ?: agentId
    fun matches(title: String?, agentName: String) = needle.isEmpty() ||
        title.orEmpty().lowercase(Locale.ROOT).contains(needle) ||
        agentName.lowercase(Locale.ROOT).contains(needle)

    val ephemeralRows = if (filter == SessionFilter.PERSISTENT) emptyList() else ephemerals.mapNotNull { eph ->
        val view = byId[eph.serverId] ?: return@mapNotNull null
        if (!ofAgent(eph.serverId, eph.agentId)) return@mapNotNull null
        val agentName = agentName(view, eph.agentId)
        if (!matches(eph.title, agentName)) return@mapNotNull null
        EphemeralRow(eph.serverId, eph.ephId, eph.title, agentName, if (showAlias) view.server.alias else null, eph.updatedAt, agentId = eph.agentId)
    }
    if (filter == SessionFilter.EPHEMERAL) return SessionSections(emptyList(), emptyList(), ephemeralRows)

    val rows = sessions.mapNotNull { cached ->
        val view = byId[cached.serverId] ?: return@mapNotNull null
        val session = cached.session
        if (!ofAgent(cached.serverId, session.agentId)) return@mapNotNull null
        val agentName = agentName(view, session.agentId)
        if (!matches(session.title, agentName)) return@mapNotNull null
        session.isInbox to SessionRow(
            serverId = cached.serverId,
            sessionId = session.id,
            title = session.title,
            agentName = agentName,
            serverAlias = if (showAlias) view.server.alias else null,
            updatedAt = session.updatedAt,
            unread = session.unread,
            working = session.working,
            agentId = session.agentId,
        )
    }
    val inbox = if (filter == SessionFilter.ALL) rows.filter { it.first }.map { it.second } else emptyList()
    return SessionSections(inbox, rows.filterNot { it.first }.map { it.second }, ephemeralRows)
}

/**
 * The second line of a row without a last message: who answers and where. Inside an agent's tab
 * the agent goes without saying, unless nothing else would be left to show.
 */
fun rowDetail(agentName: String, serverAlias: String?, working: String?, showAgent: Boolean): String {
    val rest = listOfNotNull(serverAlias, working)
    return (if (showAgent || rest.isEmpty()) listOf(agentName) + rest else rest).joinToString(" · ")
}

/** A last message as one line said by its author: "Agent: text" or "[you]: text"; a file reads "(kind) …". */
fun previewLine(message: Message, agentName: String, you: String, kindLabel: (AttachmentKind) -> String = { it.name.lowercase() }): String {
    val text = messagePreview(message, kindLabel)
    return (if (message.role == "user") you else agentName) + ": " + text
}

/** One row of the list by date: a persistent session (the inbox pinned) or an ephemeral. */
sealed interface ListEntry {
    data class Persistent(val row: SessionRow, val inbox: Boolean) : ListEntry

    data class Temporary(val row: EphemeralRow) : ListEntry
}

/**
 * The list with servers in tabs (chat-list-cards S5): the inbox pinned first, then every other
 * session and ephemeral newest first, without groups.
 */
fun SessionSections.byDate(): List<ListEntry> {
    val dated = persistent.map { epochMillis(it.updatedAt) to ListEntry.Persistent(it, inbox = false) } +
        ephemeral.map { it.updatedAt to ListEntry.Temporary(it) }
    return inbox.map { ListEntry.Persistent(it, inbox = true) } + dated.sortedByDescending { it.first }.map { it.second }
}

/** A server time as milliseconds; one it sent in an unexpected shape sorts last. */
private fun epochMillis(iso: String): Long =
    runCatching { OffsetDateTime.parse(iso).toInstant().toEpochMilli() }.getOrDefault(Long.MIN_VALUE)

/**
 * One word for the header chip, over every loaded server. A server the person has to act on
 * (key changed, revoked) outranks one that answers; an unreachable one does not, as in the
 * mockup, where Main reads "Connected" while one of the servers is offline.
 */
fun overallStatus(servers: List<ServerView>): OverallStatus {
    val paired = servers.filter { it.server.pairing != null }
    return when {
        paired.isEmpty() -> OverallStatus.UNPAIRED
        paired.any { it.status == ServerStatus.KEY_CHANGED || it.status == ServerStatus.REVOKED } -> OverallStatus.ATTENTION
        paired.any { it.status == ServerStatus.ONLINE } -> OverallStatus.CONNECTED
        paired.any { it.status == null } -> OverallStatus.CHECKING
        else -> OverallStatus.OFFLINE
    }
}
