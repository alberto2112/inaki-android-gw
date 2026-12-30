package dev.inaki.app.ui.agents

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.inaki.core.api.Agent
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.SendResult
import dev.inaki.core.api.SendState
import dev.inaki.core.api.Session
import dev.inaki.core.servers.CachedSession
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A part of the copy, with the word `/backup export` takes for it (backup-export-screen S4). */
enum class ExportPart(val word: String) {
    SUB_AGENTS("subagentes"),
    EXTENSIONS("extensiones"),
    DATA("datos"),
    CONFIG("config"),
    WORKSPACE("workspace"),
}

/**
 * What to copy (S2, S3). Without [allAgents], [agents] are the chosen ids in the server's
 * order. The default parts make a copy that works on its own: what the agents use, and
 * their data.
 */
data class ExportChoice(
    val allAgents: Boolean = false,
    val agents: List<String>,
    val parts: Set<ExportPart> = setOf(ExportPart.SUB_AGENTS, ExportPart.EXTENSIONS, ExportPart.DATA),
) {
    val ready: Boolean get() = allAgents || agents.isNotEmpty()

    /** The text command the gateway answers (S4): ids keep their case; parts in a fixed order. */
    fun command(): String {
        val who = if (allAgents) ALL_AGENTS else agents.joinToString(",")
        val words = ExportPart.entries.filter { it in parts }.map { it.word }
        return (listOf("/backup", "export", "agentes=$who") + words).joinToString(" ")
    }

    private companion object {
        const val ALL_AGENTS = "todos"
    }
}

enum class ExportFailure {
    /** The agent has no Bandeja on this server, or the server is not paired. */
    NO_INBOX,
    NETWORK,

    /** The server answered with an error status. */
    SERVER,

    /** The server took the text as a message for the agent: it predates `/backup`. */
    OUTDATED,
}

sealed interface ExportOutcome {
    /** The server answered the command; its reply and the copy are in the Bandeja [inboxId]. */
    data class Sent(val inboxId: String) : ExportOutcome

    data class Failed(val reason: ExportFailure, val status: Int? = null) : ExportOutcome
}

data class ExportState(
    val choice: ExportChoice,
    /** The agents the server lists for this user, in its order. */
    val agents: List<Agent> = emptyList(),
    val sending: Boolean = false,
    val failure: ExportOutcome.Failed? = null,
    /** Set once the server answered: the Bandeja to open. */
    val sentTo: String? = null,
)

/**
 * The export screen (backup-export-screen S1–S4, S7). [send] delivers the command to the
 * agent's Bandeja and says what the server answered.
 */
class ExportViewModel(
    agentId: String,
    agents: Flow<List<Agent>>,
    private val send: suspend (String) -> ExportOutcome,
) : ViewModel() {
    private val _state = MutableStateFlow(ExportState(ExportChoice(agents = listOf(agentId))))
    val state: StateFlow<ExportState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            agents.collect { listed -> _state.update { it.copy(agents = listed) } }
        }
    }

    fun setAllAgents(on: Boolean) = choose { it.copy(allAgents = on) }

    fun setAgent(id: String, on: Boolean) = choose { choice ->
        val wanted = if (on) choice.agents + id else choice.agents - id
        val order = _state.value.agents.map { it.id }
        // Ids the server no longer lists go last, so a choice is never lost while the list reloads.
        choice.copy(agents = wanted.distinct().sortedBy { order.indexOf(it).takeIf { i -> i >= 0 } ?: Int.MAX_VALUE })
    }

    fun setPart(part: ExportPart, on: Boolean) = choose { it.copy(parts = if (on) it.parts + part else it.parts - part) }

    fun confirm() {
        val current = _state.value
        if (current.sending || !current.choice.ready) return
        _state.update { it.copy(sending = true, failure = null) }
        viewModelScope.launch {
            val outcome = send(current.choice.command())
            _state.update {
                when (outcome) {
                    is ExportOutcome.Sent -> it.copy(sending = false, sentTo = outcome.inboxId)
                    is ExportOutcome.Failed -> it.copy(sending = false, failure = outcome)
                }
            }
        }
    }

    /** The screen opened the Bandeja: a later return to this screen does not open it again. */
    fun opened() = _state.update { it.copy(sentTo = null) }

    private fun choose(change: (ExportChoice) -> ExportChoice) = _state.update { it.copy(choice = change(it.choice), failure = null) }
}

/** The Bandeja of [agentId] on [serverId] among the cached sessions (S1). */
fun inboxOf(sessions: List<CachedSession>, serverId: String, agentId: String): Session? =
    sessions.firstOrNull { it.serverId == serverId && it.session.agentId == agentId && it.session.isInbox }?.session

/** What the send of the command to [inboxId] means for the screen (S1, S6, S7). */
fun outcomeOf(result: ApiResult<SendResult>, inboxId: String): ExportOutcome = when (result) {
    is ApiResult.Ok ->
        if (result.value.state == SendState.COMMAND) ExportOutcome.Sent(inboxId) else ExportOutcome.Failed(ExportFailure.OUTDATED)
    is ApiResult.NetworkError -> ExportOutcome.Failed(ExportFailure.NETWORK)
    is ApiResult.HttpError -> ExportOutcome.Failed(ExportFailure.SERVER, result.status)
}
