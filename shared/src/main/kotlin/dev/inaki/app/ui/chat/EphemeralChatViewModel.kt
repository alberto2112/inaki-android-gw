package dev.inaki.app.ui.chat

import dev.inaki.app.ui.share.SharedFile
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.Message
import dev.inaki.core.api.MessageBody
import dev.inaki.core.api.TurnState
import dev.inaki.core.api.Upload
import dev.inaki.core.ephemeral.Ephemeral
import dev.inaki.core.ephemeral.EphemeralEvent
import dev.inaki.core.ephemeral.EphemeralTurn
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What one open ephemeral needs: its local copy (S9) and the server's turn endpoint (S6). */
interface EphemeralChatSource : ChatDevicesSource {
    suspend fun ephemeral(): Ephemeral?

    /** The conversation kept on this device, oldest first. */
    suspend fun history(): List<Message>

    /** A turn with [turn]'s text, a voice note (S11) or shared files (S12). */
    fun send(turn: EphemeralTurn, voice: Upload? = null, files: List<Upload> = emptyList()): Flow<EphemeralEvent>

    /** Whether the device has a network now; pending messages go out when it comes back. */
    val online: Flow<Boolean>

    /** Keeps what a `final` returned. */
    suspend fun appendTurn(messages: List<Message>, state: TurnState, title: String?)

    /** Forgets the ephemeral on this device, whatever happens, and tells the server. */
    suspend fun close(): ApiResult<Unit>
}

data class EphemeralChatState(
    val title: String? = null,
    val messages: List<ChatBubble> = emptyList(),
    val loading: Boolean = true,
    val draft: String = "",
    val turn: TurnActivity? = null,
    val problem: ChatProblem? = null,
    val confirmClose: Boolean = false,
    /** Gone from this device: leave the chat. */
    val closed: Boolean = false,
    /** Could not reach the server: sent when the network is back (S10). */
    val queued: List<PendingText> = emptyList(),
    /** Picked files a turn gave back (refused or not delivered): they return to the composer. */
    val returnedFiles: List<SharedFile> = emptyList(),
    /** Voice notes that did not reach a turn: a screen that can put them back does. */
    val returnedVoices: List<Upload> = emptyList(),
    /** The user's devices and the ones chosen in this chat (client-declared-tools S5). */
    val devices: ChatDevices = ChatDevices(),
) {
    /** What the person wrote and no turn has kept yet, in one text: on its way, waiting, or still in the box. */
    val unsettled: String
        get() = (messages.filter { it.pending && !it.voice }.map { it.text } + queued.map { it.text } + draft).filter { it.isNotBlank() }.joinToString("\n")
}

/** A message waiting in the open ephemeral for the network. */
data class PendingText(val key: String, val text: String)

/**
 * One ephemeral session (S6, S9). The whole history travels with every turn and only a
 * `final` adds to it; a turn that fails, is refused, cut or stopped keeps nothing, and its
 * text returns to the composer so nothing the person wrote is lost.
 */
