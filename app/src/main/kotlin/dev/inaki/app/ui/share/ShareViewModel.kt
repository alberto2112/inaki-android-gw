package dev.inaki.app.ui.share

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.app.ui.sessions.SessionFilter
import dev.inaki.app.ui.sessions.SessionSections
import dev.inaki.app.ui.sessions.sessionSections
import dev.inaki.core.ephemeral.Ephemeral
import dev.inaki.core.servers.CachedSession
import dev.inaki.core.servers.ServerResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ShareState(
    val content: SharedContent,
    val comment: String = "",
    /** Where it can go: the sessions screen's rows, newest first. */
    val sections: SessionSections = SessionSections(emptyList(), emptyList()),
    /** Paired servers with agents: where a new session can start. */
    val targets: List<ServerView> = emptyList(),
    val selected: ShareTarget? = null,
    /** Files over the upload limit, by name: they cannot be sent (RF-I8). */
    val tooLarge: List<String> = emptyList(),
    val busy: Boolean = false,
    val createFailed: Boolean = false,
    /** Where the share went: the screen opens that chat once. */
    val opened: ShareTarget? = null,
) {
    val canSend: Boolean get() = selected != null && !busy && tooLarge.isEmpty() && !content.isEmpty
}

/**
 * Mockup "Compartir" (RF-I6): another app shared text or files; the person adds an optional
 * comment and picks a session, or a new one. The chat that opens sends it, like anything
 * written there.
 */
class ShareViewModel(
    content: SharedContent,
    servers: Flow<List<ServerView>?>,
    sessions: Flow<List<CachedSession>>,
    ephemerals: Flow<List<Ephemeral>>,
    private val createSession: suspend (serverId: String, agentId: String) -> ServerResult<CachedSession>,
    private val newEphemeral: suspend (serverId: String, agentId: String) -> Ephemeral,
    private val handoffs: ShareHandoffs,
) : ViewModel() {
    private val controls = MutableStateFlow(
        ShareState(content, tooLarge = content.files.filter { (it.size ?: 0) > MAX_UPLOAD_BYTES }.map { it.name }),
    )

    val state: StateFlow<ShareState> = combine(servers, sessions, ephemerals, controls) { servers, sessions, ephemerals, controls ->
        val loaded = servers.orEmpty()
        controls.copy(
            sections = sessionSections(sessions, loaded, SessionFilter.ALL, "", ephemerals),
            targets = loaded.filter { it.server.pairing != null && it.agents.isNotEmpty() },
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, controls.value)

    fun setComment(text: String) = controls.update { it.copy(comment = text) }

    fun select(target: ShareTarget) = controls.update { it.copy(selected = target, createFailed = false) }

    fun send() {
        val current = state.value
        val target = current.selected ?: return
        if (!current.canSend) return
        controls.update { it.copy(busy = true, createFailed = false) }
        viewModelScope.launch {
            val resolved = resolve(target)
            if (resolved == null) {
                controls.update { it.copy(busy = false, createFailed = true) }
                return@launch
            }
            val text = listOf(current.comment, current.content.text.orEmpty()).map { it.trim() }.filter { it.isNotEmpty() }
            handoffs.put(Handoff(resolved, text.joinToString("\n\n"), current.content.files))
            controls.update { it.copy(busy = false, opened = resolved) }
        }
    }

    /** A new session is created only now, so cancelling the share leaves nothing behind. */
    private suspend fun resolve(target: ShareTarget): ShareTarget? = when (target) {
        is ShareTarget.New -> if (target.ephemeral) {
            val created = newEphemeral(target.serverId, target.agentId)
            ShareTarget.Ephemeral(created.serverId, created.ephId)
        } else {
            when (val result = createSession(target.serverId, target.agentId)) {
                is ServerResult.Ok -> ShareTarget.Session(result.value.serverId, result.value.session.id, result.value.session.title)
                is ServerResult.Err -> null
            }
        }
        else -> target
    }

    companion object {
        /** The server's default `max_upload_mb` (`config.py`); the server checks again. */
        const val MAX_UPLOAD_BYTES = 50L * 1024 * 1024
    }
}
