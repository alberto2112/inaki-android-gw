package dev.inaki.app.data.db

import dev.inaki.app.data.folders.FolderBook
import dev.inaki.app.data.folders.FolderItem
import dev.inaki.app.data.folders.SessionFolder
import dev.inaki.app.data.folders.SessionFolderStore
import dev.inaki.core.api.RemoteFolder
import dev.inaki.core.servers.FolderCopies
import dev.inaki.core.servers.PendingFiling
import dev.inaki.core.servers.PendingFolder
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.util.UUID

/**
 * [SessionFolderStore] on the encrypted Room database. What is done shows at once and is kept to be
 * sent; [changed] is told which servers have something to hear. What is filed has a table of its
 * own: a sync rewrites a server's cached sessions, and would take a column of theirs with it.
 */
class RoomSessionFolders(db: InakiDaos, private val changed: (serverId: String) -> Unit) : SessionFolderStore {
    private val dao = db.folderDao()

    override fun observe(): Flow<FolderBook> = combine(dao.observeFolders(), dao.observeItems()) { folders, items ->
        FolderBook(
            folders.map { SessionFolder(it.id, it.name, it.folded) },
            items.associate { FolderItem(it.serverId, it.sessionId, it.ephemeral) to it.folderId },
        )
    }

    override suspend fun create(name: String, first: FolderItem) =
        tell(dao.create(name, first.serverId, first.sessionId, first.ephemeral, ::newId))

    override suspend fun rename(folderId: Long, name: String) = tell(dao.rename(folderId, name))

    override suspend fun setFolded(folderId: Long, folded: Boolean) = dao.setFolded(folderId, folded)

    override suspend fun move(item: FolderItem, folderId: Long?) =
        tell(dao.file(item.serverId, item.sessionId, item.ephemeral, folderId, ::newId))

    override suspend fun moveAbove(folderId: Long, otherId: Long) = tell(dao.moveAbove(folderId, otherId))

    override suspend fun delete(folderId: Long) = tell(dao.remove(folderId))

    private fun tell(servers: Set<String>) = servers.forEach(changed)

    private fun newId() = UUID.randomUUID().toString()
}

/** [FolderCopies] on the same tables. */
class RoomFolderCopies(db: InakiDaos) : FolderCopies {
    private val dao = db.folderDao()

    override suspend fun pendingFolders(serverId: String): List<PendingFolder> =
        dao.pendingFolders(serverId).map { PendingFolder(it.serverId, it.remoteId, it.action, it.name, it.position, it.edited) }

    override suspend fun pendingFilings(serverId: String): List<PendingFiling> =
        dao.filingsToSend(serverId).map { PendingFiling(serverId, it.sessionId, it.remoteId, it.folderId) }

    override suspend fun settle(sent: PendingFolder, created: RemoteFolder?) =
        dao.settle(PendingFolderEntity(sent.serverId, sent.id, sent.action, sent.name, sent.position, sent.edited), created)

    override suspend fun settle(sent: PendingFiling) = dao.settleFiling(sent.serverId, sent.sessionId, sent.localFolder)

    override suspend fun take(serverId: String, folders: List<RemoteFolder>) = dao.take(serverId, folders)
}
