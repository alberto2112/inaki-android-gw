package dev.inaki.app.data.db

import dev.inaki.core.api.InakiApi
import dev.inaki.core.api.Message
import dev.inaki.core.api.TurnState
import dev.inaki.core.ephemeral.Ephemeral
import dev.inaki.core.ephemeral.EphemeralStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** [EphemeralStore] on the encrypted Room database; messages and state are kept as JSON. */
class RoomEphemeralStore(db: InakiDatabase) : EphemeralStore {
    private val dao = db.ephemeralDao()

    override fun observe(): Flow<List<Ephemeral>> = dao.observeAll().map { rows -> rows.map { it.toEphemeral() } }

    override suspend fun get(serverId: String, ephId: String): Ephemeral? = dao.get(serverId, ephId)?.toEphemeral()

    override suspend fun create(ephemeral: Ephemeral) = dao.insert(
        EphemeralEntity(
            ephemeral.serverId,
            ephemeral.ephId,
            ephemeral.agentId,
            ephemeral.title,
            ephemeral.state?.let { InakiApi.JSON.encodeToString(TurnState.serializer(), it) },
            ephemeral.createdAt,
            ephemeral.updatedAt,
        ),
    )

    override suspend fun history(serverId: String, ephId: String): List<Message> =
        dao.messages(serverId, ephId).map { InakiApi.JSON.decodeFromString(Message.serializer(), it) }

    override suspend fun appendTurn(
        serverId: String,
        ephId: String,
        messages: List<Message>,
        state: TurnState,
        title: String?,
        now: Long,
    ) = dao.appendTurn(
        serverId,
        ephId,
        messages.map { InakiApi.JSON.encodeToString(Message.serializer(), it) },
        InakiApi.JSON.encodeToString(TurnState.serializer(), state),
        title,
        now,
    )

    override suspend fun delete(serverId: String, ephId: String) = dao.delete(serverId, ephId)
}

private fun EphemeralEntity.toEphemeral() = Ephemeral(
    serverId,
    ephId,
    agentId,
    title,
    state?.let { InakiApi.JSON.decodeFromString(TurnState.serializer(), it) },
    createdAt,
    updatedAt,
)
