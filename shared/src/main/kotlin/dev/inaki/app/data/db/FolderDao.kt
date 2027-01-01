package dev.inaki.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import dev.inaki.core.api.RemoteFolder
import dev.inaki.core.servers.PendingFolder.Action
import kotlinx.coroutines.flow.Flow

/**
 * The folders of the sessions list (folder-sync). What is shown is in `folders` and `folder_items`.
 * A folder with sessions of several servers has a copy on each, all with its name: `folder_copies`
 * keeps them as they will be once what waits in `pending_folders` and `pending_filings` is sent.
 *
 * Whatever is done here returns the servers that have something to hear.
 */
@Dao
interface FolderDao {
    /** By name when the position is the same, as the servers do: every device shows one order. */
    @Query("SELECT * FROM folders ORDER BY position, name, id")
    fun observeFolders(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folder_items")
    fun observeItems(): Flow<List<FolderItemEntity>>

    @Query("SELECT * FROM folders ORDER BY position, name, id")
    suspend fun folders(): List<FolderEntity>

    @Query("UPDATE folders SET folded = :folded WHERE id = :id")
    suspend fun setFolded(id: Long, folded: Boolean)

    @Query("SELECT EXISTS(SELECT 1 FROM servers WHERE id = :serverId)")
    suspend fun knowsServer(serverId: String): Boolean

    /**
     * Puts something in a folder with that name: a new one above the others, or the one there is.
     * Nothing happens when the server was forgotten meanwhile. [newId] makes the id of a folder on
     * a server.
     */
    @Transaction
    suspend fun create(name: String, serverId: String, sessionId: String, ephemeral: Boolean, newId: () -> String): Set<String> {
        if (!knowsServer(serverId)) return emptySet()
        val folders = folders()
        val id = folders.firstOrNull { it.name == name }?.id
            ?: insert(FolderEntity(name = name, position = folders.firstOrNull()?.let { it.position - GAP } ?: 0, folded = false))
        return file(serverId, sessionId, ephemeral, id, newId)
    }

    /** Files it in a folder, or in none. Nothing happens when the folder or the server is gone. */
    @Transaction
    suspend fun file(serverId: String, sessionId: String, ephemeral: Boolean, folderId: Long?, newId: () -> String): Set<String> {
        if (!knowsServer(serverId) || folderOf(serverId, sessionId, ephemeral) == folderId) return emptySet()
        if (folderId == null) {
            takeOut(serverId, sessionId, ephemeral)
        } else {
            val folder = folders().firstOrNull { it.id == folderId } ?: return emptySet()
            upsert(FolderItemEntity(serverId, sessionId, ephemeral, folderId))
            if (!ephemeral && copiesOf(folderId).none { it.serverId == serverId }) {
                val remoteId = newId()
                upsert(FolderCopyEntity(serverId, remoteId, folderId, folder.name, folder.position))
                upsert(PendingFolderEntity(serverId, remoteId, Action.CREATE, folder.name, folder.position, edited = false))
            }
        }
        // The servers know nothing of the ephemerals.
        if (ephemeral) return emptySet()
        upsert(PendingFilingEntity(serverId, sessionId, folderId))
        return setOf(serverId)
    }

    /** Nothing happens when another folder has that name. */
    @Transaction
    suspend fun rename(id: Long, name: String): Set<String> {
        val folders = folders()
        if (folders.none { it.id == id } || folders.any { it.name == name }) return emptySet()
        setName(id, name)
        return change(id, name = name)
    }

    /** Puts it right above another one. Nothing happens when either was deleted meanwhile. */
    @Transaction
    suspend fun moveAbove(id: Long, otherId: Long): Set<String> {
        val folders = folders()
        val moved = folders.firstOrNull { it.id == id } ?: return emptySet()
        val rest = folders - moved
        val at = rest.indexOfFirst { it.id == otherId }
        if (at < 0) return emptySet()
        val below = rest[at].position
        val above = rest.getOrNull(at - 1)?.position ?: (below - 2 * GAP)
        // Only this folder changes, so that moves made on other devices meanwhile still count.
        if (below - above >= 2) return place(moved, above + (below - above) / 2)
        return (rest.take(at) + moved + rest.drop(at)).flatMapIndexed { i, folder -> place(folder, i * GAP) }.toSet()
    }

    /** The folder goes from every server; what was in it is in none. */
    @Transaction
    suspend fun remove(id: Long): Set<String> {
        val copies = copiesOf(id)
        copies.forEach { upsert(PendingFolderEntity(it.serverId, it.remoteId, Action.DELETE, null, null, edited = false)) }
        // What was on its way here must not go back to the folder it was in before.
        unfilePending(id)
        delete(id)
        return copies.map { it.serverId }.toSet()
    }

    /** That session or ephemeral no longer exists. */
    @Transaction
    suspend fun forget(serverId: String, sessionId: String, ephemeral: Boolean) {
        takeOut(serverId, sessionId, ephemeral)
        if (!ephemeral) dropFiling(serverId, sessionId)
    }

    /** Another account on that server: nothing of the previous one is kept or sent. */
    @Transaction
    suspend fun forgetServer(serverId: String) {
        takeOutServer(serverId)
        dropCopies(serverId)
        dropPendingFolders(serverId)
        dropPendingFilings(serverId)
    }

    /**
     * Makes [remote] all that server has, with what still waits on top. Folders with the same name
     * are one. One renamed on the server keeps its fold and its ephemerals; one that is on no
     * server any more goes, and its ephemerals go back to the list.
     */
    @Transaction
    suspend fun take(serverId: String, remote: List<RemoteFolder>) {
        if (!knowsServer(serverId)) return
        // Made by a try whose answer was lost: if it is not there the next time, somebody deleted it.
        for (new in pendingFolders(serverId).filter { it.action == Action.CREATE }) {
            remote.firstOrNull { it.id == new.remoteId }?.let { settle(new, it) }
        }
        val waiting = pendingFolders(serverId).associateBy { it.remoteId }
        val (before, others) = copies().partition { it.serverId == serverId }
        val linked = before.associate { it.remoteId to it.folderId }

        val kept = remote.filter { waiting[it.id]?.action != Action.DELETE }
        val known = kept.map { folder ->
            val change = waiting[folder.id]?.takeIf { it.action == Action.CHANGE }
            Stated(folder.id, change?.name ?: folder.name, change?.position ?: folder.position)
        }
        val unsent = before
            .filter { waiting[it.remoteId]?.action == Action.CREATE }
            .map { Stated(it.remoteId, it.name, it.position) }
        val stated = known + unsent

        val folders = folders().associateByTo(mutableMapOf()) { it.id }
        val names = (stated.map { linked[it.id] to it.name } + others.map { it.folderId to it.name }).groupBy({ it.first }, { it.second })
        for ((id, name) in renames(folders.values, names)) {
            setName(id, name)
            folders[id] = folders.getValue(id).copy(name = name)
        }

        dropCopies(serverId)
        val now = mutableMapOf<String, Long>()
        for (folder in stated) {
            val id = folders.values.firstOrNull { it.name == folder.name }?.id ?: run {
                val new = FolderEntity(name = folder.name, position = folder.position, folded = folders[linked[folder.id]]?.folded ?: false)
                insert(new).also { folders[it] = new.copy(id = it) }
            }
            now[folder.id] = id
            upsert(FolderCopyEntity(serverId, folder.id, id, folder.name, folder.position))
        }
        // What waits to be filed goes where the folder it was for went.
        val went = before.associate { it.folderId to now[it.remoteId] }
        for (filing in pendingFilings(serverId)) {
            went[filing.folderId]?.takeIf { it != filing.folderId }?.let { upsert(filing.copy(folderId = it)) }
        }
        before.groupBy { it.folderId }.forEach { (id, copies) -> leave(id, copies.firstNotNullOfOrNull { now[it.remoteId] }) }

        copies().groupBy { it.folderId }.forEach { (id, copies) -> setPosition(id, copies.minOf { it.position }) }

        dropLostFilings(serverId)
        takeOutSessions(serverId)
        for (folder in kept) {
            folder.sessions.forEach { upsert(FolderItemEntity(serverId, it, ephemeral = false, folderId = now.getValue(folder.id))) }
        }
        for (filing in pendingFilings(serverId)) {
            if (filing.folderId == null) takeOut(serverId, filing.sessionId, ephemeral = false)
            else upsert(FolderItemEntity(serverId, filing.sessionId, ephemeral = false, folderId = filing.folderId))
        }
    }

    /** See [dev.inaki.core.servers.FolderCopies.settle]. */
    @Transaction
    suspend fun settle(sent: PendingFolderEntity, created: RemoteFolder?) {
        val now = pendingFolder(sent.serverId, sent.remoteId) ?: return
        if (sent.action != Action.CREATE || created == null) {
            if (now == sent) dropPendingFolder(sent.serverId, sent.remoteId)
            return
        }
        // Deleted meanwhile: that is what is left to say.
        if (now.action != Action.CREATE) return
        dropPendingFolder(sent.serverId, sent.remoteId)
        val copy = copies().firstOrNull { it.serverId == sent.serverId && it.remoteId == sent.remoteId } ?: return
        val same = created.id == sent.remoteId
        // What was asked after the server made it, this time or in an earlier try nobody heard of.
        val edited = now != sent || (sent.edited && same)
        val name = now.name.takeIf { edited && it != created.name }
        val position = now.position.takeIf { edited && it != created.position }
        if (!same) {
            dropCopy(copy.serverId, copy.remoteId)
            val previous = copies().firstOrNull { it.serverId == copy.serverId && it.remoteId == created.id }
            upsert(copy.copy(remoteId = created.id, position = position ?: created.position))
            previous?.let { leave(it.folderId, copy.folderId) }
        }
        if ((name != null || position != null) && pendingFolder(sent.serverId, created.id) == null) {
            upsert(PendingFolderEntity(sent.serverId, created.id, Action.CHANGE, name, position, edited = false))
        }
    }

    @Query("SELECT * FROM pending_folders WHERE serverId = :serverId ORDER BY rowid")
    suspend fun pendingFolders(serverId: String): List<PendingFolderEntity>

    @Query("SELECT * FROM pending_filings WHERE serverId = :serverId ORDER BY rowid")
    suspend fun pendingFilings(serverId: String): List<PendingFilingEntity>

    /** What waits to be filed, with the id of each folder on that server; not in one still to be made there. */
    @Query(
        "SELECT p.sessionId, p.folderId, MIN(c.remoteId) AS remoteId FROM pending_filings p " +
            "LEFT JOIN folder_copies c ON c.folderId = p.folderId AND c.serverId = p.serverId " +
            "WHERE p.serverId = :serverId AND NOT EXISTS (SELECT 1 FROM pending_folders f " +
            "WHERE f.serverId = c.serverId AND f.remoteId = c.remoteId AND f.`action` = 'CREATE') GROUP BY p.sessionId, p.folderId HAVING p.folderId IS NULL OR remoteId IS NOT NULL",
    )
    suspend fun filingsToSend(serverId: String): List<FilingToSend>

    /** Dropped only if it is still that folder. */
    @Query("DELETE FROM pending_filings WHERE serverId = :serverId AND sessionId = :sessionId AND folderId IS :folderId")
    suspend fun settleFiling(serverId: String, sessionId: String, folderId: Long?)

    // --- the steps of the above, never called alone ------------------------------------------

    private suspend fun place(folder: FolderEntity, position: Int): Set<String> {
        if (folder.position == position) return emptySet()
        setPosition(folder.id, position)
        return change(folder.id, position = position)
    }

    /** Leaves a change for every server with that folder. */
    private suspend fun change(id: Long, name: String? = null, position: Int? = null): Set<String> {
        val copies = copiesOf(id)
        for (copy in copies) {
            upsert(copy.copy(name = name ?: copy.name, position = position ?: copy.position))
            val waiting = pendingFolder(copy.serverId, copy.remoteId)
            upsert(
                waiting?.copy(name = name ?: waiting.name, position = position ?: waiting.position, edited = waiting.action == Action.CREATE)
                    ?: PendingFolderEntity(copy.serverId, copy.remoteId, Action.CHANGE, name, position, edited = false),
            )
        }
        return copies.map { it.serverId }.toSet()
    }

    /** A folder with no copy left goes; what it still holds passes to [heir], if its copy went there. */
    private suspend fun leave(id: Long, heir: Long?) {
        if (id == heir || copiesOf(id).isNotEmpty()) return
        if (heir != null) {
            passItems(id, heir)
            passFilings(id, heir)
        }
        delete(id)
    }

    @Insert
    suspend fun insert(folder: FolderEntity): Long

    @Upsert
    suspend fun upsert(item: FolderItemEntity)

    @Upsert
    suspend fun upsert(copy: FolderCopyEntity)

    @Upsert
    suspend fun upsert(pending: PendingFolderEntity)

    @Upsert
    suspend fun upsert(pending: PendingFilingEntity)

    @Query("UPDATE folders SET name = :name WHERE id = :id")
    suspend fun setName(id: Long, name: String)

    @Query("UPDATE folders SET position = :position WHERE id = :id")
    suspend fun setPosition(id: Long, position: Int)

    /** Its items, its copies and what was to be filed in it go with it by cascade. */
    @Query("DELETE FROM folders WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT folderId FROM folder_items WHERE serverId = :serverId AND sessionId = :sessionId AND ephemeral = :ephemeral")
    suspend fun folderOf(serverId: String, sessionId: String, ephemeral: Boolean): Long?

    @Query("DELETE FROM folder_items WHERE serverId = :serverId AND sessionId = :sessionId AND ephemeral = :ephemeral")
    suspend fun takeOut(serverId: String, sessionId: String, ephemeral: Boolean)

    @Query("DELETE FROM folder_items WHERE serverId = :serverId AND ephemeral = 0")
    suspend fun takeOutSessions(serverId: String)

    @Query("DELETE FROM folder_items WHERE serverId = :serverId")
    suspend fun takeOutServer(serverId: String)

    @Query("UPDATE folder_items SET folderId = :heir WHERE folderId = :id")
    suspend fun passItems(id: Long, heir: Long)

    @Query("SELECT * FROM folder_copies ORDER BY serverId, remoteId")
    suspend fun copies(): List<FolderCopyEntity>

    @Query("SELECT * FROM folder_copies WHERE folderId = :folderId")
    suspend fun copiesOf(folderId: Long): List<FolderCopyEntity>

    @Query("DELETE FROM folder_copies WHERE serverId = :serverId AND remoteId = :remoteId")
    suspend fun dropCopy(serverId: String, remoteId: String)

    @Query("DELETE FROM folder_copies WHERE serverId = :serverId")
    suspend fun dropCopies(serverId: String)

    @Query("SELECT * FROM pending_folders WHERE serverId = :serverId AND remoteId = :remoteId")
    suspend fun pendingFolder(serverId: String, remoteId: String): PendingFolderEntity?

    @Query("DELETE FROM pending_folders WHERE serverId = :serverId AND remoteId = :remoteId")
    suspend fun dropPendingFolder(serverId: String, remoteId: String)

    @Query("DELETE FROM pending_folders WHERE serverId = :serverId")
    suspend fun dropPendingFolders(serverId: String)

    @Query("UPDATE pending_filings SET folderId = NULL WHERE folderId = :folderId")
    suspend fun unfilePending(folderId: Long)

    @Query("UPDATE pending_filings SET folderId = :heir WHERE folderId = :id")
    suspend fun passFilings(id: Long, heir: Long)

    @Query("DELETE FROM pending_filings WHERE serverId = :serverId AND sessionId = :sessionId")
    suspend fun dropFiling(serverId: String, sessionId: String)

    @Query("DELETE FROM pending_filings WHERE serverId = :serverId")
    suspend fun dropPendingFilings(serverId: String)

    /** Filed in a folder that server no longer has: what was deleted elsewhere does not come back. */
    @Query(
        "DELETE FROM pending_filings WHERE serverId = :serverId AND folderId IS NOT NULL " +
            "AND folderId NOT IN (SELECT folderId FROM folder_copies WHERE serverId = :serverId)",
    )
    suspend fun dropLostFilings(serverId: String)

    companion object {
        /** Between two folders, so that another can go in the middle without moving them. */
        const val GAP = 1024
    }
}

data class FilingToSend(val sessionId: String, val folderId: Long?, val remoteId: String?)

/** A folder of a server as it will be once what waits is sent. */
private class Stated(val id: String, val name: String, val position: Int)

/**
 * The folders that take another name: those whose copies ([names], by folder) all have one that is
 * not theirs, unless another folder ends up with it. Then they are not renamed: their copies join it.
 */
private fun renames(folders: Collection<FolderEntity>, names: Map<Long?, List<String>>): Map<Long, String> {
    val renamed = folders.mapNotNull { folder ->
        names[folder.id]?.distinct()?.singleOrNull()?.takeIf { it != folder.name }?.let { folder.id to it }
    }.toMap(mutableMapOf())
    while (true) {
        val joined = folders.groupBy { renamed[it.id] ?: it.name }.values
            .flatMap { same -> same.sortedBy { it.id in renamed }.drop(1) }
            .filter { it.id in renamed }
        if (joined.isEmpty()) return renamed
        joined.forEach { renamed -= it.id }
    }
}
