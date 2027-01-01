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
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

/** The conversation of one session with [agent], and where to write in it. */
@Composable
internal fun Chat(
    chat: ChatViewModel,
    title: String,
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
    /** Whether a picture is over everything. */
    onCovered: (Boolean) -> Unit,
) {
    val state by chat.state.collectAsState()
    val talk = remember(chat) { SessionTalk(chat) }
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
        onSave = { file ->
            scope.launch {
                try {
                    system.askWhereToSave(file.name)?.let { chat.saveAttachment(file, it.path) }
                } catch (_: IOException) {
                    chat.notSaved(file)
                }
            }
        },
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
    // Its text too, before what is being written, when it was not let into an empty draft.
    // Not over a message being corrected, whose text would take it along.
    val correcting = state.edit != null || state.rewind != null
    LaunchedEffect(state.returnedTexts, correcting) {
        if (correcting) return@LaunchedEffect
        val back = state.returnedTexts.ifEmpty { return@LaunchedEffect }
        chat.setDraft((back + chat.state.value.draft).filter(String::isNotBlank).joinToString("\n\n"))
        chat.textsReturned(back)
    }
    // So do the voice notes, at once: the conversation may be left before there is room for them.
    LaunchedEffect(state.returnedVoices) {
        voice.returned += state.returnedVoices
        chat.voicesReturned(state.returnedVoices)
    }
    DisposableEffect(voice) { onDispose(voice::leave) }
    WritingNotices(picking, voice, notices)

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
        DropArea(enabled = !correcting, onDrop = { files -> picking.attach { files } }) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.weight(1f)) {
                    val empty = state.messages.isEmpty() && state.turn == null && state.queued.isEmpty()
                    when {
                        empty && state.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                        empty && offline -> Hint(Res.string.chat_not_here)
                        empty && problem == null -> Hint(Res.string.chat_empty)
                        else -> Conversation(state, talk, files, free = voice.phase == VoicePhase.IDLE)
                    }
                    SnackbarHost(notices, Modifier.align(Alignment.BottomCenter))
                }
                connection?.let { ConnectionNotice(it, onServers, onReconnect) }
                Composer(
                    state, talk, agent, picking, voice, onSent,
                    onAttach = { picking.attach { system.askWhatToSend() } },
                    onPaste = { system.copied()?.let { read -> picking.attach { withContext(Dispatchers.IO) { read() } } } != null },
                )
            }
        }
    }
    state.delete?.let { DeleteSession(title, agent, it, working = state.turn != null, onConfirm = chat::confirmDelete, onDismiss = chat::dismissDelete) }
    DisposableEffect(looking != null) {
        onCovered(looking != null)
        onDispose { onCovered(false) }
    }
    looking?.let { shown ->
        val all = remember(state.messages) { state.messages.flatMap { it.attachments }.filter { it.isPicture }.distinctBy { it.fileId } }
        PictureViewer(shown, all, files, notices, onShow = { looking = it }, onClose = { looking = null })
    }
}

/** What went wrong with what was being written: a file left out, or the microphone. */
@Composable
internal fun WritingNotices(picking: Picking, voice: VoiceNote, notices: SnackbarHostState) {
    MicrophoneNotice(voice, notices)
    val why = picking.leftOut ?: return
    val text = why.text()
    LaunchedEffect(why, text) {
        if (text.isEmpty()) return@LaunchedEffect
        notices.showSnackbar(text)
        picking.leftOutShown()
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

/** What to say of a problem. Renaming and marking as unread are told by the list. */
@Composable
internal fun ChatProblem.text(agent: String): String? = when (this) {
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
    ChatProblem.EditTooLate -> stringResource(Res.string.chat_edit_too_late)
    is ChatProblem.EditFailed -> stringResource(if (error is ApiResult.NetworkError) Res.string.chat_edit_offline else Res.string.chat_edit_failed)
    ChatProblem.DevicesNotKept -> stringResource(Res.string.chat_devices_failed)
    ChatProblem.RewindUnconfirmed -> stringResource(Res.string.chat_rewind_unconfirmed)
    is ChatProblem.RewindFailed -> stringResource(
        when (val why = error) {
            is ApiResult.HttpError -> when (why.error) {
                "turno_en_curso" -> Res.string.chat_rewind_busy
                "rebobinado_invalido" -> Res.string.chat_rewind_invalid
                else -> Res.string.chat_rewind_failed
            }
            else -> Res.string.chat_rewind_offline
        },
    )
    is ChatProblem.DeleteFailed -> stringResource(
        when (errorClass) {
            "turno_en_curso" -> Res.string.chat_delete_busy
            "consolidacion_fallida" -> Res.string.chat_delete_learning_failed
            "sesion_borrandose" -> Res.string.chat_delete_in_progress
            else -> Res.string.chat_delete_failed
        },
    )
    else -> null
}
