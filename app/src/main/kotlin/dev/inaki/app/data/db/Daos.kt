package dev.inaki.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ServerDao {
    @Query("SELECT * FROM servers ORDER BY alias COLLATE NOCASE, id")
    fun observeAll(): Flow<List<ServerEntity>>

    @Query("SELECT * FROM servers ORDER BY alias COLLATE NOCASE, id")
    suspend fun all(): List<ServerEntity>

    @Query("SELECT * FROM servers WHERE id = :id")
    suspend fun get(id: String): ServerEntity?

    @Insert
    suspend fun insert(server: ServerEntity)

    /** Everything but the event cursor, which only the event stream moves. */
    @Query(
        """UPDATE servers SET alias = :alias, url = :url, port = :port, deviceId = :deviceId,
           userId = :userId, userName = :userName, userRole = :userRole, certPin = :certPin
           WHERE id = :id""",
    )
    suspend fun update(
        id: String,
        alias: String,
        url: String,
        port: Int?,
        deviceId: String?,
        userId: String?,
        userName: String?,
        userRole: String?,
        certPin: String?,
    )

    @Query("DELETE FROM servers WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT lastEventId FROM servers WHERE id = :id")
    suspend fun lastEventId(id: String): Long?

    @Query("UPDATE servers SET lastEventId = :seq WHERE id = :id")
    suspend fun setLastEventId(id: String, seq: Long?)
}

@Dao
interface AgentDao {
    @Query("SELECT * FROM agents WHERE serverId = :serverId ORDER BY position")
    suspend fun forServer(serverId: String): List<AgentEntity>

    @Query("DELETE FROM agents WHERE serverId = :serverId")
    suspend fun deleteForServer(serverId: String)

    @Insert
    suspend fun insertAll(agents: List<AgentEntity>)

    @Transaction
    suspend fun replace(serverId: String, agents: List<AgentEntity>) {
        deleteForServer(serverId)
        insertAll(agents)
    }
}

@Dao
interface SessionDao {
    @Query("SELECT * FROM sessions WHERE serverId = :serverId ORDER BY updatedAt DESC")
    suspend fun forServer(serverId: String): List<SessionEntity>

    @Upsert
    suspend fun upsert(sessions: List<SessionEntity>)

    @Query("DELETE FROM sessions WHERE serverId = :serverId")
    suspend fun deleteForServer(serverId: String)

    @Query("DELETE FROM sessions WHERE serverId = :serverId AND sessionId = :sessionId")
    suspend fun delete(serverId: String, sessionId: String)

    @Query("UPDATE sessions SET unread = :unread WHERE serverId = :serverId AND sessionId = :sessionId")
    suspend fun setUnread(serverId: String, sessionId: String, unread: Int)

    @Query("UPDATE sessions SET working = :working WHERE serverId = :serverId AND sessionId = :sessionId")
    suspend fun setWorking(serverId: String, sessionId: String, working: Boolean)

    @Query("SELECT * FROM sessions ORDER BY updatedAt DESC, serverId, sessionId")
    fun observeAll(): Flow<List<SessionEntity>>

    @Query("DELETE FROM session_messages WHERE serverId = :serverId AND sessionId NOT IN (:keep)")
    suspend fun deleteMessagesExcept(serverId: String, keep: List<String>)

    @Query("DELETE FROM session_messages WHERE serverId = :serverId AND sessionId = :sessionId")
    suspend fun deleteMessages(serverId: String, sessionId: String)

    @Query("DELETE FROM session_messages WHERE serverId = :serverId")
    suspend fun deleteMessagesForServer(serverId: String)

    /** Makes the server's cached sessions exactly [sessions], in one transaction; gone sessions lose their messages. */
    @Transaction
    suspend fun replace(serverId: String, sessions: List<SessionEntity>) {
        deleteForServer(serverId)
        upsert(sessions)
        deleteMessagesExcept(serverId, sessions.map { it.sessionId })
    }

    /** Removes a session and its kept messages. */
    @Transaction
    suspend fun remove(serverId: String, sessionId: String) {
        delete(serverId, sessionId)
        deleteMessages(serverId, sessionId)
    }
}

@Dao
interface SessionMessageDao {
    @Query("SELECT message FROM session_messages WHERE serverId = :serverId AND sessionId = :sessionId ORDER BY messageId")
    suspend fun messages(serverId: String, sessionId: String): List<String>

    /** The newest [perSession] messages of every session, oldest first within each (chat-list-cards S7). */
    @Query(
        "SELECT * FROM session_messages m WHERE (SELECT COUNT(*) FROM session_messages n " +
            "WHERE n.serverId = m.serverId AND n.sessionId = m.sessionId AND n.messageId > m.messageId) < :perSession " +
            "ORDER BY serverId, sessionId, messageId",
    )
    fun observeNewest(perSession: Int): Flow<List<SessionMessageEntity>>

    @Upsert
    suspend fun upsert(messages: List<SessionMessageEntity>)

