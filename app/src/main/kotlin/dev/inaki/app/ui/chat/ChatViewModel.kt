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
import dev.inaki.core.api.AgentFileBody
import dev.inaki.core.api.Attachment
import dev.inaki.core.api.Message
import dev.inaki.core.api.DownloadedFileInfo
import dev.inaki.core.api.MessageBody
import dev.inaki.core.api.MessagePage
import dev.inaki.core.api.SendResult
import dev.inaki.core.api.SendState
import dev.inaki.core.api.Session
import dev.inaki.core.api.Upload
import dev.inaki.core.events.ServerEvent
import dev.inaki.core.outbox.QueuedMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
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
interface ChatSource {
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

    /**
     * Asks the server for what comes after the last message held, stores it on this device, and
     * gives what is stored, newest first (chat-sync S1). The one way the chat gets up to date.
     */
    suspend fun latest(): ApiResult<MessagePage>

    /** The page right before [before], kept on this device when it continues what is there. */
    suspend fun olderPage(before: Long): ApiResult<MessagePage>

    /** The server's newest page, neither stored nor mixed with what is: what the server holds right now. */
    suspend fun newestPage(): ApiResult<MessagePage>

    /** The page holding [messageId] with neighbours on both sides (`around`); 404 `mensaje_no_encontrado` if it is gone. */
    suspend fun pageAround(messageId: Long): ApiResult<MessagePage>

    /** The page of messages right after [messageId], towards the newest (`after`). */
    suspend fun pageAfter(messageId: Long): ApiResult<MessagePage>

    /** The session's messages kept on this device (offline history), oldest first. */
    suspend fun cached(): List<Message>

    /** Brings the device copy up to date without showing it: the chat is on an older window. */
    suspend fun catchUp() = Unit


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

    /** This session's messages waiting on the device for the network (S10), oldest first. */
    val queued: Flow<List<QueuedMessage>>

    /**
     * Keeps [text], and any [files] or [voice] note, until there is network, then sends them
     * (S10, S16). Files that cannot be read are an IOException, and nothing is kept.
     */
    suspend fun queue(text: String, files: List<Upload> = emptyList(), voice: Upload? = null)

    suspend fun cancelQueued(id: Long)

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
    /** Joined a turn already running: the agent takes it into account. */
    val acknowledged: Boolean = false,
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
    /** The newest history message before the turn: the turn's calls are the ones after it. */
    val after: Long? = null,
    /** Calls already folded out of [items] into the conversation, oldest first. */
    val foldedTools: Int = 0,
)

sealed interface ChatProblem {
    data object LoadFailed : ChatProblem
    data class SendFailed(val error: ApiResult<Nothing>) : ChatProblem

    /** A rewind that did not happen (no network, a turn running, an invalid message): nothing was erased. */
    data class RewindFailed(val error: ApiResult<Nothing>) : ChatProblem

    /** The rewind's answer was lost and the server could not be asked whether it took it. */
    data object RewindUnconfirmed : ChatProblem

    /** A voice note the server could not turn into text (`voz_deshabilitada`, ...). */
    data class VoiceNotTranscribed(val warning: String) : ChatProblem
    data class TurnFailed(val errorClass: String?) : ChatProblem

