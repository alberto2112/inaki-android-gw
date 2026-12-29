package dev.inaki.app.devicetools

import dev.inaki.core.api.ApiResult
import dev.inaki.core.devicetools.SmsSessions
import dev.inaki.core.servers.ServerError
import dev.inaki.core.servers.ServerResult
import dev.inaki.core.servers.SessionDirectory

/** The sessions of the SMS subscriptions (listen-sms S3): ordinary sessions of the server, with their instructions. */
class DirectorySmsSessions(
    private val sessions: SessionDirectory,
    private val discard: suspend (serverId: String, sessionId: String) -> Unit,
) : SmsSessions {
    override suspend fun open(serverId: String, agentId: String, title: String, instructions: String): String? {
        val id = (sessions.create(serverId, agentId) as? ServerResult.Ok)?.value?.session?.id ?: return null
        // Without its instructions the agent would not know what these SMS are for.
        if (update(serverId, id, instructions) != SmsSessions.Update.DONE) {
            discard(serverId, id)
            return null
        }
        sessions.rename(serverId, id, title.take(SessionDirectory.MAX_TITLE))
        return id
    }

    override suspend fun update(serverId: String, sessionId: String, instructions: String): SmsSessions.Update =
        when (val result = sessions.setInstructions(serverId, sessionId, instructions)) {
            is ServerResult.Ok -> if (result.value.pending) SmsSessions.Update.FAILED else SmsSessions.Update.DONE
            is ServerResult.Err -> {
                val cause = (result.error as? ServerError.Api)?.cause as? ApiResult.HttpError
                if (cause?.error == SESSION_NOT_FOUND) SmsSessions.Update.GONE else SmsSessions.Update.FAILED
            }
        }

    companion object {
        const val SESSION_NOT_FOUND = "sesion_no_encontrada"
    }
}
