package dev.inaki.app.data.db

import dev.inaki.core.devicetools.AgentKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * An agent's avatar, local to this device: a JPEG [photo] or a [color] index for its initial.
 * Both null means the default look, which is not stored.
 */
class AgentAvatar(val key: AgentKey, val color: Int? = null, val photo: ByteArray? = null) {
    val isDefault: Boolean get() = color == null && photo == null

    override fun equals(other: Any?): Boolean =
        other is AgentAvatar && key == other.key && color == other.color &&
            (photo?.contentEquals(other.photo) ?: (other.photo == null))

    override fun hashCode(): Int = 31 * (31 * key.hashCode() + (color ?: 0)) + (photo?.contentHashCode() ?: 0)
}

/** Agent avatars on the encrypted Room database; removing a server removes its agents' avatars. */
class RoomAgentAvatars(db: InakiDatabase) {
    private val dao = db.agentAvatarDao()

    /** Every stored avatar, by agent. */
    fun observe(): Flow<Map<AgentKey, AgentAvatar>> =
        dao.observeAll().map { rows -> rows.associate { AgentKey(it.serverId, it.agentId) to it.toAvatar() } }

    suspend fun get(key: AgentKey): AgentAvatar? = dao.get(key.serverId, key.agentId)?.toAvatar()

    /** Stores [avatar]; the default look clears the row. */
    suspend fun put(avatar: AgentAvatar) {
        if (avatar.isDefault) dao.clear(avatar.key.serverId, avatar.key.agentId)
        else dao.upsert(AgentAvatarEntity(avatar.key.serverId, avatar.key.agentId, avatar.color, avatar.photo))
    }

    private fun AgentAvatarEntity.toAvatar() = AgentAvatar(AgentKey(serverId, agentId), color, photo)
}
