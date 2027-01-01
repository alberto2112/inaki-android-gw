package dev.inaki.app.ui.chat

import dev.inaki.app.ui.share.SharedFile
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.inaki.app.data.media.MediaCache
import dev.inaki.app.data.media.MediaKey
import dev.inaki.app.data.media.MediaPin
import dev.inaki.app.data.media.PinnedFile
import dev.inaki.core.artifacts.ArtifactResult
import dev.inaki.core.artifacts.ArtifactStore
import dev.inaki.app.playback.AudioPlayback
import dev.inaki.app.playback.AudioPlayer
import dev.inaki.app.playback.AudioProgress
import dev.inaki.app.playback.AudioTrack
import dev.inaki.core.api.FilesQuery
import dev.inaki.core.api.FilesOrder
import dev.inaki.app.playback.TrackLabel
import dev.inaki.app.playback.CascadeFrom
import dev.inaki.app.playback.ChatTarget
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.Attachment
import dev.inaki.core.api.DownloadedFileInfo
import dev.inaki.core.api.Message
import dev.inaki.core.api.MessagePage
import dev.inaki.core.api.SendResult
import dev.inaki.core.api.Session
import dev.inaki.core.api.Upload
import dev.inaki.core.events.ServerEvent
import dev.inaki.core.outbox.QueueEditor
import dev.inaki.core.outbox.QueuedMessage
import dev.inaki.core.servers.KeptMessages
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import java.io.File
import java.io.IOException
import java.util.UUID

/** What one open persistent session needs from its server; [events] are that server's live events. */
interface ChatSource : ChatDevicesSource {
    /** The server this session lives on: with a file id it names a downloaded file. */
    val serverId: String
    val sessionId: String
    val events: Flow<ServerEvent>

    /** Each time this server's live stream (re)connects: the chat brings itself up to date. */
    val reconnected: Flow<Unit>

    /** The session as cached on this device, if it is. */
    suspend fun session(): Session?

    /** The last durable event seen from this server: what "read up to here" means. */
    suspend fun lastSeq(): Long?

    /** The session's messages kept on this device, now and each time they change: what the chat shows. */
    val messages: Flow<KeptMessages>

    /**
     * Asks the server for what comes after the last message held and stores it in [messages]
     * (chat-sync S1). The one way the chat gets up to date.
     */
    suspend fun catchUp(): ApiResult<Unit>

    /** The page right before [before], stored in [messages] when it continues what is there. */
    suspend fun olderPage(before: Long): ApiResult<MessagePage>

    /** Stores a [page] of messages right before [before], the oldest one held, in [messages]. */
    suspend fun keepOlder(before: Long, page: MessagePage)

    /** The page holding [messageId] with neighbours on both sides (`around`); 404 `mensaje_no_encontrado` if it is gone. */
    suspend fun pageAround(messageId: Long): ApiResult<MessagePage>

    /** The page of messages right after [messageId], towards the newest (`after`). */
    suspend fun pageAfter(messageId: Long): ApiResult<MessagePage>

    /**
     * Sends a message: text, with [files], or a [voice] note (S11, S12). It is stored on this device
     * before leaving (chat-sync S6), so the answer says where it is: Ok, the server has it; HttpError,
     * it was refused and is not kept; NetworkError, it waits in [queued] and goes later. Files that
     * cannot be read are an IOException, and nothing is kept. [clientMessageId] comes back in the
     * server's copy of the message. A refused one is kept after all, marked as refused, when it is no
     * longer [wanted] back: the chat was left.
     */
    suspend fun send(
        text: String,
        files: List<Upload> = emptyList(),
        voice: Upload? = null,
        clientMessageId: String,
        wanted: () -> Boolean = { true },
    ): ApiResult<SendResult>

    /** Rewinds to the message [fromId] and sends [text] in its place: one request, never queued. */
    suspend fun sendRewind(text: String, fromId: Long): ApiResult<SendResult>

    /** Forgets the messages of this session kept on the device from [fromId] on (a rewind erased them). */
    suspend fun dropFrom(fromId: Long)

    /** Streams an attachment (`GET /v1/files/{id}`) into [target]: media to show or play (CA-9, S5). */
    suspend fun downloadTo(fileId: String, target: File): ApiResult<DownloadedFileInfo>

    /**
     * This session's messages kept on the device, oldest first: waiting for the network (S10), or on
     * the server until the agent reads them ([QueuedMessage.onServer]).
     */
    val queued: Flow<List<QueuedMessage>>

    /**
     * Keeps [text], and any [files] or [voice] note, until there is network, then sends them
     * (S10, S16). Files that cannot be read are an IOException, and nothing is kept.
     */
    suspend fun queue(text: String, files: List<Upload> = emptyList(), voice: Upload? = null)

    suspend fun cancelQueued(id: Long)

    /** Whether this server says when the agent reads a message; null when it cannot be asked now. */
    suspend fun tellsRead(): Boolean? = null

    /** Takes a message the agent has not read, and the ones after it, out of the queue to edit it. */
    suspend fun beginEdit(clientMessageId: String): QueueEditor.Edit

    /** Puts it back with [text], and the ones after it. False when the agent read it meanwhile. */
    suspend fun saveEdit(clientMessageId: String, text: String): Boolean

    /** Puts it back as it was, and the ones after it; also as the chat goes away. */
    fun cancelEdit()

    /** A message the server refused waits to be sent again. */
    suspend fun retryQueued(id: Long)
    suspend fun markRead(seq: Long): ApiResult<Int>
    suspend fun cancel(): ApiResult<Boolean>
    suspend fun delete(consolidate: Boolean?): ApiResult<Boolean>

    /** Gives the session a new title; the session as the server kept it, or null if it failed. */
    suspend fun rename(title: String): Session?

    /** Marks the session unread (kept to send later without network); false if the server refused. */
    suspend fun markUnread(): Boolean

    /** The session was opened: if it reads as unread (confirmed or waiting for network), mark it read. */
    suspend fun markOpened()

    /** Whether the session reads as unread right now, by the same rule [markOpened] uses (first-unread S2). */
    suspend fun readsUnread(): Boolean = false

    /** The user's role on this server (`GET /v1/me`), or null if it cannot be asked now. */
    suspend fun role(): String? = null
}

enum class ChatRole {
    USER,
    AGENT,

    /** A group of tool calls the agent made in a row (its [ChatBubble.tools]). */
    TOOLS,
}

data class ChatBubble(
    val key: String,
    val role: ChatRole,
    val text: String,
    val attachments: List<Attachment> = emptyList(),
    /** Sent from here and not yet confirmed by the server. */
    val pending: Boolean = false,
    /** The id the app that sent it gave it: what tells the server's copy of a message sent from here. */
    val clientMessageId: String? = null,
    /** The server has it, though its own copy has not arrived ([pending]). */
    val sent: Boolean = false,
    /** Why the agent has not read it yet, as the server says it ([Message.delivery]); null once it has. */
    val delivery: String? = null,
    val id: Long? = null,
    /** A voice note (S11): [text] is then its caption. */
    val voice: Boolean = false,
    /** What the voice note said, once the server transcribed it. */
    val transcription: String? = null,
    /** When it was said, in epoch millis; null when unknown. Drives the time marks. */
    val sentAt: Long? = null,
    /** The calls of a [ChatRole.TOOLS] group, in order. */
    val tools: List<ToolRun> = emptyList(),
    /** The caption the agent sent with its files; shown with them, not as [text]. */
    val caption: String? = null,
    /** Where on the server each file the agent sent by its path lives, by file name. */
    val filePaths: Map<String, String> = emptyMap(),
)

/**
 * One tool call. [args] and [output] come only from the history: the live events carry the name
 * alone, so a call of the running turn gets them when the history is asked again (the server
 * writes each call before it runs and its result when it ends).
 */
