package dev.inaki.app.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "servers")
data class ServerEntity(
    @PrimaryKey val id: String,
    val alias: String,
    val url: String,
    val port: Int?,
    val deviceId: String?,
    val userId: String?,
    val userName: String?,
    val userRole: String?,
    /** Key pin of a self-signed server (S15); null for a CA-valid one or when unpaired. */
    val certPin: String?,
    /** `Last-Event-ID` of this server's `/v1/events` stream. */
    val lastEventId: Long?,
)

@Entity(
    tableName = "agents",
    primaryKeys = ["serverId", "agentId"],
    foreignKeys = [
        ForeignKey(ServerEntity::class, ["id"], ["serverId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("serverId")],
)
data class AgentEntity(
    val serverId: String,
    val agentId: String,
    val name: String,
    val description: String?,
    /** Order as `GET /v1/me` returned them. */
    val position: Int,
)

/** Cached persistent sessions and Bandejas. Identified by (server, session) (diseño §13.1). */
@Entity(
    tableName = "sessions",
    primaryKeys = ["serverId", "sessionId"],
    foreignKeys = [
        ForeignKey(ServerEntity::class, ["id"], ["serverId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("serverId")],
)
data class SessionEntity(
    val serverId: String,
    val sessionId: String,
    val agentId: String,
    val kind: String,
    val title: String?,
    val createdAt: String,
    val updatedAt: String,
    val unread: Int,
    val working: Boolean,
)
