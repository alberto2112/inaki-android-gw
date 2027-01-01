package dev.inaki.desktop.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.inaki.app.ui.chat.ChatProblem
import dev.inaki.app.ui.chat.ChatState
import dev.inaki.app.ui.chat.EphemeralChatState
import dev.inaki.app.ui.chat.EphemeralChatViewModel
import dev.inaki.app.ui.chat.PendingText
import dev.inaki.app.ui.share.SharedFile
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.Upload
import dev.inaki.core.outbox.QueuedMessage
import dev.inaki.desktop.Question
import dev.inaki.desktop.files.LocalSystemFiles
import dev.inaki.desktop.resources.*
import dev.inaki.desktop.voice.VoiceNote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

private class EphemeralTalk(private val chat: EphemeralChatViewModel) : Talk {
    override val draft get() = chat.state.value.draft
    override fun setDraft(text: String) = chat.setDraft(text)
    override fun send() = chat.send()
    override fun sendShared(text: String, files: List<SharedFile>) = chat.sendShared(text, files)
    override fun sendVoice(note: Upload) = chat.sendVoice(note)
    override fun stop() = chat.stop()
    override fun refreshDevices() = chat.refreshDevices()
    override fun chooseDevice(id: String, use: Boolean) = chat.chooseDevice(id, use)
    override fun cancelQueued(id: Long) {
        chat.state.value.queued.firstOrNull { it.id == id }?.let { chat.cancelQueued(it.key) }
    }
}

private val PendingText.id get() = key.hashCode().toLong()

/** As the conversation of a session shows it. Its files are not kept anywhere to be opened: only their names are left. */
private fun EphemeralChatState.shown() = ChatState(
    title = title,
    messages = messages.map { bubble -> bubble.copy(attachments = bubble.attachments.map { it.copy(fileId = "") }) },
    loading = loading,
    draft = draft,
    turn = turn,
    queued = queued.map { QueuedMessage(it.id, serverId = "", sessionId = "", text = it.text, createdAt = 0) },
    devices = devices,
)

/** Nothing here has a file that can be asked for. */
private val NO_FILES = FileActions(
    online = false,
    opening = null,
    image = { error("Ephemeral files are not kept") },
    onLook = {},
    onOpen = {},
    onSave = {},
    sound = SoundActions(playing = null, onToggle = {}, onToggleVoice = {}, progress = { null }, onSeek = {}),
)

/** An ephemeral conversation with [agent], kept on this computer only, and where to write in it. */
@Composable
internal fun EphemeralChat(
    chat: EphemeralChatViewModel,
    agent: String,
    connection: Connection?,
    picking: Picking,
    voice: VoiceNote,
    onClosed: () -> Unit,
    onServers: () -> Unit,
    onReconnect: () -> Unit,
) {
    val state by chat.state.collectAsState()
    val shown = remember(state) { state.shown() }
    val talk = remember(chat) { EphemeralTalk(chat) }
    val notices = remember { SnackbarHostState() }
    val system = LocalSystemFiles.current

    // What did not reach a turn comes back to be sent again.
    LaunchedEffect(state.returnedFiles) {
        if (state.returnedFiles.isEmpty()) return@LaunchedEffect
        picking.restore(state.returnedFiles)
        chat.filesReturned()
    }
    LaunchedEffect(state.returnedVoices) {
        voice.returned += state.returnedVoices
        chat.voicesReturned(state.returnedVoices)
    }
    DisposableEffect(voice) { onDispose(voice::leave) }
    WritingNotices(picking, voice, notices)
    val problem = state.problem
    val said = problem?.ephemeralText(agent)
    LaunchedEffect(problem, said) {
        if (problem == null || said.isNullOrEmpty()) return@LaunchedEffect
        notices.showSnackbar(said)
        chat.problemShown()
    }

    DropArea(enabled = true, onDrop = { files -> picking.attach { files } }) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.weight(1f)) {
                when {
                    state.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    state.messages.isEmpty() && state.queued.isEmpty() && state.turn == null -> NotKept(agent, Modifier.align(Alignment.Center))
                    else -> Conversation(shown, talk, NO_FILES, free = false)
                }
                SnackbarHost(notices, Modifier.align(Alignment.BottomCenter))
            }
            connection?.let { ConnectionNotice(it, onServers, onReconnect) }
            Text(
                stringResource(Res.string.ephemeral_footer),
                Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Composer(
                shown, talk, agent, picking, voice,
                onSent = {},
                onAttach = { picking.attach { system.askWhatToSend() } },
                onPaste = { system.copied()?.let { read -> picking.attach { withContext(Dispatchers.IO) { read() } } } != null },
                hint = Res.string.ephemeral_message_hint,
            )
        }
    }
    if (state.confirmClose) {
        Question(
            onDismissRequest = chat::dismissClose,
            title = { Text(stringResource(Res.string.ephemeral_close_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(Res.string.ephemeral_close_body))
                    if (state.turn != null) Text(stringResource(Res.string.ephemeral_close_running, agent))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    chat.confirmClose()
                    onClosed()
                }) { Text(stringResource(Res.string.ephemeral_close), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = chat::dismissClose) { Text(stringResource(Res.string.cancel)) } },
        )
    }
}

/** What an ephemeral is, while nothing has been said in it. */
@Composable
private fun NotKept(agent: String, modifier: Modifier) = Surface(
    modifier.padding(24.dp).widthIn(max = 480.dp),
    shape = RoundedCornerShape(16.dp),
    color = MaterialTheme.colorScheme.secondaryContainer,
) { Text(stringResource(Res.string.ephemeral_notice, agent), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium) }

/** Everything that fails here comes back to the box: the files and the voice notes too, also when it was the connection. */
@Composable
private fun ChatProblem.ephemeralText(agent: String): String? = when (this) {
    ChatProblem.TurnInterrupted -> stringResource(Res.string.chat_turn_interrupted, agent)
    is ChatProblem.SendFailed -> stringResource(
        if ((error as? ApiResult.HttpError)?.status == 413) Res.string.chat_send_too_large else Res.string.chat_send_failed,
    )
    else -> text(agent)
}
