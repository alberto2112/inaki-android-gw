package dev.inaki.app.ui.sessions

import dev.inaki.app.data.folders.FolderBook
import dev.inaki.app.data.folders.FolderItem
import dev.inaki.app.data.folders.SessionFolder
import dev.inaki.app.data.folders.SessionFolderStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Folders kept in memory, with the rules of the real ones. */
class FakeFolders(book: FolderBook = FolderBook()) : SessionFolderStore {
    val book = MutableStateFlow(book)
    override fun observe() = book

    override suspend fun create(name: String, first: FolderItem) = book.update {
        it.folders.firstOrNull { f -> f.name == name }?.let { there -> return@update it.copy(filed = it.filed + (first to there.id)) }
        val id = (it.folders.maxOfOrNull { f -> f.id } ?: 0) + 1
        FolderBook(listOf(SessionFolder(id, name)) + it.folders, it.filed + (first to id))
    }

    override suspend fun rename(folderId: Long, name: String) {
        if (book.value.folders.none { it.name == name }) edit(folderId) { it.copy(name = name) }
    }

    override suspend fun setFolded(folderId: Long, folded: Boolean) = edit(folderId) { it.copy(folded = folded) }

    override suspend fun move(item: FolderItem, folderId: Long?) =
        book.update { it.copy(filed = if (folderId == null) it.filed - item else it.filed + (item to folderId)) }

    override suspend fun moveAbove(folderId: Long, otherId: Long) = book.update {
        val moved = it.folders.first { f -> f.id == folderId }
        val rest = it.folders - moved
        val at = rest.indexOfFirst { f -> f.id == otherId }
        it.copy(folders = rest.take(at) + moved + rest.drop(at))
    }

    override suspend fun delete(folderId: Long) =
        book.update { FolderBook(it.folders.filter { f -> f.id != folderId }, it.filed.filterValues { id -> id != folderId }) }

    private fun edit(id: Long, change: (SessionFolder) -> SessionFolder) =
        book.update { it.copy(folders = it.folders.map { f -> if (f.id == id) change(f) else f }) }
}
