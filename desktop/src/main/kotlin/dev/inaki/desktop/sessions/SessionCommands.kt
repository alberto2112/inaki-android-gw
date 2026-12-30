package dev.inaki.desktop.sessions

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.inaki.app.ui.chat.ChatViewModel
import dev.inaki.app.ui.sessions.SessionRow
import dev.inaki.app.ui.sessions.SessionsUiState
import dev.inaki.app.ui.sessions.SessionsViewModel

/** What the menu of the app and its keys do with the sessions, wherever the person is. On the main thread. */
internal class SessionCommands(
    private val viewModel: SessionsViewModel,
    private val chosen: () -> Pair<String, String>?,
    private val onChoose: (Pair<String, String>?) -> Unit,
    /** Whether they may be shown now, and the way to do it. */
    private val mayShow: () -> Boolean,
    private val onShow: () -> Unit,
) {
    enum class Ask { NEW, SEARCH }

    /** What the list has to open for the person to go on, until it does. */
    var asked by mutableStateOf<Ask?>(null)

    /** The one on screen. */
    var conversation: ChatViewModel? = null

    private val state get() = viewModel.state.value

    /** Nothing waits for an answer over them: what is behind a dialog is not to be changed. */
    private val free get() = mayShow() && state.menu == null && state.renaming == null && conversation?.state?.value?.delete == null

    val canShow get() = free

    fun show() = onShow()

    val canCreate get() = free && !state.creating && state.newSession.choices.isNotEmpty()

    /** Starts one at once with the only agent there is, or asks with which. */
    fun create() {
        show()
        val only = state.newSession.choices.singleOrNull()
        if (only != null) viewModel.create(only.key.serverId, only.key.agentId) else asked = Ask.NEW
    }

    fun search() {
        show()
        asked = Ask.SEARCH
    }

    /** The session on screen, when something can be done with it. */
    val open: SessionRow? get() = if (conversation != null && free) state.row(chosen()) else null

    /** The same, when it can have a name and a folder: the inbox has neither. */
    val named: SessionRow? get() = open?.takeUnless(state::isInbox)

    fun toggleUnread(row: SessionRow) {
        // Left open, what comes next would mark it read again.
        if (row.key == chosen() && !row.shownUnread) onChoose(null)
        viewModel.toggleUnread(row)
    }

    fun rename(row: SessionRow) = viewModel.askRename(row)

    fun move(row: SessionRow) = viewModel.askFolder(row, state)

    /** It asks before. */
    fun delete() {
        conversation?.askDelete()
    }

    fun canStep(by: Int) = free && state.beside(chosen(), by) != null

    /** Goes to the session above ([by] is -1) or below (1) in the list. */
    fun step(by: Int) {
        val next = state.beside(chosen(), by) ?: return
        show()
        onChoose(next.key)
    }
}

/** The session [by] places from [key] among the ones the list shows, or the first one with none chosen. */
internal fun SessionsUiState.beside(key: Pair<String, String>?, by: Int): SessionRow? {
    val shown = sections.inbox + folders.filterNot { it.folded }.flatMap { it.rows } + sections.persistent
    val all = sections.inbox + folders.flatMap { it.rows } + sections.persistent
    val here = all.indexOfFirst { it.key == key }
    if (here < 0) return shown.firstOrNull()
    // One in a folded folder is not in sight, but has its place.
    return if (by < 0) all.take(here).lastOrNull { it in shown } else all.drop(here + 1).firstOrNull { it in shown }
}
