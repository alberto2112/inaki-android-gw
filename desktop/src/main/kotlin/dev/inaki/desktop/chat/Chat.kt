package dev.inaki.desktop.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import dev.inaki.app.ui.artifact.artifactVersions
import dev.inaki.app.ui.chat.ChatProblem
import dev.inaki.app.ui.chat.ChatViewModel
import dev.inaki.app.ui.share.SharedFile
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.Attachment
import dev.inaki.core.artifacts.isArtifact
import dev.inaki.core.servers.ServerStatus
import dev.inaki.desktop.artifacts.ArtifactPanel
import dev.inaki.desktop.artifacts.BesideChat
import dev.inaki.desktop.artifacts.PanelWidth
import dev.inaki.desktop.artifacts.artifactPort
import dev.inaki.desktop.files.LocalSystemFiles
import dev.inaki.desktop.resources.*
import dev.inaki.desktop.sessions.Hint
import dev.inaki.desktop.voice.MicrophoneTrouble
import dev.inaki.desktop.voice.VoiceNote
import dev.inaki.desktop.voice.VoicePhase
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

/** The conversation of one session with [agent], and where to write in it. */
@Composable
internal fun Chat(
    chat: ChatViewModel,
    agent: String,
    connection: Connection?,
    picking: Picking,
    voice: VoiceNote,
    /** The server and the session. */
    place: Pair<String, String>,
    panel: PanelWidth,
    /** Something was sent. */
    onSent: () -> Unit,
    onDeleted: () -> Unit,
    onServers: () -> Unit,
    onReconnect: () -> Unit,
) {
    val state by chat.state.collectAsState()
    val offline = connection?.status == ServerStatus.OFFLINE
    val notices = remember { SnackbarHostState() }
    val system = LocalSystemFiles.current
    val scope = rememberCoroutineScope()
    var looking by remember { mutableStateOf<Attachment?>(null) }
    var artifact by remember { mutableStateOf<Attachment?>(null) }
    val versions = remember(state.messages, state.olderCursor == null) { artifactVersions(state.messages, complete = state.olderCursor == null) }

    val files = FileActions(
        online = !offline,
        opening = state.opening,
        image = chat::mediaImage,
        onLook = { looking = it },
        onOpen = { if (it.isArtifact) artifact = it else chat.openAttachment(it) },
        versions = versions,
        onSave = { file -> scope.launch { system.askWhereToSave(file.name)?.let { chat.saveAttachment(file, it.path) } } },
        sound = SoundActions(state.voice, onToggle = { chat.toggleAudio(it, agent) }, onToggleVoice = { chat.toggleVoice(it, agent) }, chat::playbackProgress, chat::seekPlayback),
    )
    LaunchedEffect(state.openRequest) {
        val request = state.openRequest ?: return@LaunchedEffect
        chat.openHandled(noApp = !system.open(request.file))
    }

    // The files that did not go come back to be sent again.
    LaunchedEffect(state.returnedFiles) {
        if (state.returnedFiles.isEmpty()) return@LaunchedEffect
        picking.restore(state.returnedFiles)
        chat.filesReturned()
    }
    // So does a voice note, unless another one is being recorded: then it waits for that one to end.
    LaunchedEffect(state.returnedVoice, voice.phase == VoicePhase.IDLE) {
        val returned = state.returnedVoice ?: return@LaunchedEffect
        if (voice.phase != VoicePhase.IDLE) return@LaunchedEffect
        voice.restore(returned)
        chat.voiceReturned()
    }
    DisposableEffect(voice) { onDispose(voice::leave) }
    MicrophoneNotice(voice, notices)
    var leftOut by remember { mutableStateOf<LeftOut?>(null) }
    fun attach(chosen: suspend () -> List<File>) = scope.launch {
        val (found, not) = try {
            chosen().let { files -> withContext(Dispatchers.IO) { files.toSend() } }
        } catch (_: IOException) {
            emptyList<SharedFile>() to LeftOut.UNREADABLE
        }
        leftOut = picking.add(found) ?: not
    }
    leftOut?.let { why ->
        val text = why.text()
        LaunchedEffect(why, text) {
            if (text.isEmpty()) return@LaunchedEffect
            notices.showSnackbar(text)
            leftOut = null
        }
    }

    LaunchedEffect(state.deleted) { if (state.deleted) onDeleted() }
    val problem = state.problem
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

    BesideChat(
        panel,
        beside = artifact?.let { shown ->
            {
                ArtifactPanel(
                    shown,
                    versions[shown.fileId],
                    // The versions of one artifact share the address, and with it what they save.
                    port = artifactPort("${place.first}/${place.second}/${shown.name}"),
                    open = chat::artifact,
                    online = !offline,
                    onLatest = { artifact = state.messages.flatMap { it.attachments }.lastOrNull { it.isArtifact && it.fileId.isNotEmpty() && it.name == shown.name } ?: shown },
                    onClose = { artifact = null },
                )
            }
        },
    ) {
        DropArea(onDrop = { files -> attach { files } }) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.weight(1f)) {
                    val empty = state.messages.isEmpty() && state.turn == null && state.queued.isEmpty()
                    when {
                        empty && state.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                        empty && offline -> Hint(Res.string.chat_not_here)
                        empty && problem == null -> Hint(Res.string.chat_empty)
                        else -> Conversation(state, chat, files)
                    }
                    SnackbarHost(notices, Modifier.align(Alignment.BottomCenter))
                }
                connection?.let { ConnectionNotice(it, onServers, onReconnect) }
                Composer(
                    state, chat, picking, voice, onSent,
                    onAttach = { attach { system.askWhatToSend() } },
                    onPaste = { system.copied()?.let { read -> attach { withContext(Dispatchers.IO) { read() } } } != null },
                )
            }
        }
    }
    looking?.let { shown ->
        val all = remember(state.messages) { state.messages.flatMap { it.attachments }.filter { it.isPicture }.distinctBy { it.fileId } }
        PictureViewer(shown, all, files, notices, onShow = { looking = it }, onClose = { looking = null })
    }
}