class EphemeralChatViewModel(
    private val source: EphemeralChatSource,
    private val clock: () -> Long = System::currentTimeMillis,
    private val picked: PickedFiles? = null,
    draft: ChatDraft? = null,
    /** The draft also keeps what was sent until a turn does: what a turn cut by the end of the app had is in the box the next time. */
    private val keepsUnsettled: Boolean = false,
) : ViewModel() {
    private val mutable = MutableStateFlow(EphemeralChatState())
    val state: StateFlow<EphemeralChatState> = mutable.asStateFlow()

    private var ephemeral: Ephemeral? = null

    /** Completes once [ephemeral] and the history are loaded. */
    private val loaded = CompletableDeferred<Unit>()
    private var history: List<Message> = emptyList()

    /** Messages sent from here and not settled yet, by bubble key. */
    private val sent = linkedMapOf<String, Sent>()
    private var localKeys = 0

    /** Whether the device has a network, as last reported. */
    private var online = true
    private var retry: Job? = null

    private val devices = DeviceChoice(source, viewModelScope) { mutable.update { it.copy(problem = ChatProblem.DevicesNotKept) } }

    private class Sent(
        val text: String,
        val voice: Upload? = null,
        /** Carried files: they are not kept here, so the message cannot wait for the network. */
        val files: List<SharedFile> = emptyList(),
        var job: Job? = null,
        var joined: Boolean = false,
    )

    init {
        viewModelScope.launch { devices.devices.collect { now -> mutable.update { it.copy(devices = now) } } }
        // A closed ephemeral forgets its draft.
        viewModelScope.keepDraft(draft, state.map { if (it.closed) "" else if (keepsUnsettled) it.unsettled else it.draft }) { saved ->
            mutable.update { if (it.draft.isEmpty()) it.copy(draft = saved) else it }
        }
        viewModelScope.launch {
            val stored = source.ephemeral()
            ephemeral = stored
            history = source.history()
            devices.restore(stored?.deviceIds.orEmpty().toSet())
            mutable.update { it.copy(title = stored?.title, loading = false) }
            showHistory()
            loaded.complete(Unit)
        }
        viewModelScope.launch {
            source.online.collect {
                online = it
                if (it) {
                    sendQueued()
                    devices.refresh()
                }
            }
        }
    }

    /** The list of devices is about to be looked at. */
    fun refreshDevices() = devices.refresh()

    /** Uses a device in this chat besides this one, or stops using it. */
    fun chooseDevice(id: String, use: Boolean) = devices.choose(id, use)

    /** What goes to the server with what the person just said: the whole conversation (D-1). */
    private fun turn(current: Ephemeral, text: String?) =
        EphemeralTurn(current.agentId, current.ephId, history.takeLast(HISTORY_LIMIT), current.state, text, devices.chosen.toList())

    fun setDraft(text: String) = mutable.update { it.copy(draft = text) }

    fun send() {
        val text = mutable.value.draft.trim()
        if (text.isEmpty() || ephemeral == null) return
        mutable.update { it.copy(draft = "") }
        sendText(text)
    }

    /**
     * Sends a voice note as a turn of its own (S11). A recording is not kept on the device, so
     * one that does not reach the server is reported instead of waiting for the network.
     */
    fun sendVoice(voice: Upload) {
        val current = ephemeral ?: return
        val key = "local-${localKeys++}"
        val entry = Sent("", voice = voice)
        sent[key] = entry
        mutable.update {
            it.copy(problem = null, messages = it.messages + ChatBubble(key, ChatRole.USER, "", pending = true, voice = true, sentAt = clock()))
        }
        val turn = turn(current, null)
        entry.job = viewModelScope.launch { source.send(turn, voice).collect { onEvent(key, it) } }
    }

    /** Sends what another app shared (S12) as a turn with its text and files. */
    fun sendShared(text: String, files: List<SharedFile>) {
        if (!loaded.isCompleted) {
            // Handed over by the share picker as the chat opens: send once it has loaded.
            viewModelScope.launch {
                loaded.await()
                sendShared(text, files)
            }
            return
        }
        val current = ephemeral ?: return
        val body = text.trim()
        if (files.isEmpty()) {
            if (body.isNotEmpty()) sendText(body)
            return
        }
        val uploads = files.map(requireNotNull(picked) { "No PickedFiles to read the files from" }::open)
        val key = "local-${localKeys++}"
        val entry = Sent(body, files = files)
        sent[key] = entry
        mutable.update {
            it.copy(problem = null, messages = it.messages + ChatBubble(key, ChatRole.USER, body, uploads.map(Upload::shown), pending = true, sentAt = clock()))
        }
        val turn = turn(current, body.ifEmpty { null })
        entry.job = viewModelScope.launch { source.send(turn, files = uploads).collect { onEvent(key, it) } }
    }

    /** The screen put [EphemeralChatState.returnedFiles] back in the composer. */
    fun filesReturned() = mutable.update { it.copy(returnedFiles = emptyList()) }

    /** The same for [EphemeralChatState.returnedVoices]. */
    fun voicesReturned(voices: List<Upload>) = mutable.update { it.copy(returnedVoices = it.returnedVoices - voices.toSet()) }

    fun cancelQueued(key: String) = mutable.update { state -> state.copy(queued = state.queued.filterNot { it.key == key }) }

    /**
     * The device may be online and the server still out of reach (a dead connection, a server
     * restarting): try again after a while instead of waiting for the network to change.
     */
    private fun retryLater() {
        if (retry?.isActive == true) return
        retry = viewModelScope.launch {
            delay(RETRY_MILLIS)
            if (online) sendQueued()
        }
    }

    /** Sends what waited for the network, oldest first. */
    private fun sendQueued() {
        val waiting = mutable.value.queued
        if (waiting.isEmpty()) return
        mutable.update { it.copy(queued = emptyList()) }
        waiting.forEach { sendText(it.text) }
    }

    private fun sendText(text: String) {
        val current = ephemeral ?: return
        val key = "local-${localKeys++}"
        val entry = Sent(text)
        sent[key] = entry
        mutable.update {
            it.copy(problem = null, messages = it.messages + ChatBubble(key, ChatRole.USER, text, pending = true, sentAt = clock()))
        }
        val turn = turn(current, text)
        entry.job = viewModelScope.launch { source.send(turn).collect { onEvent(key, it) } }
    }

    /** Cuts the running turn: the server cancels a turn whose request is gone. */
    fun stop() {
        val texts = sent.values.toList().texts()
        val keys = sent.keys.toSet()
        sent.values.forEach { it.job?.cancel() }
        sent.clear()
        dropBubbles(keys)
        mutable.update { it.copy(turn = null) }
        settle(texts)
    }

    fun problemShown() = mutable.update { it.copy(problem = null) }

    fun askClose() = mutable.update { it.copy(confirmClose = true) }

    fun dismissClose() = mutable.update { it.copy(confirmClose = false) }

    fun confirmClose() {
        sent.values.forEach { it.job?.cancel() }
        sent.clear()
        mutable.update { it.copy(confirmClose = false, turn = null) }
        viewModelScope.launch {
            // The server only holds this chat's temporary files: failing to reach it keeps nothing here.
            source.close()
            mutable.update { it.copy(closed = true) }
        }
    }

    private suspend fun onEvent(key: String, event: EphemeralEvent) {
        when (event) {
            EphemeralEvent.Started -> {
                received(key)
                mutable.update { it.copy(turn = it.turn ?: TurnActivity(clock())) }
            }
            EphemeralEvent.Thinking -> updateTurn { it.copy(thinking = true) }
            is EphemeralEvent.Intermediate -> updateTurn { it.withIntermediate(event.text) }
            is EphemeralEvent.ToolStarted -> updateTurn { it.withToolStarted(event.name) }
            is EphemeralEvent.ToolFinished -> updateTurn { it.withToolFinished(event.name, event.ok) }
            EphemeralEvent.Queued -> {
                sent[key]?.joined = true
                received(key)
            }
            is EphemeralEvent.Final -> {
                // Settles this message and every one that joined it: the final holds them,
                // or hands back as not incorporated the ones that came too late.
                val held = resolve(key).flatMap { it.files }
                if (held.isNotEmpty()) picked?.release(held)
                source.appendTurn(event.newMessages, event.state, event.title)
                history = history + event.newMessages
                ephemeral = ephemeral?.copy(state = event.state, title = event.title ?: ephemeral?.title)
                mutable.update { it.copy(turn = null, title = event.title ?: it.title) }
                showHistory()
                settle(listOfNotNull(event.notIncorporated))
            }
            is EphemeralEvent.Failed -> {
                // Nothing of the turn is kept: every message it held comes back. The server only
                // hands back the ones still queued, so those are not repeated.
                val back = event.notIncorporated
                val resolved = resolve(key)
                val texts = resolved.texts().filterNot { back != null && back.contains(it) }
                mutable.update { it.copy(turn = null, problem = ChatProblem.TurnFailed(event.errorClass)) }
                settle(texts + listOfNotNull(back))
                giveBack(resolved)
            }
            is EphemeralEvent.Rejected -> {
                val own = sent.remove(key)
                val error = event.error
                val problem = if (own?.voice != null && error is ApiResult.HttpError && error.error in VOICE_WARNINGS) {
                    ChatProblem.VoiceNotTranscribed(error.error)
                } else {
                    ChatProblem.SendFailed(error)
                }
                mutable.update { it.copy(problem = problem) }
                if (own != null) dropBubbles(setOf(key))
                settle(listOfNotNull(own?.text))
                giveBack(listOfNotNull(own))
            }
            is EphemeralEvent.Interrupted -> {
                val resolved = resolve(key)
                val texts = resolved.texts()
                val error = event.error
                if (error is ApiResult.NetworkError) {
                    // The server keeps nothing of an ephemeral: sending it again later is safe.
                    // Voice notes and files are not kept here, so they cannot wait: say they
                    // were not sent, and give back what was written with them.
                    val (media, plain) = resolved.partition { it.voice != null || it.files.isNotEmpty() }
                    val waiting = plain.texts()
                    mutable.update { state ->
                        state.copy(
                            turn = null,
                            queued = state.queued + waiting.map { PendingText("queued-${localKeys++}", it) },
                            problem = if (media.isNotEmpty()) ChatProblem.SendFailed(error) else state.problem,
                        )
                    }
                    settle(media.texts())
                    giveBack(media)
                    if (waiting.isNotEmpty()) retryLater()
                } else {
                    mutable.update { it.copy(turn = null, problem = ChatProblem.TurnInterrupted) }
                    settle(texts)
                    giveBack(resolved)
                }
            }
        }
    }

    /** The server has the message [key]; the turn's final says the agent read it. */
    private fun received(key: String) = mutable.update { state ->
        state.copy(messages = state.messages.map { if (it.key == key) it.copy(sent = true) else it })
    }

    /** Settles [key] and the messages that joined its turn; returns them, [key]'s first. */
    private fun resolve(key: String): List<Sent> {
        val keys = listOf(key) + sent.filter { (other, entry) -> other != key && entry.joined }.keys
        val settled = keys.mapNotNull { sent.remove(it) }
        dropBubbles(keys.toSet())
        return settled
    }

    /** What the person wrote: voice notes are not texts to give back. */
    private fun List<Sent>.texts() = filter { it.voice == null }.map { it.text }

    private fun dropBubbles(keys: Set<String>) =
        mutable.update { state -> state.copy(messages = state.messages.filterNot { it.key in keys }) }

    /** Puts [texts] back in the composer, before what is already being written. */
    private fun settle(texts: List<String>) {
        val back = texts.filter { it.isNotBlank() }
        if (back.isEmpty()) return
        mutable.update { state -> state.copy(draft = (back + state.draft).filter { it.isNotBlank() }.joinToString("\n")) }
    }

    /** Puts the files and the voice notes [messages] carried back in the composer: they did not reach a turn. */
    private fun giveBack(messages: List<Sent>) {
        val files = messages.flatMap { it.files }
        val voices = messages.mapNotNull { it.voice }
        if (files.isNotEmpty() || voices.isNotEmpty()) {
            mutable.update { it.copy(returnedFiles = it.returnedFiles + files, returnedVoices = it.returnedVoices + voices) }
        }
    }

    /** The kept history and, after it, what is still on its way. */
    private fun showHistory() = mutable.update { state ->
        val kept = history.mapIndexedNotNull { index, message -> message.toEphemeralBubble("h$index") }
        state.copy(messages = kept + state.messages.filter { it.pending })
    }

    private fun updateTurn(change: (TurnActivity) -> TurnActivity) =
        mutable.update { it.copy(turn = change(it.turn ?: TurnActivity(clock()))) }

    companion object {
        /** `HISTORIAL_MAX_MENSAJES` in `efimeros.py`. */
        private const val HISTORY_LIMIT = 500

        /** How long a message that could not reach the server waits before trying again. */
        const val RETRY_MILLIS = 15_000L

        /** Why the server would not take a voice note (`efimeros.py`, 422). */
        private val VOICE_WARNINGS = setOf("voz_deshabilitada", "audio_demasiado_grande", "transcripcion_fallida")
    }
}

private fun Message.toEphemeralBubble(key: String): ChatBubble? {
    val role = when (role) {
        "user" -> ChatRole.USER
        "assistant" -> ChatRole.AGENT
        else -> return null
    }
    if (content.isBlank() && attachments.isEmpty()) return null
    val sentAt = parseServerTime(timestamp)
    if (role == ChatRole.AGENT) return ChatBubble(key, role, content, attachments, sentAt = sentAt)
    val body = MessageBody.parse(content)
    return ChatBubble(key, role, body.text, attachments, voice = body.voice, transcription = body.transcription, sentAt = sentAt)
}
