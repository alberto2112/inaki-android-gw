package dev.inaki.app.ui.agents

import dev.inaki.app.ui.chat.SlashCommands
import dev.inaki.core.api.ApiResult
import dev.inaki.core.servers.ServerManager
import dev.inaki.core.servers.ServerRepository
import dev.inaki.core.servers.SessionDirectory
import kotlinx.coroutines.flow.first

/**
 * The export of one agent's screen against the real server (backup-export-screen S1, S5,
 * S6): the command goes to that agent's Bandeja on a client that waits for the copy.
 */
class LiveBackupExport(
    private val serverId: String,
    private val agentId: String,
    private val servers: ServerRepository,
    private val manager: ServerManager,
    private val sessions: SessionDirectory,
) {
    /** Whether this user may export: only operators (S5). Unknown, for now offline, reads as no. */
    suspend fun isOperator(): Boolean {
        val api = servers.get(serverId)?.let(manager::api) ?: return false
        val me = api.me() as? ApiResult.Ok ?: return false
        return me.value.user.role == SlashCommands.OPERATOR
    }

    suspend fun send(command: String): ExportOutcome {
        val server = servers.get(serverId) ?: return ExportOutcome.Failed(ExportFailure.NO_INBOX)
        val api = manager.commands(server) ?: return ExportOutcome.Failed(ExportFailure.NO_INBOX)
        // The server makes a Bandeja for every agent when it lists the sessions: a cache that
        // does not have it yet gets one refresh.
        val inbox = inboxOf(sessions.observe().first(), serverId, agentId)
            ?: run {
                sessions.refresh(serverId)
                inboxOf(sessions.observe().first(), serverId, agentId)
            }
            ?: return ExportOutcome.Failed(ExportFailure.NO_INBOX)
        return outcomeOf(api.sendText(inbox.id, command), inbox.id)
    }
}