/** Why it is not recording, and the way to the setting that lets it. */
@Composable
private fun MicrophoneNotice(voice: VoiceNote, notices: SnackbarHostState) {
    val trouble = voice.trouble ?: return
    val denied = trouble == MicrophoneTrouble.NOT_ALLOWED
    val text = stringResource(if (denied) Res.string.voice_not_allowed else Res.string.voice_no_microphone)
    val settings = stringResource(Res.string.voice_settings)
    val system = LocalUriHandler.current
    LaunchedEffect(trouble, text) {
        if (text.isEmpty()) return@LaunchedEffect
        val answer = notices.showSnackbar(text, actionLabel = settings.takeIf { denied }, withDismissAction = denied)
        if (answer == SnackbarResult.ActionPerformed) runCatching { system.openUri(MICROPHONE_SETTINGS) }
        voice.troubleShown()
    }
}

private const val MICROPHONE_SETTINGS = "x-apple.systempreferences:com.apple.preference.security?Privacy_Microphone"

/** What to say of a problem. The rest of them belong to what the desktop cannot do yet. */
@Composable
private fun ChatProblem.text(agent: String): String? = when (this) {
    ChatProblem.LoadFailed -> stringResource(Res.string.chat_load_failed)
    is ChatProblem.SendFailed -> stringResource(
        when (val why = error) {
            is ApiResult.HttpError -> if (why.status == 413) Res.string.chat_send_too_large else Res.string.chat_send_failed
            // Without network it waits: this one could not even be kept.
            else -> Res.string.chat_send_unreadable
        },
    )
    is ChatProblem.VoiceNotTranscribed -> when (warning) {
        "voz_deshabilitada" -> stringResource(Res.string.voice_disabled, agent)
        "audio_demasiado_grande" -> stringResource(Res.string.voice_too_long)
        else -> stringResource(Res.string.voice_not_transcribed)
    }
    ChatProblem.VoicePlaybackFailed -> stringResource(Res.string.audio_failed)
    ChatProblem.MessageNotFound -> stringResource(Res.string.chat_message_gone)
    ChatProblem.StopFailed -> stringResource(Res.string.chat_stop_failed)
    is ChatProblem.TurnFailed -> errorClass?.let { stringResource(Res.string.chat_turn_failed, agent, it) }
        ?: stringResource(Res.string.chat_turn_failed_unknown, agent)
    is ChatProblem.OpenFailed -> stringResource(Res.string.file_unavailable, name)
    is ChatProblem.NoAppToOpen -> stringResource(Res.string.file_no_app, name)
    is ChatProblem.SaveFailed -> stringResource(Res.string.file_not_saved, name)
    is ChatProblem.FileSaved -> stringResource(Res.string.file_saved, name)
    else -> null
}
