package dev.inaki.app.ui.sessions

import dev.inaki.app.ui.servers.ServerView
import dev.inaki.core.servers.CachedSession
import dev.inaki.core.servers.ServerStatus
import java.util.Locale

enum class SessionFilter { ALL, PERSISTENT, EPHEMERAL }

enum class OverallStatus { CONNECTED, CHECKING, OFFLINE, ATTENTION, UNPAIRED }

data class SessionRow(
    val serverId: String,
    val sessionId: String,
    val title: String?,
    val agentName: String,
    val agentInitial: Char,
    val serverAlias: String?,
    val updatedAt: String,
    val unread: Int,
    val working: Boolean,
)

data class SessionSections(val inbox: List<SessionRow>, val persistent: List<SessionRow>)

/**
 * The rows of the sessions screen, in the store's order (newest first). Sessions of a server
 * that is no longer loaded are dropped; ephemerals are not here (they live on the device).
 */
fun sessionSections(
    sessions: List<CachedSession>,
    servers: List<ServerView>,
    filter: SessionFilter,
    query: String,
): SessionSections {
    if (filter == SessionFilter.EPHEMERAL) return SessionSections(emptyList(), emptyList())
    val byId = servers.associateBy { it.server.id }
    val showAlias = servers.size > 1
    val needle = query.trim().lowercase(Locale.ROOT)
    val rows = sessions.mapNotNull { cached ->
        val view = byId[cached.serverId] ?: return@mapNotNull null
        val session = cached.session
        val agentName = view.agents.firstOrNull { it.id == session.agentId }?.name ?: session.agentId
        val matches = needle.isEmpty() ||
            session.title.orEmpty().lowercase(Locale.ROOT).contains(needle) ||
            agentName.lowercase(Locale.ROOT).contains(needle)
        if (!matches) return@mapNotNull null
        session.isInbox to SessionRow(
            serverId = cached.serverId,
            sessionId = session.id,
            title = session.title,
            agentName = agentName,
            agentInitial = agentName.firstOrNull()?.uppercaseChar() ?: '?',
            serverAlias = if (showAlias) view.server.alias else null,
            updatedAt = session.updatedAt,
            unread = session.unread,
            working = session.working,
        )
    }
    val inbox = if (filter == SessionFilter.ALL) rows.filter { it.first }.map { it.second } else emptyList()
    return SessionSections(inbox, rows.filterNot { it.first }.map { it.second })
}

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
