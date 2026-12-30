package dev.inaki.app.data.db

import dev.inaki.core.devicetools.AgentKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * The local look of an agent's avatar: the [color] index of its initial. Null means the default,
 * which is not stored. The photo is the server's and lives in the avatar file store, not here.
 */
data class AgentAvatar(val key: AgentKey, val color: Int? = null) {
    val isDefault: Boolean get() = color == null
}

/** Agent avatar colors on the encrypted Room database; removing a server removes its agents' colors. */
class RoomAgentAvatars(db: InakiDatabase) {
    private val dao = db.agentAvatarDao()

    /** Every stored avatar, by agent. */
    fun observe(): Flow<Map<AgentKey, AgentAvatar>> =
        dao.observeAll().map { rows -> rows.associate { AgentKey(it.serverId, it.agentId) to it.toAvatar() } }

    suspend fun get(key: AgentKey): AgentAvatar? = dao.get(key.serverId, key.agentId)?.toAvatar()

    /** Stores [avatar]; the default look clears the row. */
    suspend fun put(avatar: AgentAvatar) {
        if (avatar.isDefault) dao.clear(avatar.key.serverId, avatar.key.agentId)
        else dao.upsert(AgentAvatarEntity(avatar.key.serverId, avatar.key.agentId, avatar.color))
    }

    private fun AgentAvatarEntity.toAvatar() = AgentAvatar(AgentKey(serverId, agentId), color)
}
