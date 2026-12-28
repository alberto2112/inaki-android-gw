package dev.inaki.core.outbox

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.HttpErrors
import dev.inaki.core.api.InakiApi
import dev.inaki.core.api.Upload
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** S16: a queued message goes out as it was written: text alone, or with its kept files. */
class SendQueuedTest {
    private val server = MockWebServer()
    private lateinit var api: InakiApi

    /** Hands back whatever parts the test puts in it, by message id. */
    private class PartsOutbox(private val parts: Map<Long, QueuedParts?>, private val unreadable: Set<Long> = emptySet()) : Outbox {
        override fun observe(serverId: String, sessionId: String): Flow<List<QueuedMessage>> = emptyFlow()
        override suspend fun add(
            serverId: String,
            sessionId: String,
            text: String,
            now: Long,
            files: List<Upload>,
            voice: Upload?,
            clientMessageId: String,
        ): QueuedMessage = error("unused")
        override suspend fun parts(id: Long): QueuedParts? = if (id in unreadable) throw IOException("busy") else parts[id]
        override suspend fun waiting(): List<QueuedMessage> = emptyList()
        override suspend fun remove(id: Long) = Unit
        override suspend fun confirm(serverId: String, sessionId: String, clientMessageIds: Collection<String>) = Unit
        override suspend fun fail(id: Long, errorClass: String) = Unit
        override suspend fun retry(id: Long) = Unit
        override suspend fun delivered(serverId: String, sessionId: String, clientMessageIds: Collection<String>) = Unit
        override suspend fun returned(serverId: String, sessionId: String, clientMessageIds: Collection<String>) = false
        override suspend fun returnAll(serverId: String) = false
        override suspend fun forget(serverId: String, sessionId: String) = Unit
        override suspend fun rewrite(id: Long, text: String, clientMessageId: String) = false
        override suspend fun replaced(id: Long) = Unit
    }

    private fun upload(name: String, mime: String, bytes: String) =
        Upload(name, mime, bytes.toByteArray().toRequestBody(mime.toMediaType()))

    @Before
    fun setUp() {
        server.start()
        api = InakiApi(server.url("/"), OkHttpClient()) { "device-token" }
        server.enqueue(MockResponse.Builder().code(202).body("""{"estado":"iniciado"}""").addHeader("Content-Type", "application/json").build())
    }

    @After
    fun tearDown() = server.close()

    @Test
    fun `a message without files is sent as text`() = runTest {
        val message = QueuedMessage(1, "srv", "01J2", "hola", 1)

        assertIs<ApiResult.Ok<*>>(api.sendQueued(PartsOutbox(emptyMap()), message, withId = true))

        val request = server.takeRequest()
        assertTrue(request.headers["Content-Type"]!!.startsWith("application/json"))
        assertTrue(request.body!!.utf8().contains("hola"))
    }

    @Test
    fun `a message with files sends its text and files together`() = runTest {
        val message = QueuedMessage(2, "srv", "01J2", "para la cena", 1, files = listOf(QueuedFile("receta.pdf", "application/pdf")))
        val outbox = PartsOutbox(mapOf(2L to QueuedParts(listOf(upload("receta.pdf", "application/pdf", "pdf-bytes")), null)))

        assertIs<ApiResult.Ok<*>>(api.sendQueued(outbox, message, withId = true))

        val body = server.takeRequest().body!!.utf8()
        assertTrue(body.contains("name=\"texto\""), body)
        assertTrue(body.contains("para la cena"), body)
        assertTrue(body.contains("name=\"files[]\"; filename=\"receta.pdf\""), body)
        assertTrue(body.contains("pdf-bytes"), body)
    }

