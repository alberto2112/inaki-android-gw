package dev.inaki.app.data.db

import dev.inaki.app.playback.AutoPlayStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged

/** Each session's auto-play switch, in the encrypted database (audio-autoplay S1). It never leaves the device. */
class RoomAutoPlay(db: InakiDatabase) : AutoPlayStore {
    private val dao = db.autoPlayDao()

    override fun opened(serverId: String, sessionId: String): Flow<Long?> = dao.opened(serverId, sessionId).distinctUntilChanged()

    override suspend fun turnOn(serverId: String, sessionId: String, at: Long) = dao.upsert(AutoPlayEntity(serverId, sessionId, at))

    override suspend fun turnOff(serverId: String, sessionId: String) = dao.delete(serverId, sessionId)

    override suspend fun reopen(serverId: String, sessionId: String, at: Long) = dao.reopen(serverId, sessionId, at)
}
