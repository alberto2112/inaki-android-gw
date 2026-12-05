package dev.inaki.core.outbox

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.SendResult
import dev.inaki.core.api.SendState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals

class OutboxSenderTest {
    private class FakeOutbox : Outbox {
        val rows = MutableStateFlow<List<QueuedMessage>>(emptyList())
        private var ids = 1L

        override fun observe(serverId: String, sessionId: String): Flow<List<QueuedMessage>> =
            rows.map { all -> all.filter { it.serverId == serverId && it.sessionId == sessionId } }

        override suspend fun add(
            serverId: String,
            sessionId: String,
            text: String,
            now: Long,
            files: List<dev.inaki.core.api.Upload>,
            voice: dev.inaki.core.api.Upload?,
        ): QueuedMessage = QueuedMessage(ids++, serverId, sessionId, text, now).also { rows.value = rows.value + it }

        override suspend fun parts(id: Long): QueuedParts? = null

        override suspend fun waiting(): List<QueuedMessage> = rows.value.filter { it.failure == null }.sortedBy { it.id }

        override suspend fun remove(id: Long) {
            rows.value = rows.value.filterNot { it.id == id }
        }

        override suspend fun fail(id: Long, errorClass: String) {
            rows.value = rows.value.map { if (it.id == id) it.copy(failure = errorClass) else it }
        }

        override suspend fun retry(id: Long) = Unit

        fun texts() = rows.value.map { it.text }
    }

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
}
