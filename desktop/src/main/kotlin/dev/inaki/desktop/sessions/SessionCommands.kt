package dev.inaki.desktop.sessions

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.inaki.app.ui.sessions.EphemeralRow
import dev.inaki.app.ui.sessions.ListEntry
import dev.inaki.app.ui.sessions.SessionRow
import dev.inaki.app.ui.sessions.SessionsUiState
import dev.inaki.app.ui.sessions.SessionsViewModel
import dev.inaki.app.ui.sessions.shownFolders

/** What the menu of the app and its keys do with the sessions, wherever the person is. On the main thread. */
internal class SessionCommands(
    private val viewModel: SessionsViewModel,
    private val chosen: () -> Pair<String, String>?,
    private val onChoose: (Pair<String, String>?) -> Unit,
    /** Whether they may be shown now, and the way to do it. */
    private val mayShow: () -> Boolean,
    private val onShow: () -> Unit,
) {
    enum class Ask { NEW, NEW_EPHEMERAL, SEARCH }

    /** What the list has to open for the person to go on, until it does. */
    var asked by mutableStateOf<Ask?>(null)

    /** What is on the right, which a search may leave out of the list. */
    class Open(
        val entry: ListEntry,
        /** Asks whether to delete it, or to close an ephemeral. */
        val askDelete: () -> Unit,
        /** Whether that question is there. */
        val asking: () -> Boolean,
    )

    var onScreen: Open? = null

    /** A picture, or a question of the library, is over everything. */
    var covered = false

    /** The one last gone to from here, for the list to show it, until it does. */
    var reached by mutableStateOf<Pair<String, String>?>(null)

    private val state get() = viewModel.state.value

    /** Nothing waits for an answer: what is behind a dialog is not to be changed. */
    val nothingAsked get() = !covered && state.menu == null && state.renaming == null && onScreen?.asking?.invoke() != true

    private val free get() = mayShow() && nothingAsked

    val canShow get() = free

    fun show() = onShow()

    val canCreate get() = free && !state.creating && state.newSession.choices.isNotEmpty()

    /** Starts one at once with the only agent there is, or asks with which. */
    fun create(ephemeral: Boolean = false) {
        show()
        val only = state.newSession.choices.singleOrNull()
        if (only != null) viewModel.create(only, ephemeral) else asked = if (ephemeral) Ask.NEW_EPHEMERAL else Ask.NEW
    }

    fun search() {
        show()
        asked = Ask.SEARCH
    }

    private val here: ListEntry? get() = onScreen?.entry?.takeIf { free && it.key == chosen() }

    /** The session on screen, when something can be done with it. */
    val open: SessionRow? get() = (here as? ListEntry.Persistent)?.row?.let { state.row(it.key) ?: it }

    /** The ephemeral on screen, in the same way. */
    val ephemeral: EphemeralRow? get() = (here as? ListEntry.Temporary)?.row

    val canDelete get() = here != null

    /** What is on screen, when it can be in a folder. */
    val movable: ListEntry? get() = here?.takeUnless { it is ListEntry.Persistent && it.inbox }

    /** The session on screen, when it can have a name: the inbox has its own. */
    val named: SessionRow? get() = open?.takeUnless(state::isInbox)

    fun toggleUnread(row: SessionRow) {
        // Left open, what comes next would mark it read again.
        if (row.key == chosen() && !row.shownUnread) onChoose(null)
        viewModel.toggleUnread(row)
    }

    fun rename(row: SessionRow) = viewModel.askRename(row)

    fun move(entry: ListEntry) = viewModel.askFolder(entry, state)

    /** It asks before. */
    fun delete() {
        onScreen?.askDelete?.invoke()
    }

    fun canStep(by: Int) = free && state.beside(chosen(), by) != null

    /** Goes to the session above ([by] is -1) or below (1) in the list. */
    fun step(by: Int) {
        val next = state.beside(chosen(), by) ?: return
        show()
        onChoose(next.key)
        reached = next.key
    }
}

/** What is [by] places from [key] among what the list shows, or the first of it with none chosen. */
internal fun SessionsUiState.beside(key: Pair<String, String>?, by: Int): ListEntry? {
    val shown = pinned + shownFolders.filterNot { it.folded }.flatMap { it.entries } + loose
    val all = pinned + folders.flatMap { it.entries } + loose
    val here = all.indexOfFirst { it.key == key }
    if (here < 0) return shown.firstOrNull()
    // One in a folder that is folded or hidden is not in sight, but has its place.
    return if (by < 0) all.take(here).lastOrNull { it in shown } else all.drop(here + 1).firstOrNull { it in shown }
}