data class ToolRun(
    val name: String,
    val ok: Boolean?,
    /** The parameters, in the order the agent wrote them; null when the call had none. */
    val args: List<ToolArg>? = null,
    /** What the tool answered; null when unknown. */
    val output: String? = null,
) {
    val hasDetail: Boolean get() = args != null || output != null
}

/** A parameter of a call; [value] is JSON as written (strings keep their quotes). An empty [key] holds arguments that were not a JSON object. */
data class ToolArg(val key: String, val value: String)

/** The agent answering right now: what the screen shows live while the turn runs. */
data class TurnActivity(
    val startedAt: Long,
    val thinking: Boolean = false,
    /** What the agent said along the way and the tool groups between, oldest first. */
    val items: List<ChatBubble> = emptyList(),
    /**
     * Number for the next trail bubble's key. Only grows: a trail folded into the conversation
     * mid-turn keeps its keys there, so a new bubble must not reuse them.
     */
    val nextKey: Int = 0,
    /** The person asked to stop it: the server cuts what it can, then the agent sums up what was left. */
    val stopping: Boolean = false,
)

sealed interface ChatProblem {
    data object LoadFailed : ChatProblem
    data class SendFailed(val error: ApiResult<Nothing>) : ChatProblem

    /** A rewind that did not happen (no network, a turn running, an invalid message): nothing was erased. */
    data class RewindFailed(val error: ApiResult<Nothing>) : ChatProblem

    /** A queued message that could not be edited: the agent read it first. What was typed, if anything, stays in the composer. */
    data object EditTooLate : ChatProblem

    /** A queued message that could not be taken back from the server: it stays as it was. */
    data class EditFailed(val error: ApiResult<Nothing>) : ChatProblem

    /** The rewind's answer was lost and the server could not be asked whether it took it. */
    data object RewindUnconfirmed : ChatProblem

    /** A voice note the server could not turn into text (`voz_deshabilitada`, ...). */
    data class VoiceNotTranscribed(val warning: String) : ChatProblem
    data class TurnFailed(val errorClass: String?) : ChatProblem

    /** The server could not be asked to stop the turn: it goes on. */
    data object StopFailed : ChatProblem

    /** The answer's stream ended without an outcome (ephemeral turns). */
    data object TurnInterrupted : ChatProblem
    data class DeleteFailed(val errorClass: String?) : ChatProblem
    data object RenameFailed : ChatProblem
    data object MarkUnreadFailed : ChatProblem

    /** The devices chosen in the chat could not be kept: they are the ones there were. */
    data object DevicesNotKept : ChatProblem

    /** "Ir al mensaje" of a message a rewind erased since: the chat opened normally instead. */
    data object MessageNotFound : ChatProblem

    /** A voice note that could not be fetched to play. */
    data object VoicePlaybackFailed : ChatProblem

    /** An attachment saved where the person chose (S18). Not a problem: the snackbar says it. */
    data class FileSaved(val name: String) : ChatProblem

    data class SaveFailed(val name: String) : ChatProblem

    /** A file that could not be fetched to open it. */
    data class OpenFailed(val name: String) : ChatProblem

    /** No app on the device can open the file (S9). */
    data class NoAppToOpen(val name: String) : ChatProblem
}

/** Writes a downloaded attachment where the person chose to save it (S18). */
fun interface FileSaver {
    /** Copies [source] to [target], the document URI the system picker returned. Fails with an IOException. */
    suspend fun write(target: String, source: File)
}

/** The audio of a bubble: being fetched ([loading]), playing, or [paused] from the notification. */
data class VoicePlayback(val key: String, val loading: Boolean, val paused: Boolean = false)

/** The delete confirmation (S4). [pending] is set once the server said how much is unlearned. */
data class DeleteDialog(val pending: Int?, val busy: Boolean)

/** The rename dialog; [busy] while the server is asked. */
data class RenameDialog(val busy: Boolean)

/**
 * A rewind in progress (S2): the bubble [key] (server id [fromId]) and everything after it are
 * about to be erased; [draft] is what the composer held before its text replaced it.
 */
data class Rewind(val key: String, val fromId: Long, val draft: String, val sending: Boolean)

/**
 * A message the agent has not read being edited (message-queue): the one sent with
 * [clientMessageId]. Once [open] it is out of the queue and its text is in the composer; [draft] is
 * what that held before. [saving]: it is going back with its new text.
 */
data class QueuedEdit(val clientMessageId: String, val draft: String = "", val open: Boolean = false, val saving: Boolean = false)

data class ChatState(
    val title: String?,
    val messages: List<ChatBubble> = emptyList(),
    val loading: Boolean = true,
    val olderCursor: Long? = null,
    val loadingOlder: Boolean = false,
    val draft: String = "",
    val turn: TurnActivity? = null,
    val problem: ChatProblem? = null,
    val delete: DeleteDialog? = null,
    val rename: RenameDialog? = null,
    /** The session was marked unread: leave it, or reading on would mark it read again. */
    val markedUnread: Boolean = false,
    /** Waiting for the server to take the unread mark. */
    val markingUnread: Boolean = false,
    /** The session is gone (here or on another device): close the chat. */
    val deleted: Boolean = false,
    /** The audio of this chat playing, or being fetched to play, by its file: `file:<id>` (audio-cascade S8). */
    val voice: VoicePlayback? = null,
    /** The file id being fetched to open it in the system's app (S9). */
    val opening: String? = null,
    /** A cached file the screen must open now; it answers with [ChatViewModel.openHandled]. */
    val openRequest: OpenRequest? = null,
    /** Written without network, or taken back to be edited: waiting on this device to be sent (S10). */
    val queued: List<QueuedMessage> = emptyList(),
    /** Messages sent from here that wait on the server, by client id: they can still be edited. */
    val editable: Set<String> = emptySet(),
    val edit: QueuedEdit? = null,
    /** Whether the server says when the agent reads a message; one that never says it only has them received. */
    val tellsRead: Boolean = true,
    /** Picked files a send gave back (the server refused them): they return to the composer. */
    val returnedFiles: List<SharedFile> = emptyList(),
    /** Texts a send gave back while another was being written in [draft]: a screen that can put them back does. */
    val returnedTexts: List<String> = emptyList(),
    /** Voice notes the server refused, or that could not be kept: a screen that can put them back does. */
    val returnedVoices: List<Upload> = emptyList(),
    /** Rewinding to one of the person's messages: it and the ones after it show grayed out. */
    val rewind: Rewind? = null,
    /** Newer messages exist past the last one shown (opened on a message): pass this as `after`. Null at the newest. */
    val newerCursor: Long? = null,
    val loadingNewer: Boolean = false,
    /** The message id the screen must scroll to now; it answers with [ChatViewModel.focusHandled]. */
    val focusId: Long? = null,
    /** The message id that carries the highlight (it stays after the fade, until the next focus). */
    val highlightId: Long? = null,
    /** The highlight is lit; it goes off a couple of seconds after the message was focused. */
    val highlightOn: Boolean = false,
    /** Opened on the first unread message: the key of the bubble the "new messages" line sits above (first-unread S3). */
    val newFromKey: String? = null,
    /** The screen must scroll to the "new messages" line now; it answers with [ChatViewModel.unreadHandled]. */
    val unreadScroll: Boolean = false,
    /** The slash commands this user may run here; empty while the role is unknown (gateway-slash-commands S6). */
    val commands: List<SlashCommand> = emptyList(),
    /** The user's devices and the ones chosen in this chat (client-declared-tools S5). */
    val devices: ChatDevices = ChatDevices(),
) {
    /** The agent's messages from the "new messages" line on: the person's own and tool calls are not new to read (first-unread S3). */
    fun newCount(): Int {
        val start = messages.indexOfFirst { it.key == newFromKey }
        if (newFromKey == null || start < 0) return 0
        return messages.subList(start, messages.size).count { it.role == ChatRole.AGENT }
    }

    /**
     * Whether [bubble] can be rewound to (S1): the person's own message that has a server id and is
     * not pending, while no turn runs, nothing waits for the network and nothing else is being edited.
     */
    fun canRewind(bubble: ChatBubble): Boolean =
        bubble.role == ChatRole.USER && bubble.id != null && !bubble.pending &&
            turn == null && queued.isEmpty() && rewind == null && edit == null && bubble.delivery != Message.QUEUED

    /** Whether [bubble] can still be edited: sent from this device, and the agent has not read it. */
    fun canEdit(bubble: ChatBubble): Boolean =
        bubble.delivery == Message.QUEUED && bubble.clientMessageId in editable && edit == null && rewind == null

    /** The same for a message still on this device. */
    fun canEdit(message: QueuedMessage): Boolean = message.editable && edit == null && rewind == null

    /** Whether [message] waits behind the one being edited. */
    fun isPaused(message: QueuedMessage): Boolean {
        val edited = queued.firstOrNull { it.clientMessageId == edit?.clientMessageId && edit != null } ?: return false
        return message.failure == null && message.id > edited.id
    }

    /** How many messages the open rewind will erase (the chosen one and all after it). */
    fun rewindCount(): Int {
        val key = rewind?.key ?: return 0
        val first = messages.indexOfFirst { it.key == key }
        return if (first < 0) 0 else messages.size - first
    }

    /** Whether [bubble] is part of what the open rewind erases: it shows grayed out. */
    fun isRewound(bubble: ChatBubble): Boolean {
        val key = rewind?.key ?: return false
        val first = messages.indexOfFirst { it.key == key }
        return first >= 0 && messages.indexOfFirst { it.key == bubble.key } >= first
    }
}