    @Query(
        "DELETE FROM session_messages WHERE serverId = :serverId AND sessionId = :sessionId AND messageId NOT IN " +
            "(SELECT messageId FROM session_messages WHERE serverId = :serverId AND sessionId = :sessionId " +
            "ORDER BY messageId DESC LIMIT :limit)",
    )
    suspend fun trim(serverId: String, sessionId: String, limit: Int)

    @Query("DELETE FROM session_messages WHERE serverId = :serverId AND sessionId = :sessionId AND messageId >= :fromId")
    suspend fun dropFrom(serverId: String, sessionId: String, fromId: Long)

    /** Adds the messages and trims the session to its newest [limit], together or not at all. */
    @Transaction
    suspend fun keep(serverId: String, sessionId: String, messages: List<SessionMessageEntity>, limit: Int) {
        upsert(messages)
        trim(serverId, sessionId, limit)
    }
}

@Dao
interface EphemeralDao {
    @Query("SELECT * FROM ephemerals ORDER BY updatedAt DESC, serverId, ephId")
    fun observeAll(): Flow<List<EphemeralEntity>>

    @Query("SELECT * FROM ephemerals WHERE serverId = :serverId AND ephId = :ephId")
    suspend fun get(serverId: String, ephId: String): EphemeralEntity?

    @Insert
    suspend fun insert(ephemeral: EphemeralEntity)

    @Query("UPDATE ephemerals SET state = :state, title = COALESCE(:title, title), updatedAt = :now WHERE serverId = :serverId AND ephId = :ephId")
    suspend fun updateTurn(serverId: String, ephId: String, state: String, title: String?, now: Long)

    @Query("DELETE FROM ephemerals WHERE serverId = :serverId AND ephId = :ephId")
    suspend fun delete(serverId: String, ephId: String)

    @Query("DELETE FROM ephemerals WHERE serverId = :serverId")
    suspend fun deleteForServer(serverId: String)

    @Query("SELECT message FROM ephemeral_messages WHERE serverId = :serverId AND ephId = :ephId ORDER BY position")
    suspend fun messages(serverId: String, ephId: String): List<String>

    /** The newest [perEphemeral] messages of every ephemeral, oldest first within each (chat-list-cards S7). */
    @Query(
        "SELECT * FROM ephemeral_messages m WHERE (SELECT COUNT(*) FROM ephemeral_messages n " +
            "WHERE n.serverId = m.serverId AND n.ephId = m.ephId AND n.position > m.position) < :perEphemeral " +
            "ORDER BY serverId, ephId, position",
    )
    fun observeNewest(perEphemeral: Int): Flow<List<EphemeralMessageEntity>>

    @Query("SELECT COALESCE(MAX(position) + 1, 0) FROM ephemeral_messages WHERE serverId = :serverId AND ephId = :ephId")
    suspend fun nextPosition(serverId: String, ephId: String): Int

    @Insert
    suspend fun insertMessages(messages: List<EphemeralMessageEntity>)

    /** One `final`: its messages after the history and its state, together or not at all. */
    @Transaction
    suspend fun appendTurn(serverId: String, ephId: String, messages: List<String>, state: String, title: String?, now: Long) {
        val first = nextPosition(serverId, ephId)
        insertMessages(messages.mapIndexed { i, json -> EphemeralMessageEntity(serverId, ephId, first + i, json) })
        updateTurn(serverId, ephId, state, title, now)
    }
}

@Dao
interface OutboxDao {
    @Query("SELECT * FROM outbox WHERE serverId = :serverId AND sessionId = :sessionId ORDER BY id")
    fun observe(serverId: String, sessionId: String): Flow<List<OutboxEntity>>

    @Query("SELECT * FROM outbox WHERE failure IS NULL ORDER BY id")
    suspend fun waiting(): List<OutboxEntity>

    @Insert
    suspend fun insert(message: OutboxEntity): Long

    @Query("DELETE FROM outbox WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("UPDATE outbox SET failure = :errorClass WHERE id = :id")
    suspend fun fail(id: Long, errorClass: String)

    @Query("UPDATE outbox SET failure = NULL WHERE id = :id")
    suspend fun retry(id: Long)

    @Query("DELETE FROM outbox WHERE serverId = :serverId")
    suspend fun deleteForServer(serverId: String)

    @Insert
    suspend fun insertFiles(files: List<OutboxFileEntity>)

    /** A message and its files, saved together or not at all. */
    @Transaction
    suspend fun insertWithFiles(message: OutboxEntity, files: List<OutboxFileEntity>): Long {
        val id = insert(message)
        insertFiles(files.map { it.copy(messageId = id) })
        return id
    }

    @Query("SELECT * FROM outbox_files WHERE messageId = :messageId ORDER BY position")
    suspend fun files(messageId: Long): List<OutboxFileEntity>

    @Query("SELECT * FROM outbox_files WHERE messageId IN (:messageIds) ORDER BY messageId, position")
    suspend fun filesOf(messageIds: List<Long>): List<OutboxFileEntity>

    @Query("SELECT * FROM outbox_files WHERE messageId IN (SELECT id FROM outbox WHERE serverId = :serverId AND sessionId = :sessionId) ORDER BY messageId, position")
    fun observeFiles(serverId: String, sessionId: String): Flow<List<OutboxFileEntity>>

    @Query("SELECT blob FROM outbox_files")
    suspend fun blobs(): List<String>
}

@Dao
interface JournalDao {
    @Insert
    suspend fun insert(entry: JournalEntity)