    /** chat-sync S9: an old server refuses fields it does not know, so the id only goes to one that takes it. */
    @Test
    fun `the client id goes with the message only when the server takes it`() = runTest {
        repeat(2) { server.enqueue(MockResponse.Builder().code(202).body("""{"estado":"duplicado","mensaje_id":9}""").build()) }
        val text = QueuedMessage(1, "srv", "01J2", "hola", 1, clientMessageId = "c-1")
        val withFile = text.copy(id = 2, files = listOf(QueuedFile("a.pdf", "application/pdf")))
        val outbox = PartsOutbox(mapOf(2L to QueuedParts(listOf(upload("a.pdf", "application/pdf", "x")), null)))

        api.sendQueued(outbox, text, withId = false)
        val again = assertIs<ApiResult.Ok<dev.inaki.core.api.SendResult>>(api.sendQueued(outbox, text, withId = true)).value
        api.sendQueued(outbox, withFile, withId = true)

        assertEquals(dev.inaki.core.api.SendState.DUPLICATE to 9L, again.state to again.messageId)
        val bodies = List(3) { server.takeRequest().body!!.utf8() }
        assertEquals("""{"texto":"hola"}""", bodies[0])
        assertEquals("""{"texto":"hola","client_message_id":"c-1"}""", bodies[1])
        assertTrue(bodies[2].contains("name=\"client_message_id\""), bodies[2])
    }

    @Test
    fun `a queued voice note goes as the voz part`() = runTest {
        val message = QueuedMessage(3, "srv", "01J2", "", 1, files = listOf(QueuedFile("voice.m4a", "audio/mp4", voice = true)))
        val outbox = PartsOutbox(mapOf(3L to QueuedParts(emptyList(), upload("voice.m4a", "audio/mp4", "aac-bytes"))))

        assertIs<ApiResult.Ok<*>>(api.sendQueued(outbox, message, withId = true))

        val body = server.takeRequest().body!!.utf8()
        assertTrue(body.contains("name=\"voz\"; filename=\"voice.m4a\""), body)
        assertTrue(!body.contains("name=\"texto\""), body)
    }

    @Test
    fun `a message whose files are gone is refused without a request`() = runTest {
        val message = QueuedMessage(4, "srv", "01J2", "", 1, files = listOf(QueuedFile("voice.m4a", "audio/mp4", voice = true)))

        val result = assertIs<ApiResult.HttpError>(api.sendQueued(PartsOutbox(mapOf(4L to null)), message, withId = true))

        assertEquals(HttpErrors.ATTACHMENT_LOST, result.error)
        assertEquals(0, server.requestCount)
    }

    /** A kept file that cannot be read right now is not lost: the message waits and is tried again. */
    @Test
    fun `a file that cannot be read right now is retried later, not refused`() = runTest {
        val message = QueuedMessage(7, "srv", "01J2", "", 1, files = listOf(QueuedFile("voice.m4a", "audio/mp4", voice = true)))
        val outbox = PartsOutbox(emptyMap(), unreadable = setOf(7L))
        val failed = mutableMapOf<Long, String>()
        val tracking = object : Outbox by outbox {
            override suspend fun waiting() = listOf(message).filter { it.id !in failed }
            override suspend fun fail(id: Long, errorClass: String) {
                failed[id] = errorClass
            }
        }

        assertIs<ApiResult.NetworkError>(api.sendQueued(tracking, message, withId = true))
        val outcome = OutboxSender(tracking) { api.sendQueued(tracking, it, withId = true) }.drain()

        assertEquals(OutboxSender.Outcome.RETRY, outcome)
        assertEquals(emptyMap(), failed)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `a lost file leaves the message refused, and the next one still goes`() = runTest {
        val outbox = PartsOutbox(emptyMap())
        val queue = mutableListOf(
            QueuedMessage(5, "srv", "01J2", "", 1, files = listOf(QueuedFile("voice.m4a", "audio/mp4", voice = true))),
            QueuedMessage(6, "srv", "01J2", "sigue", 2),
        )
        val failed = mutableMapOf<Long, String>()
        val tracking = object : Outbox by outbox {
            override suspend fun waiting() = queue.filter { it.id !in failed }
            override suspend fun remove(id: Long) {
                queue.removeAll { it.id == id }
            }
            override suspend fun fail(id: Long, errorClass: String) {
                failed[id] = errorClass
            }
        }

        val outcome = OutboxSender(tracking) { api.sendQueued(tracking, it, withId = true) }.drain()

        assertEquals(OutboxSender.Outcome.DONE, outcome)
        assertEquals(mapOf(5L to HttpErrors.ATTACHMENT_LOST), failed)
        assertEquals(listOf(5L), queue.map { it.id })
        assertEquals(1, server.requestCount)
    }
}
