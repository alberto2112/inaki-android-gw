package dev.inaki.core.outbox

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.Message
import dev.inaki.core.api.SendResult
import dev.inaki.core.api.SendState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class OutboxSenderTest {
    private val ok: ApiResult<SendResult> = ApiResult.Ok(SendResult(SendState.STARTED, emptyList(), null))
    private val offline: ApiResult<SendResult> = ApiResult.NetworkError(IOException("offline"))

    private fun http(status: Int, error: String): ApiResult<SendResult> = ApiResult.HttpError(status, error, "")

    /** S10: once the network is back, every queued message is sent, oldest first, and leaves the queue. */
    @Test
    fun `queued messages are sent in order and removed`() = runTest {
        val outbox = FakeOutbox()
        outbox.add("srv", "s1", "uno", 1)
        outbox.add("srv", "s1", "dos", 2)
        val sent = mutableListOf<String>()

        val outcome = OutboxSender(outbox) { sent += it.text; ok }.drain()

        assertEquals(OutboxSender.Outcome.DONE, outcome)
        assertEquals(listOf("uno", "dos"), sent)
        assertEquals(emptyList(), outbox.texts())
    }

    /** S10: still no network: nothing is lost, and the later message does not overtake the first. */
    @Test
    fun `a network error keeps the message and stops that server`() = runTest {
        val outbox = FakeOutbox()
        outbox.add("srv", "s1", "uno", 1)
        outbox.add("srv", "s1", "dos", 2)
        val sent = mutableListOf<String>()

        val outcome = OutboxSender(outbox) { sent += it.text; offline }.drain()

        assertEquals(OutboxSender.Outcome.RETRY, outcome)
        assertEquals(listOf("uno"), sent)
        assertEquals(listOf("uno", "dos"), outbox.texts())
    }

    /** S7: each server has its own queue: one that cannot be reached does not hold back another. */
    @Test
    fun `an unreachable server does not hold back another`() = runTest {
        val outbox = FakeOutbox()
        outbox.add("down", "s1", "uno", 1)
        outbox.add("up", "s2", "dos", 2)

        val outcome = OutboxSender(outbox) { if (it.serverId == "down") offline else ok }.drain()

        assertEquals(OutboxSender.Outcome.RETRY, outcome)
        assertEquals(listOf("uno"), outbox.texts())
    }

    /** S3: busy (429) or failing (5xx) servers are retried later; the message stays waiting. */
    @Test
    fun `a busy or failing server is retried later`() = runTest {
        for (error in listOf(http(429, "demasiadas_peticiones"), http(503, "no_disponible"))) {
            val outbox = FakeOutbox()
            outbox.add("srv", "s1", "uno", 1)

            val outcome = OutboxSender(outbox) { error }.drain()

            assertEquals(OutboxSender.Outcome.RETRY, outcome)
            assertEquals(listOf(null), outbox.rows.value.map { it.failure })
        }
    }

    /** S3: a refusal that will not change (session gone, token revoked) marks it failed, not retried forever. */
    @Test
    fun `a refused message is marked failed and the rest go on`() = runTest {
        val outbox = FakeOutbox()
        outbox.add("srv", "gone", "uno", 1)
        outbox.add("srv", "s1", "dos", 2)

        val outcome = OutboxSender(outbox) { if (it.sessionId == "gone") http(404, "sesion_no_encontrada") else ok }.drain()

        assertEquals(OutboxSender.Outcome.DONE, outcome)
        assertEquals(listOf("uno"), outbox.texts())
        assertEquals("sesion_no_encontrada", outbox.rows.value.single().failure)
    }

    /** S10: a message cancelled while an earlier one is on its way is not sent. */
    @Test
    fun `a message cancelled during an earlier send is not sent`() = runTest {
        val outbox = FakeOutbox()
        val first = outbox.add("srv", "s1", "uno", 1)
        val second = outbox.add("srv", "s1", "dos", 2)
        val sent = mutableListOf<String>()

        OutboxSender(outbox) { message ->
            sent += message.text
            if (message.id == first.id) outbox.remove(second.id)
            ok
        }.drain()

        assertEquals(listOf("uno"), sent)
    }

    /** S10: a run cut mid-send (WorkManager replacing it) finishes that message first, so it is not sent twice. */
    @Test
    fun `a run cut while sending finishes that message and stops before the next`() = runTest {
        val outbox = FakeOutbox()
        outbox.add("srv", "s1", "uno", 1)
        outbox.add("srv", "s1", "dos", 2)
        val answer = CompletableDeferred<ApiResult<SendResult>>()
        val sent = mutableListOf<String>()

        val run = launch { OutboxSender(outbox) { sent += it.text; answer.await() }.drain() }
        runCurrent()
        run.cancel()
        answer.complete(ok)
        run.join()

        assertEquals(listOf("uno"), sent)
        assertEquals(listOf("dos"), outbox.texts(), "the sent one left the queue; the next still waits")
    }

    /** S10: a replacement run started while a cut one still waits on the server does not send the same message again. */
    @Test
    fun `two runs at once send each message once`() = runTest {
        val outbox = FakeOutbox()
        outbox.add("srv", "s1", "uno", 1)
        val answer = CompletableDeferred<ApiResult<SendResult>>()
        val sent = mutableListOf<String>()
        val sender = OutboxSender(outbox) { sent += it.text; answer.await() }

        val first = launch { sender.drain() }
        runCurrent()
        val second = launch { sender.drain() }
        runCurrent()
        answer.complete(ok)
        first.join()
        second.join()

        assertEquals(listOf("uno"), sent)
        assertEquals(emptyList(), outbox.texts())
    }

    // --- chat-sync: every message is stored before it leaves ------------------------------------

    private suspend fun OutboxSender.say(text: String, id: String = text) = send("srv", "s1", text, 1, clientMessageId = id)

    @Test
    fun `a message written now is stored before it leaves and goes once the server has it`() = runTest {
        val outbox = FakeOutbox()
        val told = mutableListOf<String>()
        val sender = OutboxSender(outbox, sent = { m, r -> told += "${m.text} ${r.messageId} ${outbox.texts()}" }) {
            assertEquals(listOf("hola"), outbox.texts())
            ApiResult.Ok(SendResult(SendState.STARTED, messageId = 7))
        }

        assertIs<ApiResult.Ok<SendResult>>(sender.say("hola"))

        assertEquals(listOf("hola 7 [hola]"), told, "the device has its copy before it stops waiting")
        assertEquals(emptyList(), outbox.texts())
    }

    @Test
    fun `a message cut on the way stays and goes again with the same id`() = runTest {
        val outbox = FakeOutbox()
        val ids = mutableListOf<String?>()
        var answer = offline
        val sender = OutboxSender(outbox) { ids += it.clientMessageId; answer }

        assertIs<ApiResult.NetworkError>(sender.say("hola", "c-1"))
        assertEquals(listOf("hola"), outbox.texts())
        answer = ApiResult.Ok(SendResult(SendState.DUPLICATE, messageId = 7))
        assertEquals(OutboxSender.Outcome.DONE, sender.drain())

        assertEquals(listOf<String?>("c-1", "c-1"), ids)
        assertEquals(emptyList(), outbox.texts())
    }

    @Test
    fun `a failing server keeps the message, a refusal gives it back`() = runTest {
        val outbox = FakeOutbox()

        assertIs<ApiResult.NetworkError>(OutboxSender(outbox) { http(503, "no_disponible") }.say("uno"))
        assertEquals(listOf("uno"), outbox.texts())
        outbox.remove(1)

        assertIs<ApiResult.HttpError>(OutboxSender(outbox) { http(422, "solicitud_invalida") }.say("dos"))
        assertEquals(emptyList(), outbox.texts())
    }

    @Test
    fun `what waited is sent after receiving, and what the server already has is not sent`() = runTest {
        val outbox = FakeOutbox()
        outbox.add("srv", "s1", "llegó", 1, clientMessageId = "c-1")
        outbox.add("srv", "s1", "no llegó", 2, clientMessageId = "c-2")
        val steps = mutableListOf<String>()
        val sender = OutboxSender(
            outbox,
            receive = { server, session ->
                steps += "receive"
                outbox.confirm(server, session, listOf("c-1"))
                ApiResult.Ok(Unit)
            },
        ) { steps += it.text; ok }

        sender.drain()

        assertEquals(listOf("receive", "no llegó"), steps)
    }

    @Test
    fun `without network to receive nothing is sent`() = runTest {
        val outbox = FakeOutbox()
        outbox.add("srv", "s1", "uno", 1)
        val sender = OutboxSender(outbox, receive = { _, _ -> ApiResult.NetworkError(IOException("x")) }) { error("not sent") }

        assertEquals(OutboxSender.Outcome.RETRY, sender.drain())
    }

    @Test
    fun `a message written while another is on its way goes after it, and other sessions do not wait`() = runTest {
        val outbox = FakeOutbox()
        val slow = CompletableDeferred<ApiResult<SendResult>>()
        val sent = mutableListOf<String>()
        val sender = OutboxSender(outbox) { sent += it.text; if (it.text == "vídeo") slow.await() else ok }

        val video = launch { sender.say("vídeo") }
        runCurrent()
        val text = launch { sender.say("texto") }
        val other = launch { sender.send("srv", "s2", "otra", 1, clientMessageId = "o") }
        runCurrent()
        assertEquals(listOf("vídeo", "otra"), sent)
        slow.complete(ok)
        listOf(video, text, other).forEach { it.join() }

        assertEquals(listOf("vídeo", "otra", "texto"), sent)
    }

    @Test
    fun `a message another run sends while it waits its turn is sent once and has its answer`() = runTest {
        val outbox = FakeOutbox()
        val gate = CompletableDeferred<ApiResult<SendResult>>()
        val sent = mutableListOf<String>()
        val sender = OutboxSender(outbox) { sent += it.text; if (it.text == "uno") gate.await() else http(409, "turno_en_curso") }
        outbox.add("srv", "s1", "uno", 1)
        val run = launch { sender.drain() }
        runCurrent()
        var answer: ApiResult<SendResult>? = null
        val mine = launch { answer = sender.say("dos") }
        runCurrent()

        gate.complete(ok)
        run.join()
        mine.join()

        assertEquals(listOf("uno", "dos"), sent)
        assertIs<ApiResult.HttpError>(answer)
        assertEquals(emptyList(), outbox.texts())
    }

    @Test
    fun `only one server's queue can be sent`() = runTest {
        val outbox = FakeOutbox()
        outbox.add("a", "s1", "uno", 1)
        outbox.add("b", "s1", "dos", 2)

        OutboxSender(outbox) { ok }.drain("b")

        assertEquals(listOf("uno"), outbox.texts())
    }

    @Test
    fun `earlier messages whose answer was lost are received for before they go again`() = runTest {
        val outbox = FakeOutbox()
        val steps = mutableListOf<String>()
        val lost = CompletableDeferred<ApiResult<SendResult>>()
        val sender = OutboxSender(
            outbox,
            receive = { server, session ->
                steps += "receive"
                outbox.confirm(server, session, listOf("uno"))
                ApiResult.Ok(Unit)
            },
        ) { steps += it.text; if (it.text == "uno") lost.await() else ok }

        val first = launch { sender.say("uno") }
        runCurrent()
        var answer: ApiResult<SendResult>? = null
        val second = launch { answer = sender.say("dos") }
        runCurrent()
        lost.complete(offline)
        first.join()
        second.join()

        assertEquals(listOf("uno", "receive", "dos"), steps)
        assertIs<ApiResult.Ok<SendResult>>(answer)
    }

    @Test
    fun `a refused message nobody waits for any more stays, marked as refused`() = runTest {
        val outbox = FakeOutbox()

        OutboxSender(outbox) { http(422, "solicitud_invalida") }
            .send("srv", "s1", "hola", 1, clientMessageId = "c-1", wanted = { false })

        assertEquals(listOf("hola" to "solicitud_invalida"), outbox.rows.value.map { it.text to it.failure })
    }

    @Test
    fun `what is leaving right now is told while it is on its way`() = runTest {
        val gate = CompletableDeferred<ApiResult<SendResult>>()
        val sender = OutboxSender(FakeOutbox()) { gate.await() }

        val run = launch { sender.say("hola", "c-1") }
        runCurrent()
        assertEquals(setOf("c-1"), sender.sending.value)
        gate.complete(ok)
        run.join()

        assertEquals(emptySet(), sender.sending.value)
    }

    // --- waiting on the server, and editing --------------------------------------------------------

    private val queued: ApiResult<SendResult> = ApiResult.Ok(SendResult(SendState.QUEUED, delivery = Message.QUEUED))

    /** The agent has not read it: it can still be edited, so it stays here with its files, but is not sent again. */
    @Test
    fun `a message queued on the server stays, without waiting to be sent`() = runTest {
        val outbox = FakeOutbox()
        outbox.add("srv", "s1", "uno", 1, clientMessageId = "c1")
        val sent = mutableListOf<String>()
        val sender = OutboxSender(outbox) { sent += it.text; queued }

        assertEquals(OutboxSender.Outcome.DONE, sender.drain())
        assertEquals(OutboxSender.Outcome.DONE, sender.drain())

        assertEquals(listOf("uno"), sent)
        assertEquals(listOf(true), outbox.rows.value.map { it.onServer })
    }

    /** A deposit cannot be taken back: nothing of it is left to do here. */
    @Test
    fun `a message only deposited leaves the queue`() = runTest {
        val outbox = FakeOutbox()
        outbox.add("srv", "s1", "uno", 1, clientMessageId = "c1")

        OutboxSender(outbox) { ApiResult.Ok(SendResult(SendState.DEPOSITED, delivery = Message.DEPOSITED)) }.drain()

        assertEquals(emptyList(), outbox.texts())
    }

    /** The notice that the agent read it may arrive before the answer to the send. */
    @Test
    fun `a message read before its answer arrives does not come back`() = runTest {
        val outbox = FakeOutbox()
        outbox.add("srv", "s1", "uno", 1, clientMessageId = "c1")

        OutboxSender(outbox) { outbox.confirm("srv", "s1", listOf("c1")); queued }.drain()

        assertEquals(emptyList(), outbox.texts())
    }

    @Test
    fun `a held message stops the ones after it, not the ones before nor other sessions`() = runTest {
        val outbox = FakeOutbox()
        outbox.add("srv", "s1", "antes", 1)
        val edited = outbox.add("srv", "s1", "editado", 2)
        outbox.add("srv", "s1", "después", 3)
        outbox.add("srv", "s2", "otra sesión", 4)
        val sent = mutableListOf<String>()
        val sender = OutboxSender(outbox) { sent += it.text; ok }

        sender.hold(edited)

        // Not done: whoever drains tries again, also if this process dies with the hold.
        assertEquals(OutboxSender.Outcome.RETRY, sender.drain())
        assertEquals(setOf("antes", "otra sesión"), sent.toSet())

        sender.release("srv", "s1")

        assertEquals(OutboxSender.Outcome.DONE, sender.drain())
        assertEquals(listOf("editado", "después"), sent.takeLast(2))
    }

    /** A new message written meanwhile (a share, a voice note) goes behind the held one. */
    @Test
    fun `a message sent while one is held waits behind it`() = runTest {
        val outbox = FakeOutbox()
        val edited = outbox.add("srv", "s1", "editado", 1)
        val sender = OutboxSender(outbox) { error("not sent") }
        sender.hold(edited)

        val answer = sender.send("srv", "s1", "nuevo", 2, clientMessageId = "c2")

        assertIs<ApiResult.NetworkError>(answer)
        assertEquals(listOf("editado", "nuevo"), outbox.texts())
    }

    @Test
    fun `holding waits for what is on its way in that session`() = runTest {
        val outbox = FakeOutbox()
        val message = outbox.add("srv", "s1", "uno", 1, clientMessageId = "c1")
        outbox.add("srv", "s1", "dos", 2, clientMessageId = "c2")
        val answer = CompletableDeferred<ApiResult<SendResult>>()
        val sent = mutableListOf<String>()
        val sender = OutboxSender(outbox) { sent += it.text; answer.await() }
        backgroundScope.launch { sender.drain() }
        runCurrent()

        var held = false
        backgroundScope.launch { sender.hold(message); held = true }
        runCurrent()
        assertEquals(false, held)

        answer.complete(queued)
        runCurrent()

        assertEquals(true, held)
        assertEquals(listOf("uno"), sent)
        assertEquals(listOf(true, false), outbox.rows.value.map { it.onServer })
    }
}
