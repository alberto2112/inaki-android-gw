package dev.inaki.app.data.db

import dev.inaki.core.api.InakiApi
import dev.inaki.core.api.Message
import dev.inaki.core.api.TurnState
import dev.inaki.core.ephemeral.Ephemeral
import dev.inaki.core.ephemeral.EphemeralStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import dev.inaki.core.api.lastShown
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer

/** [EphemeralStore] on the encrypted Room database; messages and state are kept as JSON. */
class RoomEphemeralStore(db: InakiDaos) : EphemeralStore {
    private val dao = db.ephemeralDao()
    private val folders = db.folderDao()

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
            ephemeral.deviceIds.encoded(),
        ),
    )

    /** Each ephemeral's newest message a person would read (chat-list-cards S7). */
    fun observeLast(): Flow<Map<Pair<String, String>, Message>> = dao.observeNewest(LAST_WINDOW).map { rows ->
        rows.groupBy { it.serverId to it.ephId }.mapNotNull { (key, kept) ->
            lastShown(kept.mapNotNull { decodeOrNull(it.message) })?.let { key to it }
        }.toMap()
    }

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

    override suspend fun chooseDevices(serverId: String, ephId: String, deviceIds: List<String>) =
        dao.chooseDevices(serverId, ephId, deviceIds.encoded())

    /** The ephemeral is gone, and so is its place in a folder. */
    override suspend fun delete(serverId: String, ephId: String) {
        dao.delete(serverId, ephId)
        folders.forget(serverId, ephId, ephemeral = true)
    }
}

private fun EphemeralEntity.toEphemeral() = Ephemeral(
    serverId,
    ephId,
    agentId,
    title,
    state?.let { InakiApi.JSON.decodeFromString(TurnState.serializer(), it) },
    createdAt,
    updatedAt,
    devices?.let { InakiApi.JSON.decodeFromString(DEVICE_IDS, it) }.orEmpty(),
)

private val DEVICE_IDS = ListSerializer(String.serializer())

private fun List<String>.encoded(): String? = takeIf { it.isNotEmpty() }?.let { InakiApi.JSON.encodeToString(DEVICE_IDS, it) }

/** A kept message, or null for one that no longer decodes: a preview never breaks the list. */
internal fun decodeOrNull(json: String): Message? =
    runCatching { InakiApi.JSON.decodeFromString(Message.serializer(), json) }.getOrNull()

/** How many newest messages per conversation are read to find one worth previewing. */
internal const val LAST_WINDOW = 12