    @Query("SELECT * FROM journal WHERE at >= :from ORDER BY at DESC, id DESC")
    suspend fun since(from: Long): List<JournalEntity>

    @Query("DELETE FROM journal WHERE at < :cutoff")
    suspend fun deleteBefore(cutoff: Long)
}

@Dao
interface DraftDao {
    @Query("SELECT text FROM drafts WHERE chatKey = :chatKey")
    suspend fun text(chatKey: String): String?

    @Upsert
    suspend fun upsert(draft: DraftEntity)

    @Query("DELETE FROM drafts WHERE chatKey = :chatKey")
    suspend fun delete(chatKey: String)
}

@Dao
interface ReadMarkDao {
    @Query("SELECT messageId FROM read_marks WHERE serverId = :serverId AND sessionId = :sessionId")
    suspend fun messageId(serverId: String, sessionId: String): Long?

    @Upsert
    suspend fun upsert(mark: ReadMarkEntity)
}

@Dao
interface AutoPlayDao {
    @Query("SELECT opened FROM auto_play WHERE serverId = :serverId AND sessionId = :sessionId")
    fun opened(serverId: String, sessionId: String): Flow<Long?>

    @Upsert
    suspend fun upsert(entry: AutoPlayEntity)

    @Query("DELETE FROM auto_play WHERE serverId = :serverId AND sessionId = :sessionId")
    suspend fun delete(serverId: String, sessionId: String)

    /** Only a session whose auto-play is on has a row to update. */
    @Query("UPDATE auto_play SET opened = :at WHERE serverId = :serverId AND sessionId = :sessionId")
    suspend fun reopen(serverId: String, sessionId: String, at: Long)
}

@Dao
interface PendingRenameDao {
    @Upsert
    suspend fun upsert(rename: PendingRenameEntity)

    @Query("SELECT * FROM pending_renames WHERE serverId = :serverId")
    suspend fun forServer(serverId: String): List<PendingRenameEntity>

    @Query("DELETE FROM pending_renames WHERE serverId = :serverId AND sessionId = :sessionId AND title = :title")
    suspend fun delete(serverId: String, sessionId: String, title: String)

    @Query("DELETE FROM pending_renames WHERE serverId = :serverId AND sessionId = :sessionId")
    suspend fun clear(serverId: String, sessionId: String)
}

@Dao
interface PendingUnreadDao {
    @Query("SELECT * FROM pending_unreads")
    fun observeAll(): kotlinx.coroutines.flow.Flow<List<PendingUnreadEntity>>

    @Upsert
    suspend fun upsert(mark: PendingUnreadEntity)

    @Query("SELECT * FROM pending_unreads WHERE serverId = :serverId")
    suspend fun forServer(serverId: String): List<PendingUnreadEntity>

    @Query("DELETE FROM pending_unreads WHERE serverId = :serverId AND sessionId = :sessionId AND unread = :unread")
    suspend fun delete(serverId: String, sessionId: String, unread: Boolean)

    @Query("DELETE FROM pending_unreads WHERE serverId = :serverId AND sessionId = :sessionId")
    suspend fun clear(serverId: String, sessionId: String)
}

@Dao
interface SessionInstructionsDao {
    @Query("SELECT * FROM session_instructions WHERE serverId = :serverId AND sessionId = :sessionId")
    suspend fun get(serverId: String, sessionId: String): SessionInstructionsEntity?

    @Upsert
    suspend fun upsert(instructions: SessionInstructionsEntity)

    @Query("SELECT * FROM session_instructions WHERE serverId = :serverId AND pending = 1")
    suspend fun pending(serverId: String): List<SessionInstructionsEntity>

    @Query(
        "UPDATE session_instructions SET text = :confirmed, pending = 0 " +
            "WHERE serverId = :serverId AND sessionId = :sessionId AND pending = 1 AND text = :sent",
    )
    suspend fun confirm(serverId: String, sessionId: String, sent: String, confirmed: String)

    @Query(
        "DELETE FROM session_instructions " +
            "WHERE serverId = :serverId AND sessionId = :sessionId AND pending = 1 AND text = :sent",
    )
    suspend fun dropWaiting(serverId: String, sessionId: String, sent: String)

    @Query("DELETE FROM session_instructions WHERE serverId = :serverId AND sessionId = :sessionId")
    suspend fun remove(serverId: String, sessionId: String)
}

@Dao
interface AgentAvatarDao {
    @Query("SELECT * FROM agent_avatars")
    fun observeAll(): Flow<List<AgentAvatarEntity>>

    @Query("SELECT * FROM agent_avatars WHERE serverId = :serverId AND agentId = :agentId")
    suspend fun get(serverId: String, agentId: String): AgentAvatarEntity?

    @Upsert
    suspend fun upsert(avatar: AgentAvatarEntity)

    @Query("DELETE FROM agent_avatars WHERE serverId = :serverId AND agentId = :agentId")
    suspend fun clear(serverId: String, agentId: String)
}
