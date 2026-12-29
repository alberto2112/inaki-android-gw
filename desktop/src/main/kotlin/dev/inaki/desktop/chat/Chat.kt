package dev.inaki.desktop.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.inaki.app.ui.chat.ChatProblem
import dev.inaki.app.ui.chat.ChatViewModel
import dev.inaki.core.servers.ServerStatus
import dev.inaki.desktop.resources.*
import dev.inaki.desktop.sessions.Hint
import org.jetbrains.compose.resources.stringResource

/** The conversation of one session with [agent], and where to write in it. */
@Composable
internal fun Chat(
    chat: ChatViewModel,
    agent: String,
    connection: Connection?,
    onDeleted: () -> Unit,
    onServers: () -> Unit,
    onReconnect: () -> Unit,
) {
    val state by chat.state.collectAsState()
    val notices = remember { SnackbarHostState() }

    LaunchedEffect(state.deleted) { if (state.deleted) onDeleted() }
    val problem = state.problem
    val offline = connection?.status == ServerStatus.OFFLINE
    val said = problem?.text(agent)
    val retry = stringResource(Res.string.chat_retry)
    LaunchedEffect(problem, said) {
        if (problem == null || said.isNullOrEmpty()) return@LaunchedEffect
        // Already told under the conversation, which loads by itself once the server is back.
        if (problem == ChatProblem.LoadFailed && offline) return@LaunchedEffect chat.problemShown()
        val again = problem == ChatProblem.LoadFailed
        val answer = notices.showSnackbar(said, actionLabel = retry.takeIf { again })
        if (answer == SnackbarResult.ActionPerformed) chat.retry() else chat.problemShown()
    }

    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f)) {
            val empty = state.messages.isEmpty() && state.turn == null && state.queued.isEmpty()
            when {
                empty && state.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                empty && offline -> Hint(Res.string.chat_not_here)
                empty && problem == null -> Hint(Res.string.chat_empty)
                else -> Conversation(state, chat)
            }
            SnackbarHost(notices, Modifier.align(Alignment.BottomCenter))
        }
        connection?.let { ConnectionNotice(it, onServers, onReconnect) }
        Composer(state, chat)
    }
}

/** What to say of a problem. The rest of them belong to what the desktop cannot do yet. */
@Composable
private fun ChatProblem.text(agent: String): String? = when (this) {
    ChatProblem.LoadFailed -> stringResource(Res.string.chat_load_failed)
    is ChatProblem.SendFailed -> stringResource(Res.string.chat_send_failed)
    ChatProblem.StopFailed -> stringResource(Res.string.chat_stop_failed)
    is ChatProblem.TurnFailed -> errorClass?.let { stringResource(Res.string.chat_turn_failed, agent, it) }
        ?: stringResource(Res.string.chat_turn_failed_unknown, agent)
    else -> null
}
