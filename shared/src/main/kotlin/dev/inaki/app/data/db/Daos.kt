package dev.inaki.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import dev.inaki.core.servers.SyncMark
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

    @Query("DELETE FROM session_sync WHERE serverId = :serverId AND sessionId NOT IN (:keep)")
    suspend fun deleteMarksExcept(serverId: String, keep: List<String>)

    @Query("DELETE FROM session_sync WHERE serverId = :serverId AND sessionId = :sessionId")
    suspend fun deleteMark(serverId: String, sessionId: String)

    @Query("DELETE FROM session_sync WHERE serverId = :serverId")
    suspend fun deleteMarksForServer(serverId: String)

    /** Makes the server's cached sessions exactly [sessions], in one transaction; gone sessions lose their messages. */
    @Transaction
    suspend fun replace(serverId: String, sessions: List<SessionEntity>) {
        deleteForServer(serverId)
        upsert(sessions)
        deleteMessagesExcept(serverId, sessions.map { it.sessionId })
        deleteMarksExcept(serverId, sessions.map { it.sessionId })
    }

    /** Removes a session and its kept messages. */
    @Transaction
    suspend fun remove(serverId: String, sessionId: String) {
        delete(serverId, sessionId)
        deleteMessages(serverId, sessionId)
        deleteMark(serverId, sessionId)
    }
}

/** A page of the server's messages, ready to store. */
data class SyncedPage(
    val serverId: String,
    val sessionId: String,
    val rows: List<SessionMessageEntity>,
    /** The newest row that will not change any more (`MessagePage.lastSettled`). */
    val settled: Long?,
    val hasOlder: Boolean,
    val reachesNewest: Boolean,
)

/** A kept message and whether the server has older ones than the copy it is in. */
data class KeptRow(val messageId: Long, val message: String, val hasOlder: Boolean)

@Dao
interface SessionMessageDao {
    /** The copy of a session, oldest first, each time it changes. */
    @Query(
        "SELECT m.messageId, m.message, COALESCE((SELECT s.hasOlder FROM session_sync s " +
            "WHERE s.serverId = m.serverId AND s.sessionId = m.sessionId), 0) AS hasOlder " +
            "FROM session_messages m WHERE m.serverId = :serverId AND m.sessionId = :sessionId ORDER BY m.messageId",
    )
    fun observe(serverId: String, sessionId: String): Flow<List<KeptRow>>