/** What a rewind puts back in the composer: a voice note's transcription, else its caption. */
fun ChatBubble.rewindText(): String = (if (voice) transcription else null) ?: text

/**
 * How long a tool event waits before the history is asked for the call's detail: a burst of
 * events (calls chained one after another) asks once.
 */
internal const val TOOL_DETAIL_DELAY_MS = 300L

/** How many times a turn's detail is asked for that soon; from then on, every [TOOL_DETAIL_SPACED_MS]. */
internal const val TOOL_DETAIL_OFTEN = 8
internal const val TOOL_DETAIL_SPACED_MS = 3_000L

/** How long the message "Ir al mensaje" opened on stays highlighted. */
internal const val HIGHLIGHT_MS = 2_500L

/** One persistent session (S2, S4, S5): its history, sending, the live turn and deleting it. */
class ChatViewModel(
    title: String?,
    private val source: ChatSource,
    private val clock: () -> Long = System::currentTimeMillis,
    private val player: AudioPlayer? = null,
    private val saver: FileSaver? = null,
    private val picked: PickedFiles? = null,
    draft: ChatDraft? = null,
    /** Where downloaded media is kept on disk (S5); without it nothing can be fetched to show or play. */
    private val media: MediaCache? = null,
    /** Opens on this message (media-library S9): the page around it instead of the newest page. */
    private val focus: Long? = null,
    /** The newest message read in this chat on this device: an unread chat opens right after it (first-unread S1, S2). */
    private val readMark: ReadMark? = null,
    /** Where artifacts are unpacked to show (artifacts-iart); without it they show as file cards. */
    private val artifacts: ArtifactStore? = null,
    /** Whether the person is looking: what arrives meanwhile stays unread until they are. By default, always. */
    private val inSight: StateFlow<Boolean> = MutableStateFlow(true),
) : ViewModel() {
    private val mutable = MutableStateFlow(ChatState(title))
    val state: StateFlow<ChatState> = mutable.asStateFlow()

    private var localKeys = 0

    /** What the messages on screen are worked out from: changed only through [show]. */
    private var content = ChatContent()

    /** This session's messages kept in the outbox. */
    private var kept: List<QueuedMessage> = emptyList()

    /** The copy waits to be shown until the chat knows where in the history it opens. */
    private var held = true

    /** The last rewind the server told about: our own may be told before its answer arrives. */
    private var truncatedFrom: Long? = null

    /** The newest event not marked read yet: newer history is still to be paged in, or nobody is looking. */
    private var unreadSeq: Long? = null

    /** Times the copy was shown because it changed: a reading that began before one may be older than it. */
    private var changes = 0

    /** Bumped when the window on the history is replaced: an answer for an older one is dropped. */
    private var windowId = 0

    private var highlightJob: Job? = null

    private val devices = DeviceChoice(source, viewModelScope) { mutable.update { it.copy(problem = ChatProblem.DevicesNotKept) } }

    init {
        viewModelScope.launch { devices.devices.collect { now -> mutable.update { it.copy(devices = now) } } }
        devices.refresh()
        // A deleted session forgets its draft. The text of an edit or a rewind is not one: if this is cut, the original
        // goes, or nothing was erased, and sent later it would be a new message.
        viewModelScope.keepDraft(draft, state.map { if (it.deleted) "" else it.edit?.takeIf(QueuedEdit::open)?.draft ?: it.rewind?.draft ?: it.draft }) { saved ->
            mutable.update { if (it.draft.isEmpty()) it.copy(draft = saved) else it }
        }
        viewModelScope.launch { source.messages.collect { kept ->
                changes++
                if (!held) show { withCopy(kept) }
            }
        }
        viewModelScope.launch { source.events.collect(::onEvent) }
        viewModelScope.launch {
            val commands = SlashCommands.forRole(source.role())
            mutable.update { it.copy(commands = commands) }
        }
        viewModelScope.launch { askTellsRead() }
        viewModelScope.launch {
            source.reconnected.collect {
                viewModelScope.launch { askTellsRead() }
                devices.refresh()
                load()
            }
        }
        viewModelScope.launch {
            source.queued.collect {
                kept = it
                mutable.update { state -> state.withKept() }
            }
        }
        player?.let { audio -> viewModelScope.launch { audio.current.collect(::onPlayback) } }
        viewModelScope.launch {
            if (source.session()?.working == true) show { started(clock()) }
            // Read before markOpened, which marks the session read.
            val mark = if (focus == null && readMark != null && source.readsUnread()) readMark.read() else null
            when {
                focus != null -> openOn(focus)
                mark != null -> openOnUnread(mark)
                else -> openCopy()
            }
            // Kept from now on: markOpened may wait on the network.
            readMark?.let(::keepReadMark)
            inSight.first { it }
            source.markOpened()
        }
        viewModelScope.launch { inSight.collect { markSeen() } }
    }

    /** The list of devices is about to be looked at. */
    fun refreshDevices() = devices.refresh()

    /** Uses a device in this chat besides this one, or stops using it. */
    fun chooseDevice(id: String, use: Boolean) = devices.choose(id, use)

    private suspend fun askTellsRead() {
        val tells = source.tellsRead() ?: return
        mutable.update { it.copy(tellsRead = tells) }
    }

    /** What waits here to be sent, but not what the conversation shows already: it is on its way out of it. */
    private fun ChatState.withKept(): ChatState {
        val shown = content.kept?.messages.orEmpty().mapNotNull { it.clientMessageId }.toSet()
        return copy(
            queued = kept.filter { !it.onServer && (it.failure != null || it.clientMessageId == null || it.clientMessageId !in shown) },
            editable = kept.filter { it.onServer && it.editable }.mapNotNull { it.clientMessageId }.toSet(),
        )
    }

    /** Whether something waits here to be sent: what is written next goes behind it. */
    private fun isWaiting() = kept.any { !it.onServer && it.failure == null }

    /** Changes what there is to show, and shows it. */
    private fun show(change: ChatContent.() -> ChatContent) {
        content = content.change().settled()
        val shown = content.shown()
        mutable.update { state ->
            val next = state.copy(messages = shown.messages, turn = shown.turn, olderCursor = content.older, newerCursor = content.newer).withKept()
            // An open rewind whose message went is over. Our own on its way is not: its answer closes it.
            if (state.rewind?.let { !it.sending && content.lost(it.fromId) } == true) next.endRewind() else next
        }
        markSeen()
    }

    /** Marks read what arrived before, once it is on screen and somebody looks at it. */
    private fun markSeen() {
        if (content.newer != null || !inSight.value) return
        val seq = unreadSeq ?: return
        unreadSeq = null
        viewModelScope.launch { source.markRead(seq) }
    }

    /** Shows the copy as it is now, without waiting to be told that it changed. */
    private suspend fun showCopy(change: ChatContent.() -> ChatContent = { this }) {
        val now = copyNow()
        held = false
        show { withCopy(now).change() }
    }

    /** The copy as it is now, read again if it changed while it was being read. */
    private suspend fun copyNow(): KeptMessages {
        while (true) {
            val seen = changes
            val now = source.messages.first()
            if (seen == changes) return now
        }
    }

    /** Opens at the newest: what is on this device at once, then what the server has. */
    private suspend fun openCopy() {
        showCopy()
        load()
    }

    /** Opens on the message [id]: from the copy when it holds it, else from the page around it. */
    private suspend fun openOn(id: Long) {
        if (id in copyNow()) {
            windowId++
            showCopy { copy(window = null) }
            mutable.update { it.copy(loadingOlder = false, loadingNewer = false) }
            startHighlight(id)
            load()
        } else if (loadAround(id)) {
            catchUp()
        }
    }

    /**
     * Opens on the first message after [mark] (first-unread S2), with the "new messages" line above
     * it: from the copy when it reaches back to the mark, else from the page around the mark. With
     * the mark's message gone, the server out of reach or nothing after it, the chat opens at the
     * newest, as it would without a mark.
     */
    private suspend fun openOnUnread(mark: Long) {
        mutable.update { it.copy(loading = true, problem = null) }
        copyNow().firstAfter(mark)?.let { line ->
            showCopy()
            mutable.update { it.copy(newFromKey = line, unreadScroll = true) }
            return load()
        }
        if (source.catchUp() !is ApiResult.Ok) return openCopy()
        val now = copyNow()
        val line = now.firstAfter(mark)
        if (line != null) {
            showCopy { fromCopy() }
            mutable.update { it.copy(loading = false, newFromKey = line, unreadScroll = true) }
            return
        }
        val oldest = now.oldest
        val page = if (oldest == null || mark < oldest) source.pageAround(mark) as? ApiResult.Ok else null
        val window = page?.value?.window()
        val first = window?.messages?.bubbles()?.firstAfter(mark)
        showCopy { if (first == null) fromCopy() else fromCopy().copy(window = window) }
        mutable.update { it.copy(loading = false, newFromKey = first, unreadScroll = first != null) }
        meetCopy()
    }

    /** The line for [mark] in the copy; null when the copy does not hold the mark's message. */
    private fun KeptMessages.firstAfter(mark: Long): String? = if (mark in this) messages.bubbles().firstAfter(mark) else null

    /**
     * The bubble the line goes above: after the last one the mark covers, the first one the agent made.
     * Tool calls go below the line, and what the person wrote is not new to them (a message sent right
     * before leaving has no id yet, so no mark).
     */
    private fun List<ChatBubble>.firstAfter(mark: Long): String? {
        val lastRead = indexOfLast { it.id != null && it.id <= mark }
        val after = if (lastRead >= 0) drop(lastRead + 1) else filter { it.id != null && it.id > mark }
        return after.firstOrNull { it.role != ChatRole.USER }?.key
    }

    private fun MessagePage.window() = HistoryWindow(messages.asReversed(), older = next, newer = recientes)

    /** The screen scrolled to the "new messages" line. */
    fun unreadHandled() = mutable.update { it.copy(unreadScroll = false) }

    /**
     * Keeps the newest message shown as read while the chat is open (first-unread S1): only once the
     * newest end of the history is loaded, as the server marks the whole session read meanwhile.
     */
    private fun keepReadMark(mark: ReadMark) {
        viewModelScope.launch {
            combine(state, inSight) { state, seen ->
                if (seen && state.newerCursor == null) state.messages.mapNotNull { bubble -> bubble.id }.maxOrNull() else null
            }
                .filterNotNull()
                .distinctUntilChanged()
                .collect { withContext(NonCancellable) { mark.write(it) } }
        }
    }

    fun retry() {
        viewModelScope.launch { load() }
    }

    fun loadOlder() {
        val cursor = mutable.value.olderCursor ?: return
        if (mutable.value.loadingOlder) return
        mutable.update { it.copy(loadingOlder = true) }
        val window = windowId
        viewModelScope.launch {
            when (val result = source.olderPage(cursor)) {
                is ApiResult.Ok -> {
                    if (window != windowId) return@launch
                    // Without a window the page is in the copy already.
                    showCopy { if (window == windowId) withOlder(result.value.messages.asReversed(), result.value.next) else this }
                    mutable.update { it.copy(loadingOlder = false) }
                    meetCopy()
                }
                else -> if (window == windowId) mutable.update { it.copy(loadingOlder = false, problem = ChatProblem.LoadFailed) }
            }
        }
    }

    /**
     * The next newer page, while the chat was opened on a message and the newest is not reached
     * (media-library S9). Once it meets the copy, the copy is shown.
     */
    fun loadNewer() {
        val cursor = mutable.value.newerCursor ?: return
        if (mutable.value.loadingNewer) return
        mutable.update { it.copy(loadingNewer = true) }
        val window = windowId
        viewModelScope.launch {
            when (val result = source.pageAfter(cursor)) {
                is ApiResult.Ok -> {
                    if (window != windowId) return@launch
                    showCopy { if (window == windowId) withNewer(result.value.messages.asReversed(), result.value.recientes) else this }
                    mutable.update { it.copy(loadingNewer = false) }
                    meetCopy()
                    // At the newest end without meeting the copy: it is behind.
                    if (content.window != null && content.newer == null) catchUp()
                }
                else -> if (window == windowId) mutable.update { it.copy(loadingNewer = false, problem = ChatProblem.LoadFailed) }
            }
        }
    }

    /**
     * The window is dropped as soon as it meets the copy: what it has before the copy goes into it,
     * and the copy, which reaches the newest, is all there is to show.
     */
    private suspend fun meetCopy() {
        val window = content.window ?: return
        val oldest = content.kept?.oldest ?: return
        // Not there yet, or the copy is the one behind: a catch-up brings it.
        if ((window.messages.lastOrNull()?.id ?: 0) !in oldest..(content.kept?.newest ?: 0)) return
        val before = window.messages.filter { (it.id ?: oldest) < oldest }
        if (before.isNotEmpty()) source.keepOlder(oldest, MessagePage(before.asReversed(), next = window.older))
        val now = copyNow()
        // Not stored (the copy changed meanwhile), or another window by now: it goes on as it was.
        if (content.window === window && window.messages.first().id!! >= (now.oldest ?: Long.MAX_VALUE)) {
            windowId++
            show { withCopy(now).copy(window = null) }
            mutable.update { it.copy(loadingOlder = false, loadingNewer = false) }
        }
    }

    /** Back to the newest: the copy replaces a window opened on a message that did not reach it. */
    fun goToNewest() {
        highlightJob?.cancel()
        if (mutable.value.newerCursor == null) {
            mutable.update { it.copy(focusId = null, highlightOn = false, unreadScroll = false) }
            return
        }
        windowId++
        mutable.update {
            it.copy(loadingNewer = false, loadingOlder = false, focusId = null, highlightId = null, highlightOn = false)
        }
        show { copy(window = null) }
        viewModelScope.launch { load() }
    }

    /**
     * Shows the message [id] (media-library S9): scrolled to and highlighted when it is already
     * on screen, else the chat opens on it (404: the chat opens normally).
     */
    fun focusOn(id: Long) {
        if (mutable.value.messages.any { it.id == id }) return startHighlight(id)
        viewModelScope.launch { openOn(id) }
    }

    /** The screen scrolled to [ChatState.focusId]. */
    fun focusHandled() = mutable.update { it.copy(focusId = null) }

    private fun startHighlight(id: Long) {
        highlightJob?.cancel()
        mutable.update { it.copy(focusId = id, highlightId = id, highlightOn = true) }
        highlightJob = viewModelScope.launch {
            delay(HIGHLIGHT_MS)
            mutable.update { if (it.highlightId == id) it.copy(highlightOn = false) else it }
        }
    }

    /** Shows the page around [id] apart from the copy. False when it could not: the chat is at the newest, or elsewhere by now. */
    private suspend fun loadAround(id: Long): Boolean {
        val asked = ++windowId
        mutable.update { it.copy(loading = true, problem = null) }
        val result = source.pageAround(id)
        if (asked != windowId) return false
        if (result is ApiResult.Ok) {
            showCopy { copy(window = result.value.window()) }
            mutable.update { it.copy(loading = false, loadingNewer = false, loadingOlder = false) }
            startHighlight(id)
            meetCopy()
            return true
        }
        // The message is gone (rewound since) or the server is out of reach: the normal chat.
        windowId++
        show { copy(window = null) }
        mutable.update { it.copy(loadingNewer = false, loadingOlder = false) }
        openCopy()
        if (result is ApiResult.HttpError && result.error == NOT_FOUND) {
            mutable.update { if (it.problem == null) it.copy(problem = ChatProblem.MessageNotFound) else it }
        }
        return false
    }

    fun setDraft(text: String) = mutable.update { it.copy(draft = text) }

    fun send() {
        val text = mutable.value.draft.trim()
        if (text.isEmpty()) return
        mutable.value.rewind?.let { return sendRewind(it, text) }
        mutable.value.edit?.takeIf(QueuedEdit::open)?.let { return saveEdit(it, text) }
        mutable.update { it.copy(draft = "") }
        sendText(text)
    }

    /**
     * Edits the message [clientMessageId], which the agent has not read: it and the ones after it leave
     * the queue, and its text replaces the draft. Too late, or without the server, nothing changes.
     */
    fun startEdit(clientMessageId: String) {
        val state = mutable.value
        if (state.edit != null || state.rewind != null) return
        mutable.update { it.copy(edit = QueuedEdit(clientMessageId), problem = null) }
        viewModelScope.launch {
            val chat = coroutineContext.job
            withContext(NonCancellable) {
                val result = source.beginEdit(clientMessageId)
                if (!chat.isActive) {
                    if (result is QueueEditor.Edit.Open) source.cancelEdit()
                    return@withContext
                }
                mutable.update {
                    when (result) {
                        is QueueEditor.Edit.Open -> it.copy(edit = QueuedEdit(clientMessageId, it.draft, open = true), draft = result.text)
                        QueueEditor.Edit.AlreadyRead -> it.copy(edit = null, problem = ChatProblem.EditTooLate)
                        is QueueEditor.Edit.Failed -> it.copy(edit = null, problem = ChatProblem.EditFailed(result.error))
                    }
                }
            }
        }
    }

    /** Leaves the edit: the original goes back to the queue, and the composer gets its draft back. */
    fun cancelEdit() {
        val edit = mutable.value.edit?.takeIf { it.open && !it.saving } ?: return
        source.cancelEdit()
        mutable.update { it.copy(edit = null, draft = edit.draft) }
    }

    private fun saveEdit(edit: QueuedEdit, text: String) {
        if (edit.saving) return
        mutable.update { it.copy(edit = edit.copy(saving = true)) }
        viewModelScope.launch {
            withContext(NonCancellable) {
                val saved = source.saveEdit(edit.clientMessageId, text)
                mutable.update {
                    if (saved) it.copy(edit = null, draft = it.edit?.draft ?: edit.draft) else it.copy(edit = null, problem = ChatProblem.EditTooLate)
                }
            }
        }
    }

    /** Opens a rewind at the bubble [key] if one is offered (S1): its text replaces the draft (S2). */
    fun startRewind(key: String) {
        val state = mutable.value
        val bubble = state.messages.firstOrNull { it.key == key } ?: return
        if (!state.canRewind(bubble)) return
        mutable.update {
            it.copy(rewind = Rewind(key, bubble.id!!, it.draft, sending = false), draft = bubble.rewindText(), problem = null)
        }
    }

    /** Leaves the rewind without erasing anything and gives the composer its previous draft back (S2). */
    fun cancelRewind() = mutable.update { it.endRewind() }

    private fun ChatState.endRewind(): ChatState =
        rewind?.takeIf { !it.sending }?.let { copy(rewind = null, draft = it.draft) } ?: this

    /**
     * S3: ONE request. On success the rewound bubble and all after it go (also the ones without
     * id), the device copy is dropped and the new message waits as pending. It needs the network:
     * no network, or a refusal, leaves everything as it was, with the problem shown. A lost answer
     * is checked against the server's copy, since the server may have erased already.
     */
    private fun sendRewind(rewind: Rewind, text: String) {
        if (rewind.sending) return
        mutable.update { it.copy(rewind = rewind.copy(sending = true), problem = null) }
        truncatedFrom = null
        viewModelScope.launch {
            withContext(NonCancellable) {
                when (val result = source.sendRewind(text, rewind.fromId)) {
                    is ApiResult.Ok -> {
                        // The stream can outrun this answer: the messages may be gone already, and the new one here.
                        if (truncatedFrom != rewind.fromId) {
                            source.dropFrom(rewind.fromId)
                            show { truncated(rewind.fromId) }
                        }
                        val bubble = ChatBubble("local-${localKeys++}", ChatRole.USER, text, pending = true, sentAt = clock())
                        show { sent(bubble, place = rewind.fromId - 1).taken(bubble.key, result.value.messageId) }
                        mutable.update { it.copy(rewind = null, draft = it.rewind?.draft ?: rewind.draft) }
                    }
                    is ApiResult.HttpError ->
                        if (result.error == INVALID_REWIND) reconcileRewind(rewind, text, result) else rewindRefused(rewind, result)
                    is ApiResult.NetworkError -> reconcileRewind(rewind, text, result)
                }
            }
        }
    }

    private fun rewindRefused(rewind: Rewind, error: ApiResult<Nothing>) = mutable.update {
        it.copy(rewind = (it.rewind ?: rewind).copy(sending = false), problem = ChatProblem.RewindFailed(error))
    }

    /**
     * What happened to a rewind the server's answer does not settle: a lost answer (the server
     * may have erased already) or a `rebobinado_invalido` (the message may be gone). Nothing is
     * erased here until the copy, brought up to date, shows the message gone:
     * - still there: nothing happened. A lost answer keeps the rewind; a refusal closes it.
     * - gone, the copy reaching back to it: the erase stands. What was typed stays in the composer
     *   unless the copy already holds it as the new message.
     * - unknown (no catch-up, or a copy that does not reach back): a lost answer says so and keeps
     *   the rewind; a refusal closes it.
     * A refusal always keeps what was typed and shows why.
     */
    private suspend fun reconcileRewind(rewind: Rewind, text: String, error: ApiResult<Nothing>) {
        val refused = error is ApiResult.HttpError
        fun undecided(problem: ChatProblem) = mutable.update {
            if (refused) it.copy(rewind = null, problem = problem) else it.copy(rewind = (it.rewind ?: rewind).copy(sending = false), problem = problem)
        }
        if (source.catchUp() !is ApiResult.Ok) {
            return undecided(if (refused) ChatProblem.RewindFailed(error) else ChatProblem.RewindUnconfirmed)
        }
        val now = copyNow()
        when {
            rewind.fromId in now -> undecided(ChatProblem.RewindFailed(error))
            now.hasOlder && (now.oldest ?: Long.MAX_VALUE) > rewind.fromId ->
                undecided(if (refused) ChatProblem.RewindFailed(error) else ChatProblem.RewindUnconfirmed)
            else -> {
                val saved = now.messages.bubbles().any { it.role == ChatRole.USER && it.text == text && (it.id ?: 0) > rewind.fromId }
                show { truncated(rewind.fromId).withCopy(now) }
                mutable.update {
                    it.copy(
                        rewind = null,
                        draft = if (saved) it.rewind?.draft ?: rewind.draft else it.draft,
                        problem = if (refused) ChatProblem.RewindFailed(error) else null,
                    )
                }
            }
        }
    }

    /** A message sent from here goes at the end of the conversation: opened on an older window, it goes back to the newest first. */
    private fun leaveWindow() {
        if (mutable.value.newerCursor != null) goToNewest()
    }

    private fun sendText(text: String) {
        leaveWindow()
        if (isWaiting()) {
            // Earlier messages still wait for the network: this one goes behind them, in order.
            mutable.update { it.copy(problem = null) }
            // Kept even if the person leaves the chat right away.
            viewModelScope.launch { withContext(NonCancellable) { source.queue(text) } }
            return
        }
        sendNow(text) { key, error -> unsent(key, text, error) }
    }

    /**
     * Shows a message as sent and sends it. Without network it stops showing here: it waits in the
     * queue. [refused] takes it back when the server said no, or its files could not be read.
     */
    private fun sendNow(
        text: String,
        files: List<Upload> = emptyList(),
        voice: Upload? = null,
        taken: () -> Unit = {},
        refused: (key: String, error: ApiResult<Nothing>) -> Unit,
    ) {
        val key = "local-${localKeys++}"
        val clientId = UUID.randomUUID().toString()
        val bubble = ChatBubble(
            key, ChatRole.USER, text, files.map(Upload::shown),
            pending = true, clientMessageId = clientId, voice = voice != null, sentAt = clock(),
        )
        mutable.update { it.copy(problem = null) }
        show { sent(bubble) }
        // Leaving the chat while the message is on its way does not stop it.
        viewModelScope.launch {
            val chat = coroutineContext.job
            withContext(NonCancellable) {
                val result = try {
                    source.send(text, files, voice, clientId, wanted = { chat.isActive })
                } catch (_: IOException) {
                    return@withContext refused(key, ApiResult.NetworkError(IOException("Not kept")))
                }
                when (result) {
                    is ApiResult.Ok -> {
                        taken()
                        show { taken(key, result.value.messageId) }
                        // A voice note kept without a turn stays in the conversation, unanswered.
                        result.value.warning?.let { warning -> mutable.update { it.copy(problem = ChatProblem.VoiceNotTranscribed(warning)) } }
                    }
                    is ApiResult.HttpError -> refused(key, result)
                    is ApiResult.NetworkError -> {
                        taken()
                        show { unsent(key) }
                    }
                }
            }
        }
    }

    /**
     * Sends what another app shared (S12): its text and files as one message. Without network it
     * waits on the device with its files, encrypted (S16); one whose files cannot be kept is
     * reported and its text returns to the draft.
     */
    fun sendShared(text: String, files: List<SharedFile>) {
        val body = text.trim()
        if (files.isEmpty()) {
            // Only text (a link, a note): it is a message like any other, and can wait for the network.
            if (body.isNotEmpty()) sendText(body)
            return
        }
        val opener = requireNotNull(picked) { "No PickedFiles to read the files from" }
        leaveWindow()
        val uploads = files.map(opener::open)
        if (queueBehindWaiting(body, uploads, voice = null, files)) return
        // Sent or waiting, a sealed copy of the files is in the queue: the picked ones are let go.
        sendNow(body, uploads, taken = { opener.release(files) }) { key, error -> unsent(key, body, error, files) }
    }

    /** The screen put [ChatState.returnedFiles] back in the composer. */
    fun filesReturned() = mutable.update { it.copy(returnedFiles = emptyList()) }

    /** The screen took [texts] of [ChatState.returnedTexts]. */
    fun textsReturned(texts: List<String>) = mutable.update { it.copy(returnedTexts = it.returnedTexts.drop(texts.size)) }

    /** The screen took [notes] of [ChatState.returnedVoices]. */
    fun voicesReturned(notes: List<Upload>) = mutable.update { it.copy(returnedVoices = it.returnedVoices - notes.toSet()) }

    /**
     * Sends a voice note (S11). Without network it waits on the device, encrypted, like text
     * (S16); one the server refuses is reported.
     */
    fun sendVoice(voice: Upload) {
        leaveWindow()
        if (queueBehindWaiting("", emptyList(), voice)) return
        sendNow("", voice = voice) { key, error -> unsentVoice(key, voice, error) }
    }

    /**
     * Earlier messages still wait for the network: this one goes behind them, in order, without
     * trying the server first. False when nothing waits.
     */
    private fun queueBehindWaiting(text: String, files: List<Upload>, voice: Upload?, picked: List<SharedFile> = emptyList()): Boolean {
        if (!isWaiting()) return false
        mutable.update { it.copy(problem = null) }
        viewModelScope.launch {
            withContext(NonCancellable) {
                try {
                    source.queue(text, files, voice)
                    if (picked.isNotEmpty()) this@ChatViewModel.picked?.release(picked)
                } catch (_: IOException) {
                    mutable.update {
                        it.withBack(text).copy(
                            problem = ChatProblem.SendFailed(ApiResult.NetworkError(IOException("Not kept"))),
                            returnedFiles = it.returnedFiles + picked,
                            returnedVoices = it.returnedVoices + listOfNotNull(voice),
                        )
                    }
                }
            }
        }
        return true
    }

    private fun unsentVoice(key: String, voice: Upload, error: ApiResult<Nothing>) {
        show { unsent(key) }
        mutable.update { it.copy(problem = ChatProblem.SendFailed(error), returnedVoices = it.returnedVoices + voice) }
    }

    private var voiceJob: Job? = null

    /** Ids of tracks of this session in the app-wide player: `server/session/key`. */
    private val trackPrefix get() = "${source.serverId}/${source.sessionId}/"

    /**
     * An attachment as a file on this device (S5): from the cache, or streamed into it once.
     * Null when it cannot be fetched now.
     */
    suspend fun attachmentFile(file: Attachment): File? =
        media?.obtain(MediaKey(source.serverId, file.fileId), file.name) { target ->
            source.downloadTo(file.fileId, target) is ApiResult.Ok
        }

    /**
     * Like [attachmentFile], with the file pinned from before it is fetched: it cannot be evicted
     * between being returned and being used. The caller closes the pin; null when it cannot be fetched.
     */
    private suspend fun attachmentPinned(file: Attachment): PinnedFile? =
        media?.obtainPinned(MediaKey(source.serverId, file.fileId), file.name) { target ->
            source.downloadTo(file.fileId, target) is ApiResult.Ok
        }

    /** [file] as Coil's model: loaded from the cache, downloaded into it first if needed (S6). */
    /** An artifact attachment unpacked to show (artifacts-iart); null when its file cannot be fetched now. */
    suspend fun artifact(file: Attachment): ArtifactResult? {
        val store = artifacts ?: return null
        val zip = attachmentFile(file) ?: return null
        return withContext(Dispatchers.IO) { store.open("${source.serverId}/${file.fileId}", zip) }
    }

    /** Whether artifacts can be shown inline here. */
    val showsArtifacts: Boolean get() = artifacts != null && media != null

    fun mediaImage(file: Attachment): MediaImage = MediaImage("${source.serverId}/${file.fileId}") { attachmentFile(file) }

    /** Keeps [file] in the cache while it is on screen or playing; close the pin when it is not. */
    fun pinAttachment(file: Attachment): MediaPin =
        media?.pin(MediaKey(source.serverId, file.fileId)) ?: MediaPin {}

    /** What the app-wide player holds, as this chat shows it (S7): the bubble playing, paused or being fetched. */
    private fun onPlayback(playback: AudioPlayback?) = mutable.update { state ->
        val mine = playback?.takeIf { it.trackId.startsWith(trackPrefix) }
        when {
            mine != null -> state.copy(voice = VoicePlayback(mine.trackId.removePrefix(trackPrefix), loading = false, paused = !mine.playing))
            // Still being fetched: the player does not hold it yet.
            state.voice?.loading == true -> state
            else -> state.copy(voice = null)
        }
    }

    /**
     * Plays the voice note of the bubble [key], or pauses it if it is the one playing (CA-9). One
     * sound at a time, in the app-wide player. [subtitle] is the notification's text.
     */
    fun toggleVoice(key: String, subtitle: String? = null) {
        val file = mutable.value.messages.firstOrNull { it.key == key }
            ?.attachments?.firstOrNull { it.mime.startsWith("audio/") } ?: return
        togglePlayback(file, subtitle, speech = true)
    }

    /** Plays an audio file the agent sent (S18), or pauses it if it is the one playing. */
    fun toggleAudio(file: Attachment, subtitle: String? = null) = togglePlayback(file, subtitle)

    /**
     * Plays [file] and, with the cascade on, the session's later audios (audio-cascade S2). A voice
     * note and an audio file are both tracked by their file (S8): `file:<id>` is what [ChatState.voice] says.
     */
    private fun togglePlayback(file: Attachment, subtitle: String?, speech: Boolean = false) {
        val player = player ?: return
        val key = "file:${file.fileId}"
        val id = trackPrefix + key
        val current = player.current.value
        if (current?.trackId == id) {
            // Playing: a tap pauses it. Paused, here or from the notification: a tap resumes it.
            if (current.playing) player.pause() else player.resume()
            return
        }
        val messageId = mutable.value.messages.firstOrNull { m -> m.attachments.any { it.fileId == file.fileId } }?.id
        voiceJob?.cancel()
        mutable.update { it.copy(voice = VoicePlayback(key, loading = true)) }
        voiceJob = viewModelScope.launch {
            val audio = attachmentPinned(file)
            var started = false
            if (audio != null) {
                val pin = audio.pin
                try {
                    val title = mutable.value.title
                    started = player.play(
                        AudioTrack(
                            id = id,
                            file = audio.file,
                            title = file.name,
                            subtitle = subtitle ?: mutable.value.title,
                            chat = ChatTarget(source.serverId, source.sessionId, mutable.value.title),
                            // The player owns it from here: the file stays while it is the track loaded.
                            pin = pin,
                            speech = speech,
                            messageId = messageId,
                        ),
                        after = CascadeFrom(
                            source.serverId,
                            FilesQuery(sessionId = source.sessionId, order = FilesOrder.OLDEST),
                            mapOf(source.sessionId to TrackLabel(title, subtitle ?: title)),
                        ),
                    )
                } finally {
                    // Not played (refused, or this was cancelled while the player connected): nobody else
                    // will close it. Closing twice is harmless, so a refusal that closed it already is fine.
                    if (!started) pin.close()
                }
            }
            if (!started) mutable.update { it.copy(voice = null, problem = ChatProblem.VoicePlaybackFailed) }
        }
    }

    /** The app-wide player while the track it holds is one of this chat's; another chat's is not ours to touch. */
    private fun loadedPlayer(): AudioPlayer? =
        player?.takeIf { it.current.value?.trackId?.startsWith(trackPrefix) == true }

    /** Stops and unloads this chat's track, playing or paused: its bubble goes back to rest. */
    fun stopPlayback() {
        loadedPlayer()?.stop()
    }

    /** Moves this chat's loaded track (the bubble's slider). */
    fun seekPlayback(positionMs: Long) {
        loadedPlayer()?.seekTo(positionMs)
    }

    /** Where this chat's loaded track is, for the bubble's slider; null when none is loaded. */
    fun playbackProgress(): AudioProgress? = loadedPlayer()?.progress()

    /**
     * Opens [file] in the system's default app (S9): fetched into the cache once, then the screen is
     * asked to start the viewer ([ChatState.openRequest]). One at a time.
     */
    fun openAttachment(file: Attachment) = handOut(file, share = false)

    /** Like [openAttachment], for the system's share sheet: the file is fetched first if needed. */
    fun shareAttachment(file: Attachment) = handOut(file, share = true)

    private fun handOut(file: Attachment, share: Boolean) {
        if (mutable.value.opening != null) return
        mutable.update { it.copy(opening = file.fileId, problem = null) }
        viewModelScope.launch {
            val local = attachmentPinned(file)
            mutable.update {
                if (local == null) it.copy(opening = null, problem = ChatProblem.OpenFailed(file.name))
                else it.copy(opening = null, openRequest = OpenRequest(local.file, file.name, file.mime, local.pin, share))
            }
        }
    }

    /** The screen started the viewer, or [noApp] could be found to handle the file. */
    fun openHandled(noApp: Boolean) {
        mutable.value.openRequest?.pin?.close()
        mutable.update {
            it.copy(openRequest = null, problem = if (noApp && it.openRequest != null) ChatProblem.NoAppToOpen(it.openRequest.name) else it.problem)
        }
    }

    /** What the chat holds that must be given back when it goes away: the file of a pending open. */
    internal fun release() {
        // Leaving in the middle of an edit sends the original.
        if (mutable.value.edit?.let { it.open && !it.saving } == true) source.cancelEdit()
        mutable.value.openRequest?.pin?.close()
    }

    override fun onCleared() = release()

    /** Saves [file] where the person chose ([target], from the system's save dialog) (S18). */
    fun saveAttachment(file: Attachment, target: String) {
        val saver = saver ?: return
        viewModelScope.launch {
            val local = attachmentFile(file)
            val saved = local != null && try {
                saver.write(target, local)
                true
            } catch (_: IOException) {
                false
            }
            mutable.update { it.copy(problem = if (saved) ChatProblem.FileSaved(file.name) else ChatProblem.SaveFailed(file.name)) }
        }
    }

    /** The person could not be asked where to save [file]. */
    fun notSaved(file: Attachment) = mutable.update { it.copy(problem = ChatProblem.SaveFailed(file.name)) }

    fun retryQueued(id: Long) {
        // Cleared and scheduled together, even if the person leaves the chat right away.
        viewModelScope.launch { withContext(NonCancellable) { source.retryQueued(id) } }
    }

    fun cancelQueued(id: Long) {
        viewModelScope.launch { source.cancelQueued(id) }
    }

    /**
     * Puts [text] back in the draft, or apart if there is another. While a message is being corrected
     * that is the draft that waits for it to end: never the box, which has the other message.
     */
    private fun ChatState.withBack(text: String): ChatState {
        fun before(draft: String) = listOf(text, draft).filter(String::isNotBlank).joinToString("\n\n")
        val edit = edit?.takeIf(QueuedEdit::open)
        return when {
            text.isEmpty() -> this
            edit != null -> copy(edit = edit.copy(draft = before(edit.draft)))
            rewind != null -> copy(rewind = rewind.copy(draft = before(rewind.draft)))
            draft.isEmpty() -> copy(draft = text)
            else -> copy(returnedTexts = returnedTexts + text)
        }
    }

    /** Takes back a message the server did not accept and returns its text to the draft. */
    private fun unsent(key: String, text: String, error: ApiResult<Nothing>, files: List<SharedFile> = emptyList()) {
        show { unsent(key) }
        mutable.update {
            it.withBack(text).copy(
                problem = ChatProblem.SendFailed(error),
                returnedFiles = it.returnedFiles + files,
            )
        }
    }

    fun stop() {
        if (mutable.value.turn?.stopping == true) return
        show { stopping(true) }
        viewModelScope.launch {
            val answer = source.cancel()
            // The turn ended meanwhile, or another one runs: this answer is not about it.
            if (mutable.value.turn?.stopping != true) return@launch
            when {
                answer !is ApiResult.Ok -> {
                    show { stopping(false) }
                    mutable.update { it.copy(problem = ChatProblem.StopFailed) }
                }
                // No turn was running: its end was missed here.
                !answer.value -> {
                    show { ended() }
                    catchUp()
                }
            }
        }
    }

    fun problemShown() = mutable.update { it.copy(problem = null) }

    fun markUnread() {
        if (mutable.value.markingUnread) return
        mutable.update { it.copy(markingUnread = true) }
        viewModelScope.launch {
            val marked = source.markUnread()
            mutable.update {
                if (marked) it.copy(markedUnread = true)
                else it.copy(markingUnread = false, problem = ChatProblem.MarkUnreadFailed)
            }
        }
    }

    fun askRename() = mutable.update { it.copy(rename = RenameDialog(busy = false)) }

    fun dismissRename() = mutable.update { it.copy(rename = null) }

    fun confirmRename(title: String) {
        if (mutable.value.rename?.busy != false) return
        mutable.update { it.copy(rename = RenameDialog(busy = true)) }
        viewModelScope.launch {
            val renamed = source.rename(title)
            mutable.update {
                if (renamed == null) it.copy(rename = null, problem = ChatProblem.RenameFailed)
                else it.copy(rename = null, title = renamed.title ?: it.title)
            }
        }
    }

    fun askDelete() = mutable.update { it.copy(delete = DeleteDialog(pending = null, busy = false)) }

    fun dismissDelete() = mutable.update { it.copy(delete = null) }

    /** null asks the server; true learns the unlearned messages first; false does not (S4). */
    fun confirmDelete(consolidate: Boolean?) {
        val dialog = mutable.value.delete ?: return
        if (dialog.busy) return
        mutable.update { it.copy(delete = dialog.copy(busy = true)) }
        viewModelScope.launch {
            when (val result = source.delete(consolidate)) {
                is ApiResult.Ok -> mutable.update { it.copy(delete = null, deleted = true) }
                is ApiResult.HttpError ->
                    if (result.error == GONE) {
                        // Deleted elsewhere meanwhile: what was asked is already true.
                        mutable.update { it.copy(delete = null, deleted = true) }
                    } else if (result.error == UNLEARNED && consolidate == null) {
                        mutable.update { it.copy(delete = DeleteDialog(pending = result.pending, busy = false)) }
                    } else {
                        mutable.update { it.copy(delete = null, problem = ChatProblem.DeleteFailed(result.error)) }
                    }
                is ApiResult.NetworkError -> mutable.update { it.copy(delete = null, problem = ChatProblem.DeleteFailed(null)) }
            }
        }
    }

    private suspend fun load() {
        // Still deciding where to open: that shows the copy, and only that.
        if (held) return Unit.also { source.catchUp() }
        mutable.update { it.copy(loading = true, problem = null) }
        // The end of the turn may have been missed: Stop can be pressed again, and finds out.
        show { stopping(false) }
        val done = catchUp()
        mutable.update { it.copy(loading = false, problem = if (done) it.problem else ChatProblem.LoadFailed) }
    }

    /**
     * Brings the copy up to date, quietly, and lets its rows take the place of the steps shown live.
     * False when the server could not be asked: the screen stays as it is.
     */
    private suspend fun catchUp(): Boolean {
        if (source.catchUp() !is ApiResult.Ok) return false
        if (held) return true
        showCopy { fromCopy() }
        meetCopy()
        return true
    }

    private suspend fun onEvent(event: ServerEvent) {
        when (event) {
            ServerEvent.Resync -> return load()
            is ServerEvent.SessionUpdated -> if (event.session.id == source.sessionId) {
                mutable.update { it.copy(title = event.session.title ?: it.title) }
            }
            is ServerEvent.SessionDeleted -> if (event.sessionId == source.sessionId) {
                mutable.update { it.copy(deleted = true) }
            }
            // The device copy is dropped by the live events for every session; here only the screen.
            is ServerEvent.MessagesTruncated -> if (event.sessionId == source.sessionId) {
                truncatedFrom = event.fromId
                show { truncated(event.fromId) }
                // What came after the erase may be in the copy already, and went with it.
                if (!held) viewModelScope.launch { showCopy() }
            }
            else -> if (event.sessionIdOrNull() == source.sessionId) onSessionEvent(event)
        }
    }

    private suspend fun onSessionEvent(event: ServerEvent) {
        when (event) {
            is ServerEvent.MessageCreated -> {
                // The copy holds it already. Without an id (an older server) it does not: ask for it.
                if (event.message.id == null) viewModelScope.launch { catchUp() }
                val seq = event.seq ?: return
                // Not read while newer history is still to be paged in, as this one is not on screen, nor while nobody looks.
                if (content.newer != null || !inSight.value) unreadSeq = maxOf(seq, unreadSeq ?: seq) else source.markRead(seq)
            }
            // A turn running ends the chance to rewind (S1): an open rewind is cancelled, but not our own sending.
            is ServerEvent.TurnStarted -> {
                mutable.update { it.endRewind() }
                // Another turn, even if the end of the one asked to stop was missed.
                show { started(clock()).stopping(false) }
            }
            is ServerEvent.TurnThinking -> show { doing(clock()) { it.copy(thinking = true) } }
            is ServerEvent.TurnIntermediate -> show { saying(clock(), event.text) }
            is ServerEvent.ToolStarted -> {
                show { calling(clock(), event.name) }
                askToolDetail()
            }
            is ServerEvent.ToolFinished -> {
                show { called(clock(), event.name, event.ok) }
                askToolDetail()
            }
            is ServerEvent.TurnFinished -> {
                toolDetailOver()
                show { ended() }
                // Not awaited: a slow page must not hold back the events behind this one.
                viewModelScope.launch { catchUp() }
            }
            is ServerEvent.TurnFailed -> {
                toolDetailOver()
                show { ended() }
                mutable.update { it.copy(problem = ChatProblem.TurnFailed(event.errorClass)) }
                viewModelScope.launch { catchUp() }
            }
            else -> Unit
        }
    }

    private var toolDetailJob: Job? = null

    /** How many times this turn's detail was asked for. */
    private var toolDetailAsked = 0

    /** [toolDetailJob] has not asked yet: what comes now is in its answer too. */
    private var toolDetailWaiting = false

    /**
     * Brings the copy up to date once the burst of tool events settles: the server writes each call
     * before it runs and its result when it ends, and the calls on screen take their detail from there.
     *
     * A long turn asks less often after a while: the server takes 60 requests a minute, and an agent
     * that calls a tool every second would use them all.
     */
    private fun askToolDetail() {
        val often = toolDetailAsked < TOOL_DETAIL_OFTEN
        if (often) toolDetailJob?.cancel() else if (toolDetailWaiting) return
        toolDetailWaiting = true
        toolDetailJob = viewModelScope.launch {
            delay(if (often) TOOL_DETAIL_DELAY_MS else TOOL_DETAIL_SPACED_MS)
            toolDetailWaiting = false
            toolDetailAsked++
            source.catchUp()
        }
    }

    private fun toolDetailOver() {
        toolDetailJob?.cancel()
        toolDetailWaiting = false
        toolDetailAsked = 0
    }

    private companion object {
        const val UNLEARNED = "sin_consolidar"
        const val GONE = "sesion_no_encontrada"
        const val INVALID_REWIND = "rebobinado_invalido"
        const val NOT_FOUND = "mensaje_no_encontrado"
    }
}

/** A file on its way, shown like the server's attachments until the server's copy replaces it. */
internal fun Upload.shown(): Attachment =
    Attachment("", fileName, mimeType, runCatching { body.contentLength() }.getOrDefault(-1L))

private fun ServerEvent.sessionIdOrNull(): String? = when (this) {
    is ServerEvent.MessageCreated -> sessionId
    is ServerEvent.TurnStarted -> sessionId
    is ServerEvent.TurnThinking -> sessionId
    is ServerEvent.TurnIntermediate -> sessionId
    is ServerEvent.ToolStarted -> sessionId
    is ServerEvent.ToolFinished -> sessionId
    is ServerEvent.TurnFinished -> sessionId
    is ServerEvent.TurnFailed -> sessionId
    is ServerEvent.InflightAck -> sessionId
    is ServerEvent.UnreadChanged -> sessionId
    else -> null
}