    /** The answer's stream ended without an outcome (ephemeral turns). */
    data object TurnInterrupted : ChatProblem
    data class DeleteFailed(val errorClass: String?) : ChatProblem
    data object RenameFailed : ChatProblem
    data object MarkUnreadFailed : ChatProblem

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
    /** Written without network: waiting on this device to be sent (S10). */
    val queued: List<QueuedMessage> = emptyList(),
    /** Picked files a send gave back (the server refused them): they return to the composer. */
    val returnedFiles: List<SharedFile> = emptyList(),
    /** Rewinding to one of the person's messages: it and the ones after it show grayed out. */
    val rewind: Rewind? = null,
    /** Newer messages exist past the last one shown (opened on a message): pass this as `after`. Null at the newest. */
    val newerCursor: Long? = null,
    val loadingNewer: Boolean = false,
    /** Opened on a given message: the list does not jump to the bottom by itself while this is set. */
    val anchored: Boolean = false,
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
) {
    /** The agent's messages from the "new messages" line on: the person's own and tool calls are not new to read (first-unread S3). */
    fun newCount(): Int {
        val start = messages.indexOfFirst { it.key == newFromKey }
        if (newFromKey == null || start < 0) return 0
        return messages.subList(start, messages.size).count { it.role == ChatRole.AGENT }
    }

    /**
     * Whether [bubble] can be rewound to (S1): the person's own message that has a server id and is
     * not pending, while no turn runs, nothing waits for the network and no rewind is open.
     */
    fun canRewind(bubble: ChatBubble): Boolean =
        bubble.role == ChatRole.USER && bubble.id != null && !bubble.pending &&
            turn == null && queued.isEmpty() && rewind == null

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
internal fun ChatBubble.rewindText(): String = (if (voice) transcription else null) ?: text

/**
 * How long a tool event waits before the history is asked for the call's detail: a burst of
 * events (calls chained one after another) asks once.
 */
internal const val TOOL_DETAIL_DELAY_MS = 300L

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
) : ViewModel() {
    private val mutable = MutableStateFlow(ChatState(title))
    val state: StateFlow<ChatState> = mutable.asStateFlow()

    private var localKeys = 0

    /** Rewinds seen: a page asked for before one of them may hold erased messages. */
    private var truncations = 0

    /** Messages that arrived live while newer history is still to be paged in: shown when it is reached. */
    private val held = mutableListOf<Pair<Message, Long?>>()

    /** Bumped when the window on the history is replaced: an answer for an older one is dropped. */
    private var windowId = 0

    private var highlightJob: Job? = null

    init {
        // A deleted session forgets its draft.
        viewModelScope.keepDraft(draft, state.map { if (it.deleted) "" else it.draft }) { saved ->
            mutable.update { if (it.draft.isEmpty()) it.copy(draft = saved) else it }
        }
        viewModelScope.launch { source.events.collect(::onEvent) }
        viewModelScope.launch {
            val commands = SlashCommands.forRole(source.role())
            mutable.update { it.copy(commands = commands) }
        }
        viewModelScope.launch { source.reconnected.collect { load() } }
        viewModelScope.launch { source.queued.collect { queued -> mutable.update { it.copy(queued = queued) } } }
        player?.let { audio -> viewModelScope.launch { audio.current.collect(::onPlayback) } }
        viewModelScope.launch {
            val session = source.session()
            if (session?.working == true) mutable.update { it.copy(turn = it.newTurn()) }
            // Read before markOpened, which marks the session read.
            val mark = if (focus == null && readMark != null && source.readsUnread()) readMark.read() else null
            when {
                focus != null -> loadAround(focus)
                mark != null -> openOnUnread(mark)
                else -> load()
            }
            // Kept from now on: markOpened may wait on the network.
            readMark?.let(::keepReadMark)
            source.markOpened()
            // Opened on an older window: the copy is brought up to date all the same, for the next time offline.
            if (mutable.value.anchored) source.catchUp()
        }
    }

    /**
     * Opens on the first message after [mark] (first-unread S2): the page around the mark, with the
     * "new messages" line above what follows it. With the mark's message gone, the server out of reach
     * or nothing after it, the chat opens at the newest, as it would without a mark.
     */
    private suspend fun openOnUnread(mark: Long) {
        val window = ++windowId
        mutable.update { it.copy(loading = true, problem = null) }
        val result = source.pageAround(mark)
        if (window != windowId) return
        val bubbles = (result as? ApiResult.Ok)?.value?.bubbles().orEmpty()
        // After the last bubble the mark covers, the first one the agent made: tool calls go below the line, and
        // what the person wrote is not new to them (a message sent right before leaving has no id yet, so no mark).
        val lastRead = bubbles.indexOfLast { it.id != null && it.id <= mark }
        val after = if (lastRead >= 0) bubbles.drop(lastRead + 1) else bubbles.filter { it.id != null && it.id > mark }
        val first = after.firstOrNull { it.role != ChatRole.USER }
        if (result !is ApiResult.Ok || first == null) {
            windowId++
            return load()
        }
        held.clear()
        mutable.update { state ->
            state.copy(
                messages = bubbles + state.messages.filter { it.pending },
                olderCursor = result.value.next,
                newerCursor = result.value.recientes,
                loading = false,
                loadingNewer = false,
                loadingOlder = false,
                anchored = true,
                newFromKey = first.key,
                unreadScroll = true,
            )
        }
    }

    /** The screen scrolled to the "new messages" line. */
    fun unreadHandled() = mutable.update { it.copy(unreadScroll = false) }

    /**
     * Keeps the newest message shown as read while the chat is open (first-unread S1): only once the
     * newest end of the history is loaded, as the server marks the whole session read meanwhile.
     */
    private fun keepReadMark(mark: ReadMark) {
        viewModelScope.launch {
            state.map { if (it.newerCursor == null) it.messages.mapNotNull { bubble -> bubble.id }.maxOrNull() else null }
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
                    mutable.update { state ->
                        val known = state.messages.mapNotNull { it.id }.toSet()
                        val older = result.value.bubbles().filter { it.id == null || it.id !in known }
                        state.copy(messages = older + state.messages, olderCursor = result.value.next, loadingOlder = false)
                    }
                }
                else -> if (window == windowId) mutable.update { it.copy(loadingOlder = false, problem = ChatProblem.LoadFailed) }
            }
        }
    }

    /**
     * The next newer page, while the chat was opened on a message and the newest is not reached
     * (media-library S9). Reaching it brings in what arrived live meanwhile, in order.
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
                    val reached = result.value.recientes == null
                    mutable.update { state ->
                        val known = state.messages.mapNotNull { it.id }.toSet()
                        val newer = result.value.bubbles().filter { it.id == null || it.id !in known }
                        state.copy(
                            messages = state.messages + newer,
                            newerCursor = result.value.recientes,
                            loadingNewer = false,
                            anchored = state.anchored && !reached,
                        )
                    }
                    if (reached) releaseHeld()
                }
                else -> if (window == windowId) mutable.update { it.copy(loadingNewer = false, problem = ChatProblem.LoadFailed) }
            }
        }
    }

    /**
     * Back to the normal chat: the newest page replaces the window opened on a message. When that
     * window already reaches the newest, it stays and the list follows new messages again.
     */
    fun goToNewest() {
        val state = mutable.value
        if (!state.anchored && state.newerCursor == null) return
        if (state.newerCursor == null) {
            highlightJob?.cancel()
            mutable.update { it.copy(anchored = false, focusId = null, highlightOn = false, unreadScroll = false) }
            return
        }
        windowId++
        held.clear()
        highlightJob?.cancel()
        mutable.update {
            it.copy(
                messages = it.messages.filter { bubble -> bubble.pending },
                olderCursor = null,
                newerCursor = null,
                loadingNewer = false,
                loadingOlder = false,
                anchored = false,
                focusId = null,
                highlightId = null,
                highlightOn = false,
            )
        }
        viewModelScope.launch { load() }
    }

    /**
     * Shows the message [id] (media-library S9): scrolled to and highlighted when it is already
     * on screen, else the page around it replaces the window (404: the chat opens normally).
     */
    fun focusOn(id: Long) {
        if (mutable.value.messages.any { it.id == id }) return startHighlight(id)
        viewModelScope.launch { loadAround(id) }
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

    private suspend fun loadAround(id: Long) {
        val window = ++windowId
        mutable.update { it.copy(loading = true, problem = null) }
        when (val result = source.pageAround(id)) {
            is ApiResult.Ok -> {
                if (window != windowId) return
                held.clear()
                mutable.update { state ->
                    state.copy(
                        messages = result.value.bubbles() + state.messages.filter { it.pending },
                        olderCursor = result.value.next,
                        newerCursor = result.value.recientes,
                        loading = false,
                        loadingNewer = false,
                        loadingOlder = false,
                        anchored = true,
                    )
                }
                startHighlight(id)
            }
            else -> {
                if (window != windowId) return
                // The message is gone (rewound since) or the server is out of reach: the normal chat.
                windowId++
                load()
                if (result is ApiResult.HttpError && result.error == NOT_FOUND) {
                    mutable.update { if (it.problem == null) it.copy(problem = ChatProblem.MessageNotFound) else it }
                }
            }
        }
    }

    /** The newest is reached: what arrived live while newer history was being paged in takes its place. */
    private suspend fun releaseHeld() {
        val arrived = held.toList()
        held.clear()
        if (arrived.isEmpty()) return
        arrived.forEach { (message, _) -> applyCreated(message) }
        arrived.mapNotNull { it.second }.maxOrNull()?.let { source.markRead(it) }
    }

    fun setDraft(text: String) = mutable.update { it.copy(draft = text) }

    fun send() {
        val text = mutable.value.draft.trim()
        if (text.isEmpty()) return
        mutable.value.rewind?.let { return sendRewind(it, text) }
        mutable.update { it.copy(draft = "") }
        sendText(text)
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
        viewModelScope.launch {
            withContext(NonCancellable) {
                when (val result = source.sendRewind(text, rewind.fromId)) {
                    is ApiResult.Ok -> {
                        truncations++
                        source.dropFrom(rewind.fromId)
                        val key = "local-${localKeys++}"
                        mutable.update { state ->
                            val first = state.messages.indexOfFirst { it.key == rewind.key }
                            val kept = if (first < 0) state.messages else state.messages.take(first)
                            // The stream can outrun this answer: the new message may already be here.
                            val echoed = kept.lastOrNull { it.role == ChatRole.USER }?.let { it.id == null && it.text == text } == true
                            state.copy(
                                messages = if (echoed) kept else kept + ChatBubble(key, ChatRole.USER, text, pending = true, sentAt = clock()),
                                rewind = null,
                                draft = "",
                            )
                        }
                    }
                    is ApiResult.HttpError ->
                        if (result.error == INVALID_REWIND) reconcileRewind(rewind, text, result) else rewindRefused(rewind, result)
                    is ApiResult.NetworkError -> reconcileRewind(rewind, text, result)
                }
            }
        }
    }

    private fun rewindRefused(rewind: Rewind, error: ApiResult<Nothing>) = mutable.update {
        it.copy(rewind = rewind.copy(sending = false), problem = ChatProblem.RewindFailed(error))
    }

    /** The bubble [rewind] starts at and every one after it, gone from the screen. */
    private fun List<ChatBubble>.before(rewind: Rewind): List<ChatBubble> {
        val first = indexOfFirst { it.key == rewind.key }
        return if (first < 0) this else take(first)
    }

    /**
     * What happened to a rewind the server's answer does not settle: a lost answer (the server
     * may have erased already) or a `rebobinado_invalido` (the message may be gone). Nothing is
     * erased here until the server's newest page shows the message gone:
     * - still there: nothing happened. A lost answer keeps the rewind; a refusal closes it.
     * - gone, the page reaching back to it: the erase stands; the page finishes the screen. What
     *   was typed stays in the composer unless the page already holds it as the new message.
     * - unknown (no page, or one that does not reach back): a lost answer says so and keeps the
     *   rewind; a refusal closes it.
     * A refusal always keeps what was typed and shows why.
     */
    private suspend fun reconcileRewind(rewind: Rewind, text: String, error: ApiResult<Nothing>) {
        val refused = error is ApiResult.HttpError
        fun undecided(problem: ChatProblem) = mutable.update {
            if (refused) it.copy(rewind = null, problem = problem) else it.copy(rewind = rewind.copy(sending = false), problem = problem)
        }
        val check = source.newestPage()
        if (check !is ApiResult.Ok) {
            return undecided(if (refused) ChatProblem.RewindFailed(error) else ChatProblem.RewindUnconfirmed)
        }
        val ids = check.value.messages.mapNotNull { it.id }
        val reaches = check.value.next == null || (ids.minOrNull() ?: Long.MAX_VALUE) <= rewind.fromId
        when {
            rewind.fromId in ids -> undecided(ChatProblem.RewindFailed(error))
            !reaches -> undecided(if (refused) ChatProblem.RewindFailed(error) else ChatProblem.RewindUnconfirmed)
            else -> {
                truncations++
                source.dropFrom(rewind.fromId)
                val saved = check.value.bubbles().any { it.role == ChatRole.USER && it.text == text && (it.id ?: 0) > rewind.fromId }
                mutable.update {
                    it.copy(
                        messages = it.messages.before(rewind),
                        rewind = null,
                        draft = if (saved) "" else it.draft,
                        problem = if (refused) ChatProblem.RewindFailed(error) else null,
                    )
                }
                mergeRefreshed(check.value)
            }
        }
    }

    /** A message sent from here goes at the end of the conversation: opened on an older window, it goes back to the newest first. */
    private fun leaveWindow() {
        if (mutable.value.newerCursor != null) goToNewest()
    }

    private fun sendText(text: String) {
        leaveWindow()
        if (mutable.value.queued.any { it.failure == null }) {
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
        mutable.update { it.copy(problem = null).withSent(bubble) }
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
                        val joined = result.value.state == SendState.QUEUED
                        mutable.update { state ->
                            state.mapSent(key) { if (joined) it.copy(acknowledged = true) else it }.copy(
                                // A voice note kept without a turn stays in the conversation, unanswered.
                                problem = result.value.warning?.let(ChatProblem::VoiceNotTranscribed) ?: state.problem,
                            )
                        }
                    }
                    is ApiResult.HttpError -> refused(key, result)
                    is ApiResult.NetworkError -> {
                        taken()
                        mutable.update { it.withoutSent(key) }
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

    /**
     * Sends a voice note (S11). Without network it waits on the device, encrypted, like text
     * (S16); one the server refuses is reported.
     */
    fun sendVoice(voice: Upload) {
        leaveWindow()
        if (queueBehindWaiting("", emptyList(), voice)) return
        sendNow("", voice = voice) { key, error -> unsentVoice(key, error) }
    }

    /**
     * Earlier messages still wait for the network: this one goes behind them, in order, without
     * trying the server first. False when nothing waits.
     */
    private fun queueBehindWaiting(text: String, files: List<Upload>, voice: Upload?, picked: List<SharedFile> = emptyList()): Boolean {
        if (mutable.value.queued.none { it.failure == null }) return false
        mutable.update { it.copy(problem = null) }
        viewModelScope.launch {
            withContext(NonCancellable) {
                try {
                    source.queue(text, files, voice)
                    if (picked.isNotEmpty()) this@ChatViewModel.picked?.release(picked)
                } catch (_: IOException) {
                    mutable.update {
                        it.copy(
                            draft = it.draft.ifEmpty { text },
                            problem = ChatProblem.SendFailed(ApiResult.NetworkError(IOException("Not kept"))),
                            returnedFiles = it.returnedFiles + picked,
                        )
                    }
                }
            }
        }
        return true
    }

    private fun unsentVoice(key: String, error: ApiResult<Nothing>) = mutable.update { state ->
        state.withoutSent(key).copy(problem = ChatProblem.SendFailed(error))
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

    fun retryQueued(id: Long) {
        // Cleared and scheduled together, even if the person leaves the chat right away.
        viewModelScope.launch { withContext(NonCancellable) { source.retryQueued(id) } }
    }

    fun cancelQueued(id: Long) {
        viewModelScope.launch { source.cancelQueued(id) }
    }

    /** Takes back a message the server did not accept and returns its text to the draft. */
    private fun unsent(key: String, text: String, error: ApiResult<Nothing>, files: List<SharedFile> = emptyList()) = mutable.update { state ->
        state.withoutSent(key).copy(
            draft = state.draft.ifEmpty { text },
            problem = ChatProblem.SendFailed(error),
            returnedFiles = state.returnedFiles + files,
        )
    }

    fun stop() {
        viewModelScope.launch { source.cancel() }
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
        // Opened on an older window of the history: a reconnect does not pull it to the newest page.
        if (mutable.value.newerCursor != null) return
        mutable.update { it.copy(loading = true, problem = null) }
        // The kept copy first (offline history): readable at once, and when the server is out of reach.
        val kept = source.cached().toTrail { it.toBubble() }
        if (mutable.value.messages.isEmpty()) {
            mutable.update { if (it.messages.isEmpty()) it.copy(messages = kept) else it }
        }
        when (val result = source.latest()) {
            is ApiResult.Ok -> mergeNewestPage(result.value, kept.mapNotNull { it.id }.toSet())
            else -> mutable.update { it.copy(loading = false, problem = ChatProblem.LoadFailed) }
        }
    }

    /**
     * The copy, up to date, replaces what [load] shows, keeping what is newer or on its way. What
     * was in the copy before ([kept]) and no longer is, is gone from the server.
     */
    private fun mergeNewestPage(newest: MessagePage, kept: Set<Long>) {
        mutable.update { state ->
            val page = newest.bubbles()
            // A turn already running when the chat opened: the calls the page holds show as history, so
            // the live ones are the calls after it.
            val turn = state.turn?.let { if (it.after == null && it.items.isEmpty()) it.copy(after = newest.messages.mapNotNull { m -> m.id }.maxOrNull()) else it }
            state.copy(messages = page + state.messages.notIn(page).filterNot { it.id in kept }, olderCursor = newest.next, loading = false, turn = turn)
        }
    }

    /**
     * S7: up to date again, with no spinner and no error: the message a text turn echoed
     * without id gets its id, so it can be rewound to. A failure leaves the screen as it is.
     */
    private suspend fun refresh() {
        if (mutable.value.newerCursor != null) return
        val seen = truncations
        val result = source.latest()
        // A rewind landed meanwhile: this page may still hold what it erased.
        if (result is ApiResult.Ok && seen == truncations) mergeRefreshed(result.value)
    }

    /**
     * Like [mergeNewestPage], but older history already paged in stays in front, with its cursor,
     * while the page still meets it: the refresh only brings the newest page up to date. A page
     * that no longer meets it (more came than one page holds) starts over, like [load].
     */
    private fun mergeRefreshed(newest: MessagePage) {
        mutable.update { state ->
            val page = newest.bubbles()
            val oldest = page.mapNotNull { it.id }.minOrNull()
            val known = state.messages.mapNotNull { it.id }.toSet()
            val meets = page.any { it.id != null && it.id in known }
            val older = if (oldest == null || !meets) emptyList() else state.messages.filter { it.id != null && it.id < oldest }
            state.copy(
                messages = older + page + state.messages.notIn(page),
                olderCursor = if (older.isEmpty()) newest.next else state.olderCursor,
            )
        }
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
                truncations++
                held.removeAll { (message, _) -> (message.id ?: Long.MAX_VALUE) >= event.fromId }
                mutable.update { it.withoutMessagesFrom(event.fromId) }
                // Newer history that was erased is not there to page in: what is left is the newest.
                if (mutable.value.newerCursor?.let { it >= event.fromId } == true) {
                    mutable.update { it.copy(newerCursor = null, loadingNewer = false, anchored = false) }
                    releaseHeld()
                }
            }
            else -> if (event.sessionIdOrNull() == source.sessionId) onSessionEvent(event)
        }
    }

    private suspend fun onSessionEvent(event: ServerEvent) {
        when (event) {
            is ServerEvent.MessageCreated -> {
                // Newer history is still to be paged in: this one would land out of order, so it waits for it.
                if (mutable.value.newerCursor != null) {
                    held += event.message to event.seq
                    return
                }
                applyCreated(event.message)
                event.seq?.let { source.markRead(it) }
            }
            // A turn running ends the chance to rewind (S1): an open rewind is cancelled, but not our own sending.
            is ServerEvent.TurnStarted -> mutable.update { it.endRewind().copy(turn = it.turn ?: it.newTurn()) }
            is ServerEvent.TurnThinking -> updateTurn { it.copy(thinking = true) }
            is ServerEvent.TurnIntermediate -> updateTurn { it.withIntermediate(event.text) }
            is ServerEvent.ToolStarted -> {
                updateTurn { it.withToolStarted(event.name) }
                askToolDetail()
            }
            is ServerEvent.ToolFinished -> {
                updateTurn { it.withToolFinished(event.name, event.ok) }
                askToolDetail()
            }
            is ServerEvent.TurnFinished -> {
                toolDetailJob?.cancel()
                mutable.update { it.foldTrail().copy(turn = null) }
                // Not awaited: a slow page must not hold back the events behind this one.
                viewModelScope.launch { refresh() }
            }
            is ServerEvent.TurnFailed -> mutable.update { it.foldTrail().copy(turn = null, problem = ChatProblem.TurnFailed(event.errorClass)) }
            is ServerEvent.InflightAck -> mutable.update { state ->
                // A message sent during the turn waits in its trail: that is the one taken in.
                val trail = state.turn?.items.orEmpty()
                val inTrail = trail.indexOfLast { it.role == ChatRole.USER }
                if (inTrail >= 0) return@update state.copy(turn = state.turn!!.copy(items = trail.toMutableList().also { it[inTrail] = it[inTrail].copy(acknowledged = true) }))
                val last = state.messages.indexOfLast { it.role == ChatRole.USER }
                if (last < 0) state else state.copy(messages = state.messages.toMutableList().also { it[last] = it[last].copy(acknowledged = true) })
            }
            else -> Unit
        }
    }

    private fun applyCreated(message: Message) {
        // The answer goes after what the agent said and called on the way to it.
        mutable.update { state ->
            // A message the trail already shows live is not shown twice.
            val shown = if (message.role == "assistant") message.content else null
            val trail = state.turn?.let { turn -> turn.copy(items = turn.items.filterNot { it.role == ChatRole.AGENT && it.text == shown }) }
            state.copy(turn = trail).foldTrail().let { it.copy(messages = it.messages.withServerMessage(message)) }
        }
    }

    /**
     * The bubbles a rewind erased (S6): from the first with id [fromId] or later, and the ones
     * without id after it (the echo of a text turn). Messages still on their way from here stay.
     * An open rewind whose message went is over.
     */
    private fun ChatState.withoutMessagesFrom(fromId: Long): ChatState {
        val first = messages.indexOfFirst { it.id != null && it.id >= fromId }
        if (first < 0) return this
        val kept = messages.take(first) + messages.drop(first).filter { it.pending }
        // Our own rewind on its way stays open: its answer closes it, or a second tap would resend.
        val gone = rewind != null && !rewind.sending && kept.none { it.key == rewind.key }
        return copy(messages = kept, rewind = if (gone) null else rewind, draft = if (gone) rewind!!.draft else draft)
    }

    /**
     * Moves the live turn's trail into the conversation, where it stays until a reload brings
     * the server's copy of it.
     */
    private fun ChatState.foldTrail(): ChatState {
        val trail = turn?.items.orEmpty()
        // Newer history is still to be paged in: the trail would land out of order, and comes with it.
        if (trail.isEmpty() || newerCursor != null) return this
        return copy(messages = messages + trail, turn = turn?.copy(items = emptyList(), foldedTools = turn.foldedTools + turn.tools.size))
    }

    /**
     * A message sent from here shows where the conversation is: during a turn, in its trail
     * after what the agent already said and called, which is where the server keeps it too.
     */
    private fun ChatState.withSent(bubble: ChatBubble): ChatState =
        if (turn != null) copy(turn = turn.copy(items = turn.items + bubble)) else copy(messages = messages + bubble)

    /** Changes the message sent from here as [key], in the conversation or in the live trail. */
    private fun ChatState.mapSent(key: String, change: (ChatBubble) -> ChatBubble): ChatState {
        fun List<ChatBubble>.changed() = map { if (it.key == key) change(it) else it }
        return copy(messages = messages.changed(), turn = turn?.copy(items = turn.items.changed()))
    }

    /** Takes back the message sent from here as [key], wherever it shows, unless the server's copy confirmed it. */
    private fun ChatState.withoutSent(key: String): ChatState {
        fun List<ChatBubble>.without() = filterNot { it.key == key && it.pending }
        return copy(messages = messages.without(), turn = turn?.copy(items = turn.items.without()))
    }

    /** A turn starting now: its calls are the ones the history gets after what is shown. */
    private fun ChatState.newTurn() = TurnActivity(clock(), after = messages.mapNotNull { it.id }.maxOrNull())

    private var toolDetailJob: Job? = null

    /**
     * Asks the history for the running turn's calls once the burst of tool events settles: the
     * server writes each call before it runs and its result when it ends. A failure leaves the
     * calls as they are; the reload at the end of the turn brings them anyway.
     */
    private fun askToolDetail() {
        toolDetailJob?.cancel()
        toolDetailJob = viewModelScope.launch {
            delay(TOOL_DETAIL_DELAY_MS)
            val page = source.latest() as? ApiResult.Ok ?: return@launch
            mutable.update { state -> state.copy(turn = state.turn?.withToolDetail(page.value.messages)) }
        }
    }

    private fun updateTurn(change: (TurnActivity) -> TurnActivity) =
        mutable.update { it.copy(turn = change(it.turn ?: it.newTurn())) }

    /** Adds a message from the server: it confirms one sent from here, or is new. */
    private fun List<ChatBubble>.withServerMessage(message: Message): List<ChatBubble> {
        val bubble = message.toBubble() ?: return this
        if (bubble.id != null && any { it.id == bubble.id }) return this
        if (bubble.role == ChatRole.USER) {
            val mine = indexOfFirst { it.pending && it.confirmedBy(bubble) }
            if (mine >= 0) return toMutableList().also { it[mine] = bubble.copy(key = it[mine].key, acknowledged = it[mine].acknowledged) }
            // An echo without id of the user message a page already brought with its id.
            if (bubble.id == null && lastOrNull { it.role == ChatRole.USER }?.let { it.id != null && it.sameAs(bubble) } == true) return this
        }
        return this + bubble
    }

    /**
     * What a freshly loaded [page] does not hold yet: messages sent from here still unconfirmed and
     * messages that arrived live, newer than the page's newest. A page message already shown here
     * with its id confirms nothing: it is another one, even with the same text.
     */
    private fun List<ChatBubble>.notIn(page: List<ChatBubble>): List<ChatBubble> {
        val newest = page.mapNotNull { it.id }.maxOrNull() ?: Long.MIN_VALUE
        val shown = mapNotNull { it.id }.toSet()
        val arrived = page.filter { it.role == ChatRole.USER && it.id !in shown }.toMutableList()
        return filter { bubble ->
            when {
                bubble.pending -> {
                    val copy = arrived.firstOrNull { bubble.confirmedBy(it) }
                    copy == null || !arrived.remove(copy)
                }
                else -> bubble.id != null && bubble.id > newest
            }
        }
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

/** What identifies a message sent from here in the copy of a server that gives no client id: its text, and whether it is a voice note. */
private fun ChatBubble.sentAs() = text to voice

private fun ChatBubble.sameAs(other: ChatBubble) = sentAs() == other.sentAs()

/** Whether [copy], from the server, is this message sent from here: by its id, or by its text when one has none. */
private fun ChatBubble.confirmedBy(copy: ChatBubble) =
    if (clientMessageId != null && copy.clientMessageId != null) clientMessageId == copy.clientMessageId else sameAs(copy)

/** Oldest first, only what a person reads: their messages and the agent's answers. */
private fun MessagePage.bubbles(): List<ChatBubble> = messages.asReversed().toTrail { it.toBubble() }

private fun Message.toBubble(): ChatBubble? {
    val role = when (role) {
        "user" -> ChatRole.USER
        "assistant" -> ChatRole.AGENT
        else -> return null
    }
    if (content.isBlank() && attachments.isEmpty()) return null
    // The user message of a text turn arrives without an id (`turnos.py`): key it by its content.
    val key = id?.let { "m$it" } ?: "t$timestamp-${content.hashCode()}"
    val sentAt = parseServerTime(timestamp)
    if (role == ChatRole.AGENT) {
        // A message with files (send_file) carries their `@…` lines: the caption goes with the files.
        // An answer that only echoes them (no files of its own) drops them: its files are shown already.
        val files = AgentFileBody.parse(content)
        val caption = files.caption.takeIf { attachments.isNotEmpty() }
        return ChatBubble(key, role, files.text, attachments, id = id, sentAt = sentAt, caption = caption, filePaths = files.paths)
    }
    val body = MessageBody.parse(content)
    return ChatBubble(key, role, body.text, attachments, clientMessageId = clientMessageId, id = id, voice = body.voice, transcription = body.transcription, sentAt = sentAt)
}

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
