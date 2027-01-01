package dev.inaki.app.ui.chat

import dev.inaki.app.ui.MainDispatcherRule
import dev.inaki.app.ui.share.SharedFile
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.HttpErrors
import dev.inaki.core.api.Message
import dev.inaki.core.api.TurnState
import dev.inaki.core.api.Upload
import dev.inaki.core.api.UserDevice
import okhttp3.RequestBody.Companion.toRequestBody
import dev.inaki.core.ephemeral.Ephemeral
import dev.inaki.core.ephemeral.EphemeralEvent
import dev.inaki.core.ephemeral.EphemeralTurn
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import org.junit.Rule
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EphemeralChatViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private class Src : EphemeralChatSource {
        var stored = Ephemeral("srv-1", "aaaaaaaa", "inaki", null, null, 1, 1)
        val history = mutableListOf<Message>()
        val turns = mutableListOf<EphemeralTurn>()
        val voices = mutableListOf<Upload?>()
        val files = mutableListOf<List<String>>()
        val streams = mutableListOf<Channel<EphemeralEvent>>()
        var closed = false
        var closeResult: ApiResult<Unit> = ApiResult.Ok(Unit)
        override val online = MutableStateFlow(true)

        /** Holds the load back, like the encrypted store on a cold start. */
        var gate: kotlinx.coroutines.CompletableDeferred<Unit>? = null
        override suspend fun ephemeral(): Ephemeral {
            gate?.await()
            return stored
        }
        override suspend fun history() = history.toList()
        override fun send(turn: EphemeralTurn, voice: Upload?, files: List<Upload>): Flow<EphemeralEvent> {
            turns += turn
            voices += voice
            this.files += files.map { it.fileName }
            return Channel<EphemeralEvent>(Channel.UNLIMITED).also { streams += it }.receiveAsFlow()
        }

        override suspend fun appendTurn(messages: List<Message>, state: TurnState, title: String?) {
            history += messages
            stored = stored.copy(state = state, title = title ?: stored.title)
        }

        var userDevices: List<UserDevice>? = emptyList()
        override suspend fun devices() = userDevices
        override suspend fun chosenDevices() = stored.deviceIds.toSet()
        override suspend fun chooseDevices(ids: Set<String>): Set<String> {
            stored = stored.copy(deviceIds = ids.toList())
            return ids
        }

        override suspend fun close(): ApiResult<Unit> {
            closed = true
            return closeResult
        }
    }

    private val src = Src()
    private fun msg(role: String, text: String) = Message(role = role, content = text, timestamp = "2026-12-03T10:00:00+00:00")
    private fun final(vararg messages: Message, title: String? = null, late: String? = null) =
        EphemeralEvent.Final(messages.last().content, messages.toList(), TurnState(mapOf("x" to 1)), late, title)

    private fun EphemeralChatState.texts() = messages.map { it.text }

    /** S9: an ephemeral reopens with the history kept on this device: what a person reads of it. */
    @Test
    fun `opens with the stored history and title`() {
        src.stored = src.stored.copy(title = "Analítica")
        src.history += listOf(msg("user", "hola"), msg("tool_result", "{}"), msg("assistant", "buenas"))

        val vm = EphemeralChatViewModel(src)

        assertEquals("Analítica", vm.state.value.title)
        assertEquals(listOf("hola", "buenas"), vm.state.value.texts())
        assertFalse(vm.state.value.loading)
    }

    /** S6: a turn carries the whole history and the last state; it is shown live and kept when final. */
    @Test
    fun `a turn sends the history, shows its progress and keeps its final`() {
        src.history += listOf(msg("user", "antes"), msg("assistant", "vale"))
        src.stored = src.stored.copy(state = TurnState(mapOf("cocina" to 2)))
        val vm = EphemeralChatViewModel(src)

        vm.setDraft("¿es baja?")
        vm.send()

        val turn = src.turns.single()
        assertEquals(listOf("antes", "vale"), turn.history.map { it.content })
        assertEquals(TurnState(mapOf("cocina" to 2)), turn.state)
        assertEquals("¿es baja?", turn.text)
        assertEquals("aaaaaaaa", turn.ephId)
        assertTrue(vm.state.value.messages.last().pending)

        src.streams[0].trySend(EphemeralEvent.Started)
        src.streams[0].trySend(EphemeralEvent.Intermediate("Miro el rango."))
        src.streams[0].trySend(EphemeralEvent.ToolStarted("buscar"))
        assertEquals("Miro el rango.", vm.state.value.turn?.intermediate)
        assertEquals(listOf(ToolRun("buscar", null)), vm.state.value.turn?.tools)

        src.streams[0].trySend(final(msg("user", "¿es baja?"), msg("assistant", "Depende."), title = "Ferritina"))

        assertNull(vm.state.value.turn)
        assertEquals(listOf("antes", "vale", "¿es baja?", "Depende."), vm.state.value.texts())
        assertTrue(vm.state.value.messages.none { it.pending })
        assertEquals("Ferritina", vm.state.value.title)
        assertEquals(listOf("antes", "vale", "¿es baja?", "Depende."), src.history.map { it.content })
        assertEquals(TurnState(mapOf("x" to 1)), src.stored.state)
    }

    /** client-declared-tools S5: the server keeps nothing of this chat, so its devices travel with every turn. */
    @Test
    fun `every turn carries the devices chosen in the chat, also the ones of an earlier visit`() {
        src.userDevices = listOf("phone", "studio").map { UserDevice(it, it, tools = listOf("notify")) }
        src.stored = src.stored.copy(deviceIds = listOf("phone"))
        val vm = EphemeralChatViewModel(src)
        vm.setDraft("uno")
        vm.send()

        vm.chooseDevice("studio", true)
        vm.sendVoice(note)
        vm.chooseDevice("phone", false)
        vm.setDraft("dos")
        vm.send()

        assertEquals(listOf(listOf("phone"), listOf("phone", "studio"), listOf("studio")), src.turns.map { it.deviceIds })
        assertEquals(listOf("studio"), src.stored.deviceIds)
        assertEquals(listOf("studio"), vm.state.value.devices.using.map { it.id })
    }

    /** Without connection the devices are not known, but what was chosen is. */
    @Test
    fun `what was chosen travels though the devices could not be asked`() {
        src.userDevices = null
        src.stored = src.stored.copy(deviceIds = listOf("phone"))
        val vm = EphemeralChatViewModel(src)

        vm.setDraft("uno")
        vm.send()

        assertEquals(listOf("phone"), src.turns.single().deviceIds)
    }

    private val note = Upload("voz.m4a", "audio/mp4", byteArrayOf(1, 2).toRequestBody())

    /** S11, CA-9: a voice note is a turn of its own; its final brings the transcription. */
    @Test
    fun `a voice note is sent as a turn and its final shows the transcription`() {
        val vm = EphemeralChatViewModel(src)

        vm.sendVoice(note)

        assertEquals(listOf<Upload?>(note), src.voices)
        assertNull(src.turns.single().text)
        assertTrue(vm.state.value.messages.single().let { it.pending && it.voice })

        src.streams[0].trySend(
            final(msg("user", "@audio voz.m4a (audio/mp4) at file:f1\n@transcription: hola"), msg("assistant", "buenas")),
        )

        val shown = vm.state.value.messages.first()
        assertTrue(shown.voice && !shown.pending)
        assertEquals("hola", shown.transcription)
        assertEquals(listOf("", "buenas"), vm.state.value.texts())
    }

    /** S11: the server refuses a note it cannot transcribe (422 + class): say why, keep nothing. */
    @Test
    fun `a voice note the server cannot transcribe says why`() {
        val vm = EphemeralChatViewModel(src)

        vm.sendVoice(note)
        src.streams[0].trySend(EphemeralEvent.Rejected(ApiResult.HttpError(422, "voz_deshabilitada", "")))

        assertEquals(ChatProblem.VoiceNotTranscribed("voz_deshabilitada"), vm.state.value.problem)
        assertEquals(emptyList(), vm.state.value.messages)
        assertEquals("", vm.state.value.draft)
    }

    /** S11: a note that does not reach the server says so; it does not wait as an empty text. */
    @Test
    fun `a voice note that cannot reach the server is not queued`() {
        val vm = EphemeralChatViewModel(src)

        vm.sendVoice(note)
        src.streams[0].trySend(EphemeralEvent.Interrupted(ApiResult.NetworkError(IOException("x"))))

        assertEquals(emptyList(), vm.state.value.queued)
        assertEquals(emptyList(), vm.state.value.messages)
        assertTrue(vm.state.value.problem is ChatProblem.SendFailed)
        assertEquals(listOf(note), vm.state.value.returnedVoices)
        vm.voicesReturned(listOf(note))
        assertEquals(emptyList(), vm.state.value.returnedVoices)
    }

    /** What no turn kept is in the draft of whoever asks for it, until one does. */
    @Test
    fun `what is on its way and what waits are kept as the draft when asked for`() {
        val drafts = FakeChatDraft()
        val vm = EphemeralChatViewModel(src, draft = drafts, keepsUnsettled = true)

        vm.setDraft("uno"); vm.send()
        assertEquals("uno", drafts.saved)
        src.streams[0].trySend(EphemeralEvent.Interrupted(ApiResult.NetworkError(IOException("offline"))))
        vm.setDraft("dos")
        assertEquals("uno\ndos", drafts.saved)
        assertEquals("dos", vm.state.value.draft)

        src.online.value = false
        src.online.value = true
        src.streams[1].trySend(final(msg("user", "uno"), msg("assistant", "listo")))
        assertEquals("dos", drafts.saved)
    }

    private val photo = SharedFile("content://media/1", "IMG_2041.jpg", "image/jpeg", 1)
    private val picked = FakePickedFiles()

    /** RF-I6: a share is a turn with its text and its files. */
    @Test
    fun `a share is sent as a turn with its files`() {
        val vm = EphemeralChatViewModel(src, picked = picked)

        vm.sendShared("mirá esto", listOf(photo))

        assertEquals("mirá esto", src.turns.single().text)
        assertEquals(listOf(listOf("IMG_2041.jpg")), src.files)
        val pending = vm.state.value.messages.single()
        assertTrue(pending.pending)
        assertEquals(listOf("IMG_2041.jpg"), pending.attachments.map { it.name })
    }

    /** RF-I6: the picker opens the chat and hands the share over at once, before it has loaded. */
    @Test
    fun `a share handed over before the chat loads is sent once it has`() {
        src.gate = kotlinx.coroutines.CompletableDeferred()
        val vm = EphemeralChatViewModel(src, picked = picked)

        vm.sendShared("mirá esto", listOf(photo))
        assertEquals(emptyList(), src.turns)
        src.gate!!.complete(Unit)

        assertEquals("mirá esto", src.turns.single().text)
        assertEquals(listOf(listOf("IMG_2041.jpg")), src.files)
    }

    /** RF-I6: files are not kept on the device, so a share that cannot get through is reported, not queued. */
    @Test
    fun `a share that cannot reach the server returns its text and is not queued`() {
        val vm = EphemeralChatViewModel(src, picked = picked)

        vm.sendShared("mirá esto", listOf(photo))
        src.streams[0].trySend(EphemeralEvent.Interrupted(ApiResult.NetworkError(IOException("x"))))

        assertEquals(emptyList(), vm.state.value.queued)
        assertEquals("mirá esto", vm.state.value.draft)
        assertTrue(vm.state.value.problem is ChatProblem.SendFailed)
        assertEquals(listOf(photo), vm.state.value.returnedFiles)
        assertEquals(emptyList(), picked.released)
    }

    /** R1-001: once the turn holds the files the chat lets them go (a camera shot is deleted). */
    @Test
    fun `files the turn took are let go`() {
        val vm = EphemeralChatViewModel(src, picked = picked)

        vm.sendShared("mirá esto", listOf(photo))
        assertEquals(emptyList(), picked.released)
        src.streams[0].trySend(final(msg("user", "mirá esto"), msg("assistant", "lindo")))

        assertEquals(listOf(photo), picked.released)
    }

    /** R3-003: a share the server refuses gives its files back to the composer. */
    @Test
    fun `a refused share gives its files back`() {
        val vm = EphemeralChatViewModel(src, picked = picked)

        vm.sendShared("mirá esto", listOf(photo))
        src.streams[0].trySend(EphemeralEvent.Rejected(ApiResult.HttpError(413, "fichero_demasiado_grande", "")))

        assertEquals(listOf(photo), vm.state.value.returnedFiles)
        assertEquals(emptyList(), picked.released)
    }


    /** S6: a message sent while the turn runs gets `inflight.ack` and is answered in that turn's final. */
    @Test
    fun `a message sent during a turn joins it`() {
        val vm = EphemeralChatViewModel(src)
        vm.setDraft("uno"); vm.send()
        assertEquals(MessageTick.WAITING, vm.state.value.messages.single().tick())
        src.streams[0].trySend(EphemeralEvent.Started)
        vm.setDraft("dos"); vm.send()
        assertEquals(listOf(MessageTick.RECEIVED, MessageTick.WAITING), vm.state.value.messages.map { it.tick() })
        src.streams[1].trySend(EphemeralEvent.Queued)

        assertEquals(listOf(MessageTick.RECEIVED, MessageTick.RECEIVED), vm.state.value.messages.map { it.tick() })
        assertNotNull(vm.state.value.turn)

        src.streams[0].trySend(final(msg("user", "uno"), msg("user", "dos"), msg("assistant", "ambas")))

        assertEquals(listOf("uno", "dos", "ambas"), vm.state.value.texts())
        assertEquals(listOf(MessageTick.READ, MessageTick.READ, null), vm.state.value.messages.map { it.tick() })
        assertTrue(vm.state.value.messages.none { it.pending })
    }

    /** S6: text that came too late for the turn is offered back in the composer. */
    @Test
    fun `text that was not incorporated goes back to the draft`() {
        val vm = EphemeralChatViewModel(src)
        vm.setDraft("uno"); vm.send()
        vm.setDraft("tarde"); vm.send()
        src.streams[1].trySend(EphemeralEvent.Queued)

        src.streams[0].trySend(final(msg("user", "uno"), msg("assistant", "ok"), late = "tarde"))

        assertEquals(listOf("uno", "ok"), vm.state.value.texts())
        assertEquals("tarde", vm.state.value.draft)
    }

    /** S6: a failed turn keeps nothing; its message and what queued behind it return to the draft. */
    @Test
    fun `a failed turn returns its text to the draft`() {
        val vm = EphemeralChatViewModel(src)
        vm.setDraft("uno"); vm.send()
        vm.setDraft("dos"); vm.send()
        src.streams[1].trySend(EphemeralEvent.Queued)

        src.streams[0].trySend(EphemeralEvent.Failed("ErrorProveedor", notIncorporated = "dos"))

        assertEquals(emptyList(), vm.state.value.texts())
        assertEquals("uno\ndos", vm.state.value.draft)
        assertEquals(ChatProblem.TurnFailed("ErrorProveedor"), vm.state.value.problem)
        assertNull(vm.state.value.turn)
        assertEquals(emptyList(), src.history)
    }

    /** S6: a joined message the agent already took is not handed back by the server, but is not lost. */
    @Test
    fun `a failed turn returns every joined message, not only the first`() {
        val vm = EphemeralChatViewModel(src)
        vm.setDraft("uno"); vm.send()
        src.streams[0].trySend(EphemeralEvent.Started)
        vm.setDraft("dos"); vm.send()
        src.streams[1].trySend(EphemeralEvent.Queued)

        src.streams[0].trySend(EphemeralEvent.Failed("ErrorProveedor", notIncorporated = null))

        assertEquals("uno\ndos", vm.state.value.draft)
    }

    /** S3/S6: a refused turn ran nothing: the message comes back with the reason. */
    @Test
    fun `a refused turn returns its text with the error`() {
        val vm = EphemeralChatViewModel(src)
        vm.setDraft("uno"); vm.send()
        val refusal = HttpErrors.invalid("x")

        src.streams[0].trySend(EphemeralEvent.Rejected(refusal))

        assertEquals(emptyList(), vm.state.value.texts())
        assertEquals("uno", vm.state.value.draft)
        assertEquals(ChatProblem.SendFailed(refusal), vm.state.value.problem)
    }

    /** S10: without network the message waits as pending instead of failing. */
    @Test
    fun `a message that cannot reach the server waits as pending`() {
        val vm = EphemeralChatViewModel(src)
        vm.setDraft("uno"); vm.send()

        src.streams[0].trySend(EphemeralEvent.Interrupted(ApiResult.NetworkError(IOException("offline"))))

        assertEquals(listOf("uno"), vm.state.value.queued.map { it.text })
        assertEquals(emptyList(), vm.state.value.texts())
        assertEquals("", vm.state.value.draft)
        assertNull(vm.state.value.problem)
        assertNull(vm.state.value.turn)
    }

    /** S10: when the network is back the pending messages are sent, in order. */
    @Test
    fun `pending messages are sent when the network is back`() {
        val vm = EphemeralChatViewModel(src)
        vm.setDraft("uno"); vm.send()
        src.online.value = false
        src.streams[0].trySend(EphemeralEvent.Interrupted(ApiResult.NetworkError(IOException("offline"))))

        src.online.value = true

        assertEquals(listOf("uno", "uno"), src.turns.map { it.text })
        assertEquals(emptyList(), vm.state.value.queued)
        assertEquals(listOf("uno"), vm.state.value.texts())
    }

    /** S10: the server could not be reached although the device is online: tried again a bit later. */
    @Test
    fun `a pending message is retried later while the device stays online`() {
        val vm = EphemeralChatViewModel(src)
        vm.setDraft("uno"); vm.send()
        src.streams[0].trySend(EphemeralEvent.Interrupted(ApiResult.NetworkError(IOException("timeout"))))
        assertEquals(1, src.turns.size)

        main.dispatcher.scheduler.advanceTimeBy(EphemeralChatViewModel.RETRY_MILLIS + 1)

        assertEquals(listOf("uno", "uno"), src.turns.map { it.text })
        assertEquals(emptyList(), vm.state.value.queued)
    }

    /** S10: a pending message can be cancelled while it waits. */
    @Test
    fun `a pending message can be cancelled`() {
        val vm = EphemeralChatViewModel(src)
        vm.setDraft("uno"); vm.send()
        src.online.value = false
        src.streams[0].trySend(EphemeralEvent.Interrupted(ApiResult.NetworkError(IOException("offline"))))

        vm.cancelQueued(vm.state.value.queued.single().key)
        src.online.value = true

        assertEquals(emptyList(), vm.state.value.queued)
        assertEquals(1, src.turns.size)
    }

    /** S6: a stream cut without an outcome loses the turn; the text is not lost. */
    @Test
    fun `an interrupted turn returns its text`() {
        val vm = EphemeralChatViewModel(src)
        vm.setDraft("uno"); vm.send()

        src.streams[0].trySend(EphemeralEvent.Interrupted(null))

        assertEquals("uno", vm.state.value.draft)
        assertEquals(ChatProblem.TurnInterrupted, vm.state.value.problem)
    }

    /** S6: stop cuts the request, which cancels the turn on the server; the text comes back. */
    @Test
    fun `stop cancels the running turn`() {
        val vm = EphemeralChatViewModel(src)
        vm.setDraft("uno"); vm.send()
        src.streams[0].trySend(EphemeralEvent.Started)

        vm.stop()

        assertNull(vm.state.value.turn)
        assertEquals(emptyList(), vm.state.value.texts())
        assertEquals("uno", vm.state.value.draft)
        assertNull(vm.state.value.problem)
    }

    /** S6: the server takes at most 500 history messages: the oldest are left out. */
    @Test
    fun `a turn sends at most the newest 500 history messages`() {
        repeat(510) { src.history += msg(if (it % 2 == 0) "user" else "assistant", "m$it") }
        val vm = EphemeralChatViewModel(src)

        vm.setDraft("x"); vm.send()

        assertEquals(500, src.turns.single().history.size)
        assertEquals("m10", src.turns.single().history.first().content)
    }

    /** S9: closing forgets the ephemeral here and on the server, after confirming. */
    @Test
    fun `closing asks first and then forgets the ephemeral`() {
        val vm = EphemeralChatViewModel(src)

        vm.askClose()
        assertTrue(vm.state.value.confirmClose)
        vm.dismissClose()
        assertFalse(vm.state.value.confirmClose)

        vm.askClose()
        vm.confirmClose()

        assertTrue(src.closed)
        assertTrue(vm.state.value.closed)
    }

    /** S9: a server that cannot be reached does not keep the ephemeral on this device. */
    @Test
    fun `closing works even when the server cannot be reached`() {
        src.closeResult = ApiResult.NetworkError(java.io.IOException("offline"))
        val vm = EphemeralChatViewModel(src)

        vm.askClose()
        vm.confirmClose()

        assertTrue(vm.state.value.closed)
    }

    /** Drafts: an unsent text survives leaving the chat and comes back when it is reopened. */
    @Test
    fun `an unsent text is kept and comes back when the chat reopens`() {
        val draft = FakeChatDraft()
        EphemeralChatViewModel(src, draft = draft).setDraft("a medio escribir")

        assertEquals("a medio escribir", draft.saved)
        assertEquals("a medio escribir", EphemeralChatViewModel(src, draft = draft).state.value.draft)
    }

    @Test
    fun `sending forgets the draft`() {
        val draft = FakeChatDraft("hola")
        val vm = EphemeralChatViewModel(src, draft = draft)

        vm.send()

        assertEquals("", draft.saved)
    }

    @Test
    fun `closing the ephemeral forgets its draft`() {
        val draft = FakeChatDraft("pendiente")
        val vm = EphemeralChatViewModel(src, draft = draft)

        vm.confirmClose()

        assertEquals("", draft.saved)
    }
}
