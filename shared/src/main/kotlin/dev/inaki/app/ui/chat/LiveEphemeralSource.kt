package dev.inaki.app.ui.chat

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.HttpErrors
import dev.inaki.core.api.Message
import dev.inaki.core.api.TurnState
import dev.inaki.core.api.Upload
import dev.inaki.core.api.UserDevice
import dev.inaki.core.ephemeral.Ephemeral
import dev.inaki.core.ephemeral.EphemeralEvent
import dev.inaki.core.ephemeral.EphemeralStore
import dev.inaki.core.ephemeral.EphemeralTurn
import dev.inaki.core.servers.ServerManager
import dev.inaki.core.servers.ServerRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/**
 * [EphemeralChatSource] over the encrypted store and the server's pinned client. The server
 * row is read on every call, so an address edited while the chat is open is used at once.
 */
class LiveEphemeralSource(
    private val serverId: String,
    private val ephId: String,
    private val servers: ServerRepository,
    private val manager: ServerManager,
    private val store: EphemeralStore,
    override val online: Flow<Boolean>,
    private val clock: () -> Long = System::currentTimeMillis,
) : EphemeralChatSource {
    override suspend fun ephemeral(): Ephemeral? = store.get(serverId, ephId)

    override suspend fun history(): List<Message> = store.history(serverId, ephId)

    override fun send(turn: EphemeralTurn, voice: Upload?, files: List<Upload>): Flow<EphemeralEvent> = flow {
        val turns = servers.get(serverId)?.let(manager::ephemeral)
        if (turns == null) emit(EphemeralEvent.Rejected(HttpErrors.noToken())) else emitAll(turns.send(turn, files = files, voice = voice))
    }

    override suspend fun devices(): List<UserDevice>? = ephemeral()?.let { manager.devicesOf(servers.get(serverId), it.agentId) }

    // The server keeps nothing of an ephemeral: its choice is here, and travels with each turn.
    override suspend fun chosenDevices(): Set<String>? = ephemeral()?.deviceIds?.toSet()

    override suspend fun chooseDevices(ids: Set<String>): Set<String> {
        store.chooseDevices(serverId, ephId, ids.toList())
        return ids
    }

    override suspend fun appendTurn(messages: List<Message>, state: TurnState, title: String?) =
        store.appendTurn(serverId, ephId, messages, state, title, clock())

    override suspend fun close(): ApiResult<Unit> {
        store.delete(serverId, ephId)
        val api = servers.get(serverId)?.let(manager::api) ?: return HttpErrors.noToken()
        return api.deleteEphemeral(ephId)
    }
}
