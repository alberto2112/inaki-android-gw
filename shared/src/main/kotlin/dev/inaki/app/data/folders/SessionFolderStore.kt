package dev.inaki.app.data.folders

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** A folder of the sessions list. Its fold is only of this device (folder-sync S1). */
data class SessionFolder(val id: Long, val name: String, val folded: Boolean = false)

/** What a folder holds: a session of a server, or an ephemeral of this device. */
data class FolderItem(val serverId: String, val sessionId: String, val ephemeral: Boolean = false)

/** Every folder, in the person's order, and the folder each filed session is in. */
data class FolderBook(
    val folders: List<SessionFolder> = emptyList(),
    val filed: Map<FolderItem, Long> = emptyMap(),
) {
    fun folderOf(item: FolderItem): SessionFolder? = filed[item]?.let { id -> folders.firstOrNull { it.id == id } }
}

/** The folders of the sessions list, the same on every device of the person. Two never have the same name. */
interface SessionFolderStore {
    fun observe(): Flow<FolderBook>

    /** A new folder above the others, unfolded, with [first] already in it; or [first] in the one with that name. */
    suspend fun create(name: String, first: FolderItem)

    /** Nothing happens when another folder has that name. */
    suspend fun rename(folderId: Long, name: String)

    suspend fun setFolded(folderId: Long, folded: Boolean)

    /** Files [item] in a folder, taking it out of the one it was in; null takes it out of any. */
    suspend fun move(item: FolderItem, folderId: Long?)

    /** Puts the folder right above another one; the rest keep their order. */
    suspend fun moveAbove(folderId: Long, otherId: Long)

    /** The folder goes; its sessions stay, filed nowhere. */
    suspend fun delete(folderId: Long)
}

/** No folders, for a screen that has nowhere to keep them. */
object NoFolders : SessionFolderStore {
    override fun observe(): Flow<FolderBook> = flowOf(FolderBook())
    override suspend fun create(name: String, first: FolderItem) = Unit
    override suspend fun rename(folderId: Long, name: String) = Unit
    override suspend fun setFolded(folderId: Long, folded: Boolean) = Unit
    override suspend fun move(item: FolderItem, folderId: Long?) = Unit
    override suspend fun moveAbove(folderId: Long, otherId: Long) = Unit
    override suspend fun delete(folderId: Long) = Unit
}
