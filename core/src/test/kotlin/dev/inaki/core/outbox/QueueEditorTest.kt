package dev.inaki.core.outbox

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.Message
import dev.inaki.core.api.SendResult
import dev.inaki.core.api.SendState
import dev.inaki.core.servers.FakeMessageCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class QueueEditorTest {
    private val outbox = FakeOutbox()
    private val copy = FakeMessageCache()
    private val sent = mutableListOf<Pair<String, String?>>()
    private val asked = mutableListOf<List<String>>()
    private var scheduled = 0

    /** What the server answers to a withdrawal; by default it gives back all it is asked for. */
    private var withdraw: suspend (List<String>) -> ApiResult<List<String>> = { ApiResult.Ok(it) }

    private val sender = OutboxSender(outbox) {
        sent += it.text to it.replaces
        ApiResult.Ok(SendResult(SendState.STARTED))
    }

    private fun TestScope.editor(scope: CoroutineScope = backgroundScope) = QueueEditor(
        outbox, sender, copy, scope,
        schedule = { scheduled++ },
        withdraw = { _, _, ids -> asked += ids; withdraw(ids) },
    )

    /** A, B and C queued on the server, in the copy as such. */
    private suspend fun threeOnServer() {
        listOf("A", "B", "C").forEachIndexed { i, text ->
            outbox.add("srv", "s1", text, i.toLong(), clientMessageId = "c$text")
            copy.keep("srv", "s1", listOf(Message(10L + i, "user", text, clientMessageId = "c$text", delivery = Message.QUEUED)))
        }
        outbox.delivered("srv", "s1", listOf("cA", "cB", "cC"))
    }

    @Test
    fun `editing takes the message and the ones after it out of the server`() = runTest {
        threeOnServer()

        val edit = editor().begin("srv", "s1", "cB")

        assertEquals("B", assertIs<QueueEditor.Edit.Open>(edit).text)
        assertEquals(listOf(listOf("cB", "cC")), asked)
        assertEquals(listOf("B", "C"), outbox.waiting().map { it.text })
        assertEquals(listOf("A"), copy.recent("srv", "s1").map { it.content })
        // If the process dies now, WorkManager sends the original.
        assertEquals(1, scheduled)
        assertEquals(OutboxSender.Outcome.RETRY, sender.drain())
        assertEquals(emptyList(), sent)
    }

    @Test
    fun `saving sends the new text and then the ones after it`() = runTest {
        threeOnServer()
        val editor = editor()
        editor.begin("srv", "s1", "cA")

        assertTrue(editor.save("srv", "s1", "cA", "A corregido"))
        runCurrent()

        assertEquals(listOf("A corregido" to "cA", "B" to null, "C" to null), sent)
    }

    @Test
    fun `leaving the edit sends the original and then the ones after it`() = runTest {
        threeOnServer()
        val editor = editor()
        editor.begin("srv", "s1", "cA")

        editor.cancel("srv", "s1")
        runCurrent()

        assertEquals(listOf<Pair<String, String?>>("A" to null, "B" to null, "C" to null), sent)
    }

    @Test
    fun `saving it as it was sends the original`() = runTest {
        threeOnServer()
        val editor = editor()
        editor.begin("srv", "s1", "cC")

        assertTrue(editor.save("srv", "s1", "cC", "C"))
        runCurrent()

        assertEquals(listOf<Pair<String, String?>>("C" to null), sent)
    }

    @Test
    fun `a message the agent already read cannot be edited, and nothing is sent again`() = runTest {
        threeOnServer()
        withdraw = { ApiResult.HttpError(409, "mensaje_entregado", "") }

        assertEquals(QueueEditor.Edit.AlreadyRead, editor().begin("srv", "s1", "cA"))
        runCurrent()

        assertEquals(emptyList(), sent)
        assertEquals(listOf("B" to true, "C" to true), outbox.rows.value.map { it.text to it.onServer })
    }

    /** The server may have withdrawn them and the answer be lost: they go again, with the ids it knows. */
    @Test
    fun `without an answer nothing is edited and the originals are sent again`() = runTest {
        threeOnServer()
        withdraw = { ApiResult.NetworkError(IOException("offline")) }

        assertIs<QueueEditor.Edit.Failed>(editor().begin("srv", "s1", "cB"))
        runCurrent()

        assertEquals(listOf<Pair<String, String?>>("B" to null, "C" to null), sent)
    }

    @Test
    fun `a message waiting for the network is edited though the server does not answer`() = runTest {
        withdraw = { awaitCancellation() }
        outbox.add("srv", "s1", "sin red", 1, clientMessageId = "c1")
        val editor = editor()

        assertIs<QueueEditor.Edit.Open>(editor.begin("srv", "s1", "c1"))
        assertTrue(editor.save("srv", "s1", "c1", "sin red, corregido"))
        runCurrent()

        assertEquals(listOf<Pair<String, String?>>("sin red, corregido" to "c1"), sent)
    }

    @Test
    fun `a message the server refused is edited without asking it`() = runTest {
        outbox.add("srv", "s1", "A", 1, clientMessageId = "cA")
        outbox.fail(outbox.rows.value.single().id, "invalido")

        assertIs<QueueEditor.Edit.Open>(editor().begin("srv", "s1", "cA"))
        assertEquals(emptyList(), asked)
    }

    /** The server took it and the answer was lost: here it only looks like it never left. */
    @Test
    fun `a message that may be on the server is taken back from it`() = runTest {
        outbox.add("srv", "s1", "A", 1, clientMessageId = "cA")
        outbox.add("srv", "s1", "B", 2, clientMessageId = "cB")

        assertIs<QueueEditor.Edit.Open>(editor().begin("srv", "s1", "cA"))

        assertEquals(listOf(listOf("cA", "cB")), asked)
        assertEquals(listOf("A", "B"), outbox.waiting().map { it.text })
    }

    /** The first edit never got to take the original back: the second one does. */
    @Test
    fun `editing it again takes back the original too`() = runTest {
        outbox.add("srv", "s1", "A", 1, clientMessageId = "cA")
        outbox.rewrite(outbox.rows.value.single().id, "A bis", "cA2")

        assertIs<QueueEditor.Edit.Open>(editor().begin("srv", "s1", "cA2"))

        assertEquals(listOf(listOf("cA2", "cA")), asked)
    }

    @Test
    fun `nor is it edited once the agent read it, and the ones after it still go`() = runTest {
        outbox.add("srv", "s1", "A", 1, clientMessageId = "cA")
        outbox.add("srv", "s1", "B", 2, clientMessageId = "cB")
        withdraw = { ApiResult.HttpError(409, "mensaje_entregado", "") }

        assertEquals(QueueEditor.Edit.AlreadyRead, editor().begin("srv", "s1", "cA"))
        runCurrent()

        assertEquals(listOf<Pair<String, String?>>("B" to null), sent)
    }

    @Test
    fun `a message that is gone was read`() = runTest {
        assertEquals(QueueEditor.Edit.AlreadyRead, editor().begin("srv", "s1", "nope"))
    }

    /** It had reached the server after all (its answer was lost), and the agent read it meanwhile. */
    @Test
    fun `saving a message read meanwhile says so`() = runTest {
        outbox.add("srv", "s1", "uno", 1, clientMessageId = "c1")
        val editor = editor()
        editor.begin("srv", "s1", "c1")
        outbox.confirm("srv", "s1", listOf("c1"))

        assertFalse(editor.save("srv", "s1", "c1", "otro"))
        runCurrent()

        assertEquals(emptyList(), sent)
    }

    @Test
    fun `a message after it that the server did not give back was read`() = runTest {
        threeOnServer()
        withdraw = { ApiResult.Ok(listOf("cA", "cC")) }

        editor().begin("srv", "s1", "cA")

        assertEquals(listOf("A", "C"), outbox.texts())
        assertEquals(listOf("B"), copy.recent("srv", "s1").map { it.content })
    }
}
