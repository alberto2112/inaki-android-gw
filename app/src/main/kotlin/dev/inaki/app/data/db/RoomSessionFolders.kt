package dev.inaki.app.data.db

import dev.inaki.app.data.folders.FolderBook
import dev.inaki.app.data.folders.FolderItem
import dev.inaki.app.data.folders.SessionFolder
import dev.inaki.app.data.folders.SessionFolderStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * [SessionFolderStore] on the encrypted Room database. What is filed has a table of its own: a
 * sync rewrites a server's cached sessions, and would take a column of theirs with it.
 */
class RoomSessionFolders(db: InakiDatabase) : SessionFolderStore {
    private val dao = db.folderDao()

    override fun observe(): Flow<FolderBook> = combine(dao.observeFolders(), dao.observeItems()) { folders, items ->
        FolderBook(
            folders.map { SessionFolder(it.id, it.name, it.folded) },
            items.associate { FolderItem(it.serverId, it.sessionId, it.ephemeral) to it.folderId },
        )
    }

    override suspend fun create(name: String, first: FolderItem) = dao.create(name, first.serverId, first.sessionId, first.ephemeral)

    override suspend fun rename(folderId: Long, name: String) = dao.rename(folderId, name)

    override suspend fun setFolded(folderId: Long, folded: Boolean) = dao.setFolded(folderId, folded)

    override suspend fun move(item: FolderItem, folderId: Long?) =
        if (folderId == null) dao.takeOut(item.serverId, item.sessionId, item.ephemeral)
        else dao.file(item.serverId, item.sessionId, item.ephemeral, folderId)

    override suspend fun moveAbove(folderId: Long, otherId: Long) = dao.moveAbove(folderId, otherId)

    override suspend fun delete(folderId: Long) = dao.delete(folderId)
}