    /** The newest [perSession] messages of every session, oldest first within each (chat-list-cards S7). */
    @Query(
        "SELECT * FROM session_messages m WHERE m.messageId >= COALESCE((SELECT n.messageId FROM session_messages n " +
            "WHERE n.serverId = m.serverId AND n.sessionId = m.sessionId " +
            "ORDER BY n.messageId DESC LIMIT 1 OFFSET :perSession - 1), 0) " +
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
    suspend fun trim(serverId: String, sessionId: String, limit: Int): Int

    @Query("DELETE FROM session_messages WHERE serverId = :serverId AND sessionId = :sessionId AND messageId >= :fromId")
    suspend fun deleteFrom(serverId: String, sessionId: String, fromId: Long)

    @Query(
        "DELETE FROM session_messages WHERE serverId = :serverId AND sessionId = :sessionId " +
            "AND messageId BETWEEN :fromId AND :toId",
    )
    suspend fun deleteBetween(serverId: String, sessionId: String, fromId: Long, toId: Long)

    @Query("SELECT MIN(messageId) FROM session_messages WHERE serverId = :serverId AND sessionId = :sessionId")
    suspend fun oldest(serverId: String, sessionId: String): Long?

    @Query("SELECT MAX(messageId) FROM session_messages WHERE serverId = :serverId AND sessionId = :sessionId")
    suspend fun newest(serverId: String, sessionId: String): Long?

    @Query("SELECT message FROM session_messages WHERE serverId = :serverId AND sessionId = :sessionId AND messageId = :messageId")
    suspend fun message(serverId: String, sessionId: String, messageId: Long): String?

    @Query(
        "SELECT EXISTS(SELECT 1 FROM session_messages WHERE serverId = :serverId AND sessionId = :sessionId " +
            "AND messageId = :messageId)",
    )
    suspend fun has(serverId: String, sessionId: String, messageId: Long): Boolean

    @Query("SELECT * FROM session_sync WHERE serverId = :serverId AND sessionId = :sessionId")
    suspend fun mark(serverId: String, sessionId: String): SessionSyncEntity?

    @Upsert
    suspend fun putMark(mark: SessionSyncEntity)

    @Query("UPDATE session_sync SET stale = 1 WHERE serverId = :serverId")
    suspend fun startOver(serverId: String)

    /** Adds a message sent from here once the server gave it its id, unless the copy already reaches it. */
    @Transaction
    suspend fun keepSent(message: SessionMessageEntity, limit: Int) {
        if ((newest(message.serverId, message.sessionId) ?: 0) < message.messageId) {
            keep(message.serverId, message.sessionId, listOf(message), limit)
        }
    }

    /** Adds the messages and trims the session to its newest [limit], together or not at all. */
    @Transaction
    suspend fun keep(serverId: String, sessionId: String, messages: List<SessionMessageEntity>, limit: Int) {
        upsert(messages)
        if (trim(serverId, sessionId, limit) > 0) mark(serverId, sessionId)?.let { putMark(it.copy(hasOlder = true)) }
    }

    /**
     * [keep] for messages that arrived live. The ones up to the cursor are old events replayed: the
     * catch-up already brought those rows as the server has them, or left them out of the copy's reach.
     */
    @Transaction
    suspend fun keepLive(serverId: String, sessionId: String, messages: List<SessionMessageEntity>, limit: Int) {
        val cursor = mark(serverId, sessionId)?.cursor ?: 0
        val newer = messages.filter { it.messageId > cursor }
        if (newer.isNotEmpty()) keep(serverId, sessionId, newer, limit)
    }

    @Transaction
    suspend fun syncMark(serverId: String, sessionId: String): SyncMark {
        val mark = mark(serverId, sessionId) ?: return SyncMark(newest = newest(serverId, sessionId))
        val newest = newest(serverId, sessionId)
        val after = mark.cursor?.takeIf { it > 0 && !mark.stale && newest != null }
        return SyncMark(after, newest, mark.hasOlder, mark.drops)
    }

    /** See `MessageCache.sync`: [messages] are the rows of a page asked for with `after=`[after]. */
    @Transaction
    suspend fun sync(from: SyncMark, after: Long?, page: SyncedPage, limit: Int, replace: Boolean): Boolean {
        val (serverId, sessionId) = page
        val mark = mark(serverId, sessionId) ?: SessionSyncEntity(serverId, sessionId)
        if (mark.drops != from.drops) return false
        val ids = page.rows.map { it.messageId }
        val first = ids.minOrNull()
        val last = ids.maxOrNull() ?: 0
        // What was kept when the page was asked for and it does not hold is gone from the server.
        // A row past that arrived live meanwhile: it stays.
        val reach = if (page.reachesNewest) maxOf(last, from.newest ?: 0) else last
        // The newest page continues the copy only from a row the copy got by catching up: one that
        // arrived live may have a hole before it.
        val continues = after != null || (!replace && first != null && first <= (mark.cursor ?: 0) && has(serverId, sessionId, first))
        deleteBetween(serverId, sessionId, if (after != null) after + 1 else if (continues) first!! else 0, reach)
        upsert(page.rows)
        val trimmed = trim(serverId, sessionId, limit) > 0
        putMark(
            mark.copy(
                cursor = page.settled ?: if (after != null) mark.cursor else first?.minus(1) ?: 0,
                stale = mark.stale && after != null,
                hasOlder = trimmed || if (continues) mark.hasOlder else page.hasOlder,
            ),
        )
        return true
    }

    /** See `MessageCache.keepOlder`. */
    @Transaction
    suspend fun keepOlder(before: Long, page: SyncedPage, limit: Int) {
        val (serverId, sessionId) = page
        val mark = mark(serverId, sessionId) ?: return
        if (oldest(serverId, sessionId) != before) return
        upsert(page.rows)
        val trimmed = trim(serverId, sessionId, limit) > 0
        putMark(mark.copy(hasOlder = trimmed || page.hasOlder))
    }

    /** Changes the kept messages [ids]: [change] gives the new one, or null to leave it out. A page asked for before is stale. */
    @Transaction
    suspend fun rewrite(serverId: String, sessionId: String, ids: Collection<Long>, change: (String) -> String?) {
        ids.forEach { id ->
            val now = message(serverId, sessionId, id) ?: return@forEach
            when (val next = change(now)) {
                null -> deleteBetween(serverId, sessionId, id, id)
                now -> Unit
                else -> upsert(listOf(SessionMessageEntity(serverId, sessionId, id, next)))
            }
        }
        val mark = mark(serverId, sessionId) ?: SessionSyncEntity(serverId, sessionId)
        putMark(mark.copy(drops = mark.drops + 1))
    }

    /** Forgets the messages from [fromId] on; the next catch-up asks from before them. */
    @Transaction
    suspend fun dropFrom(serverId: String, sessionId: String, fromId: Long) {
        deleteFrom(serverId, sessionId, fromId)
        val mark = mark(serverId, sessionId) ?: SessionSyncEntity(serverId, sessionId)
        putMark(mark.copy(cursor = mark.cursor?.coerceAtMost(fromId - 1), drops = mark.drops + 1))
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

    /** What the servers do not have, whether it waits or was refused. */
    @Query("SELECT * FROM outbox WHERE onServer = 0 ORDER BY id")
    fun observeUnsent(): Flow<List<OutboxEntity>>

    @Query("SELECT * FROM outbox WHERE failure IS NULL AND onServer = 0 ORDER BY id")
    suspend fun waiting(): List<OutboxEntity>

    @Insert
    suspend fun insert(message: OutboxEntity): Long

    @Query(
        "SELECT id FROM outbox WHERE serverId = :serverId AND sessionId = :sessionId " +
            "AND clientMessageId IN (:clientMessageIds)",
    )
    suspend fun idsOf(serverId: String, sessionId: String, clientMessageIds: Collection<String>): List<Long>

    @Query("DELETE FROM outbox WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("UPDATE outbox SET failure = :errorClass WHERE id = :id")
    suspend fun fail(id: Long, errorClass: String)

    @Query("UPDATE outbox SET failure = NULL WHERE id = :id")
    suspend fun retry(id: Long)

    @Query("DELETE FROM outbox WHERE serverId = :serverId")
    suspend fun deleteForServer(serverId: String)

    /** Whether the server has these messages; how many changed. */
    @Query(
        "UPDATE outbox SET onServer = :onServer WHERE serverId = :serverId AND sessionId = :sessionId " +
            "AND clientMessageId IN (:clientMessageIds) AND onServer != :onServer AND failure IS NULL",
    )
    suspend fun setOnServer(serverId: String, sessionId: String, clientMessageIds: Collection<String>, onServer: Boolean): Int

    @Query("UPDATE outbox SET onServer = 0 WHERE serverId = :serverId AND onServer = 1")
    suspend fun returnAll(serverId: String): Int

    @Query("SELECT id FROM outbox WHERE serverId = :serverId AND sessionId = :sessionId AND onServer = 1")
    suspend fun idsOnServer(serverId: String, sessionId: String): List<Long>

    /** The first original stays the one to take back: the texts in between were never sent. */
    @Query(
        "UPDATE outbox SET text = :text, replaces = COALESCE(replaces, clientMessageId), clientMessageId = :clientMessageId, " +
            "onServer = 0 WHERE id = :id",
    )
    suspend fun rewrite(id: Long, text: String, clientMessageId: String): Int

    @Query("UPDATE outbox SET replaces = NULL WHERE id = :id")
    suspend fun replaced(id: Long)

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

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders ORDER BY position, id")
    fun observeFolders(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folder_items")
    fun observeItems(): Flow<List<FolderItemEntity>>

    @Query("SELECT * FROM folders ORDER BY position, id")
    suspend fun folders(): List<FolderEntity>

    @Insert
    suspend fun insert(folder: FolderEntity): Long

    @Upsert
    suspend fun upsert(item: FolderItemEntity)

    @Query("UPDATE folders SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    @Query("UPDATE folders SET folded = :folded WHERE id = :id")
    suspend fun setFolded(id: Long, folded: Boolean)

    @Query("UPDATE folders SET position = :position WHERE id = :id")
    suspend fun setPosition(id: Long, position: Int)

    /** Its items go with it by cascade. */
    @Query("DELETE FROM folders WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM folder_items WHERE serverId = :serverId AND sessionId = :sessionId AND ephemeral = :ephemeral")
    suspend fun takeOut(serverId: String, sessionId: String, ephemeral: Boolean)

    @Query("DELETE FROM folder_items WHERE serverId = :serverId")
    suspend fun takeOutServer(serverId: String)

    @Query("SELECT EXISTS(SELECT 1 FROM servers WHERE id = :serverId)")
    suspend fun knowsServer(serverId: String): Boolean

    /** Nothing happens when the server was forgotten meanwhile. */
    @Transaction
    suspend fun create(name: String, serverId: String, sessionId: String, ephemeral: Boolean) {
        if (!knowsServer(serverId)) return
        val top = folders().firstOrNull()?.position ?: 0
        val id = insert(FolderEntity(name = name, position = top - 1, folded = false))
        upsert(FolderItemEntity(serverId, sessionId, ephemeral, id))
    }

    /** Nothing happens when the folder was deleted or the server forgotten meanwhile. */
    @Transaction
    suspend fun file(serverId: String, sessionId: String, ephemeral: Boolean, folderId: Long) {
        if (knowsServer(serverId) && folders().any { it.id == folderId }) upsert(FolderItemEntity(serverId, sessionId, ephemeral, folderId))
    }

    /** Nothing happens when either folder was deleted meanwhile. */
    @Transaction
    suspend fun moveAbove(id: Long, otherId: Long) {
        val ids = folders().map { it.id }
        if (id == otherId || id !in ids || otherId !in ids) return
        val rest = ids - id
        val at = rest.indexOf(otherId)
        (rest.take(at) + id + rest.drop(at)).forEachIndexed { position, folder -> setPosition(folder, position) }
    }
}

@Dao
interface SmsSubscriptionDao {
    @Query("SELECT * FROM sms_subscriptions ORDER BY until, sessionId")
    fun observe(): Flow<List<SmsSubscriptionEntity>>

    @Query("SELECT * FROM sms_subscriptions ORDER BY until, sessionId")
    suspend fun all(): List<SmsSubscriptionEntity>

    @Upsert
    suspend fun put(subscription: SmsSubscriptionEntity)

    /** Its waiting SMS and its turns go with it by cascade. */
    @Query("DELETE FROM sms_subscriptions WHERE serverId = :serverId AND sessionId = :sessionId")
    suspend fun remove(serverId: String, sessionId: String)

    @Query("DELETE FROM sms_subscriptions WHERE serverId = :serverId")
    suspend fun removeForServer(serverId: String)

    @Insert
    suspend fun hold(sms: WaitingSmsEntity)

    @Query("SELECT * FROM sms_waiting WHERE serverId = :serverId AND sessionId = :sessionId ORDER BY id")
    suspend fun waiting(serverId: String, sessionId: String): List<WaitingSmsEntity>

    @Query("DELETE FROM sms_waiting WHERE serverId = :serverId AND sessionId = :sessionId")
    suspend fun dropWaiting(serverId: String, sessionId: String)

    @Query("DELETE FROM sms_waiting WHERE id IN (:ids)")
    suspend fun delivered(ids: List<Long>)

    @Insert
    suspend fun addTurn(turn: SmsTurnEntity)

    @Query("SELECT at FROM sms_turns WHERE serverId = :serverId AND sessionId = :sessionId AND at > :since ORDER BY at")
    suspend fun turns(serverId: String, sessionId: String, since: Long): List<Long>

    @Query("DELETE FROM sms_turns WHERE at < :before")
    suspend fun forgetTurns(before: Long)
}
