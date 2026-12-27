package dev.inaki.app.data.db

import dev.inaki.core.api.Agent
import dev.inaki.core.api.User
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerPairing
import dev.inaki.core.servers.ServerRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** [ServerRepository] on the encrypted Room database. Deleting a server cascades to its cache. */
class RoomServerRepository(private val db: InakiDatabase) : ServerRepository {
    private val servers = db.serverDao()
    private val agentsDao = db.agentDao()
    private val sessionsDao = db.sessionDao()
    private val ephemeralsDao = db.ephemeralDao()
    private val outboxDao = db.outboxDao()
    private val foldersDao = db.folderDao()

    override fun observe(): Flow<List<Server>> = servers.observeAll().map { rows -> rows.map { it.toDomain() } }

    override suspend fun all(): List<Server> = servers.all().map { it.toDomain() }

    override suspend fun get(id: String): Server? = servers.get(id)?.toDomain()

    override suspend fun insert(server: Server) {
        servers.insert(
            ServerEntity(
                id = server.id,
                alias = server.alias,
                url = server.url,
                port = server.port,
                deviceId = server.pairing?.deviceId,
                userId = server.pairing?.user?.id,
                userName = server.pairing?.user?.name,
                userRole = server.pairing?.user?.role,
                certPin = server.pairing?.certPin,
                lastEventId = null,
            ),
        )
    }

    override suspend fun update(server: Server) {
        servers.update(
            id = server.id,
            alias = server.alias,
            url = server.url,
            port = server.port,
            deviceId = server.pairing?.deviceId,
            userId = server.pairing?.user?.id,
            userName = server.pairing?.user?.name,
            userRole = server.pairing?.user?.role,
            certPin = server.pairing?.certPin,
        )
    }

    override suspend fun delete(id: String) = servers.delete(id)

    override suspend fun clearAccountData(serverId: String) {
        sessionsDao.deleteForServer(serverId)
        sessionsDao.deleteMessagesForServer(serverId)
        sessionsDao.deleteMarksForServer(serverId)
        ephemeralsDao.deleteForServer(serverId)
        outboxDao.deleteForServer(serverId)
        foldersDao.takeOutServer(serverId)
        db.smsSubscriptionDao().removeForServer(serverId)
    }

    override suspend fun agents(serverId: String): List<Agent> =
        agentsDao.forServer(serverId).map { Agent(it.agentId, it.name, it.description) }

    override suspend fun replaceAgents(serverId: String, agents: List<Agent>) {
        agentsDao.replace(
            serverId,
            agents.mapIndexed { i, a -> AgentEntity(serverId, a.id, a.name, a.description, i) },
        )
    }

    override suspend fun lastEventId(serverId: String): Long? = servers.lastEventId(serverId)

    override suspend fun setLastEventId(serverId: String, seq: Long?) = servers.setLastEventId(serverId, seq)

    private fun ServerEntity.toDomain(): Server {
        val pairing = if (deviceId != null && userId != null) {
            ServerPairing(deviceId, User(userId, userName.orEmpty(), userRole.orEmpty()), certPin)
        } else {
            null
        }
        return Server(id, alias, url, port, pairing)
    }
}
