package dev.inaki.app.ui.sessions

import dev.inaki.app.data.folders.FolderBook
import dev.inaki.app.data.folders.FolderItem

/** What the list's menus and their dialogs are about (session-folders S6). */
sealed interface ListMenu {
    /** A long press on a session; [row] is null for an ephemeral, which can only be moved. */
    data class Session(val item: FolderItem, val title: String?, val row: SessionRow?) : ListMenu

    /** Choosing the folder of a session. */
    data class Move(val item: FolderItem, val title: String?) : ListMenu

    /** Naming a new folder, which gets [item]. */
    data class NewFolder(val item: FolderItem) : ListMenu

    data class Folder(val folderId: Long) : ListMenu

    data class RenameFolder(val folderId: Long) : ListMenu

    data class DeleteFolder(val folderId: Long) : ListMenu
}

/** A folder as the list on screen shows it: only what belongs to the tab (session-folders S3). */
data class FolderGroup(
    val id: Long,
    val name: String,
    val folded: Boolean,
    /** Its sessions on screen, newest first. */
    val entries: List<ListEntry>,
    /** Every session it holds, those of other tabs included. */
    val total: Int,
) {
    /** Unread messages the server confirmed: the badge. */
    val unread: Int get() = entries.sumOf { (it as? ListEntry.Persistent)?.row?.unread ?: 0 }

    /** Something in it is shown unread, even when only a mark says so. */
    val shownUnread: Boolean get() = entries.any { it.shownUnread }

    val working: Boolean get() = entries.any { it is ListEntry.Persistent && it.row.working }

    /** What it names while folded: the newest unread session, else the newest one. */
    val headline: ListEntry? get() = entries.firstOrNull { it.shownUnread } ?: entries.firstOrNull()
}

/** The folders the list shows: with the read ones hidden, only those with something unread. */
val SessionsUiState.shownFolders: List<FolderGroup>
    get() = if (readFoldersHidden) folders.filter { it.shownUnread } else folders

/** How many folders of the tab have nothing unread: what the line under the folders hides. */
val SessionsUiState.readFolders: Int get() = folders.count { !it.shownUnread }

/** The folder shown right above another on this tab; null for the first one. */
fun SessionsUiState.folderAbove(folderId: Long): FolderGroup? =
    shownFolders.let { shown -> shown.getOrNull(shown.indexOfFirst { it.id == folderId } - 1) }

/** What tells one row of the list from another. */
val ListEntry.listKey: String
    get() = when (this) {
        is ListEntry.Persistent -> "${if (inbox) "inbox/" else ""}${row.serverId}/${row.sessionId}"
        is ListEntry.Temporary -> "eph/${row.serverId}/${row.ephId}"
    }

val ListEntry.shownUnread: Boolean get() = this is ListEntry.Persistent && row.shownUnread

val SessionRow.folderItem get() = FolderItem(serverId, sessionId)

val EphemeralRow.folderItem get() = FolderItem(serverId, ephId, ephemeral = true)

/** The rows filed in no folder. The inbox is never in one (session-folders S4). */
fun SessionSections.unfiled(book: FolderBook): SessionSections = copy(
    persistent = persistent.filter { book.folderOf(it.folderItem) == null },
    ephemeral = ephemeral.filter { book.folderOf(it.folderItem) == null },
)

/**
 * The folders with something among these rows, in the person's order. [totals] counts every
 * session of each folder; with [empties], a folder that holds none is listed too, so that it can
 * still be renamed or deleted.
 */
fun SessionSections.folderGroups(book: FolderBook, totals: Map<Long, Int>, empties: Boolean): List<FolderGroup> {
    val inside = copy(inbox = emptyList()).byDate().groupBy { entry ->
        book.folderOf(
            when (entry) {
                is ListEntry.Persistent -> entry.row.folderItem
                is ListEntry.Temporary -> entry.row.folderItem
            },
        )?.id
    }
    return book.folders.mapNotNull { folder ->
        val entries = inside[folder.id].orEmpty()
        val total = totals[folder.id] ?: 0
        if (entries.isEmpty() && !(empties && total == 0)) null
        else FolderGroup(folder.id, folder.name, folder.folded, entries, total)
    }
}
