package dev.inaki.app.data.db

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * A server's avatar, local to this device: a JPEG [photo] or a [color] index for its initial.
 * Both null means the default look, which is not stored.
 */
class ServerAvatar(val serverId: String, val color: Int? = null, val photo: ByteArray? = null) {
    val isDefault: Boolean get() = color == null && photo == null

    override fun equals(other: Any?): Boolean =
        other is ServerAvatar && serverId == other.serverId && color == other.color &&
            (photo?.contentEquals(other.photo) ?: (other.photo == null))

    override fun hashCode(): Int = 31 * (31 * serverId.hashCode() + (color ?: 0)) + (photo?.contentHashCode() ?: 0)
}

/** Server avatars on the encrypted Room database; removing a server removes its avatar. */
class RoomServerAvatars(db: InakiDatabase) {
    private val dao = db.serverAvatarDao()

    /** Every stored avatar, by server id. */
    fun observe(): Flow<Map<String, ServerAvatar>> =
        dao.observeAll().map { rows -> rows.associate { it.serverId to it.toAvatar() } }

    suspend fun get(serverId: String): ServerAvatar? = dao.get(serverId)?.toAvatar()

    /** Stores [avatar]; the default look clears the row. */
    suspend fun put(avatar: ServerAvatar) {
        if (avatar.isDefault) dao.clear(avatar.serverId)
        else dao.upsert(ServerAvatarEntity(avatar.serverId, avatar.color, avatar.photo))
    }

    private fun ServerAvatarEntity.toAvatar() = ServerAvatar(serverId, color, photo)
}
