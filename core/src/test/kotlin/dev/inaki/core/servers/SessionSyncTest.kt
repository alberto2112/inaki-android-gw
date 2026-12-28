package dev.inaki.core.servers

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.InakiApi
import dev.inaki.core.api.Message
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** chat-sync S1, S3, S4: the one way messages are asked for. */
class SessionSyncTest {
    private val web = MockWebServer()
    private val messages = FakeMessageCache()
    private lateinit var sync: SessionSync

    @Before
    fun setUp() {
        web.start()
        val api = InakiApi(web.url("/"), OkHttpClient()) { "tok" }
        sync = SessionSync(messages) { id -> api.takeIf { id == "srv" } }
    }

    @After
    fun tearDown() = web.close()

    private fun page(vararg newestFirst: Long, next: Long? = null, newer: Long? = null) {
        val rows = newestFirst.joinToString(",") { """{"id":$it,"role":"assistant","content":"m$it"}""" }
        web.enqueue(
            MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
                .body("""{"mensajes":[$rows],"siguiente":$next,"recientes":$newer}""").build(),
        )
    }

    private fun asked() = List(web.requestCount) { web.takeRequest().url }.map { it.queryParameter("after") }

    @Test
    fun `a session never caught up asks for its newest page`() = runTest {
        page(3, 2)

        assertIs<ApiResult.Ok<Unit>>(sync.catchUp("srv", "s1"))

        val url = web.takeRequest().url
        assertEquals("/v1/sessions/s1/messages", url.encodedPath)
        assertEquals(null, url.queryParameter("after"))
        assertEquals("100", url.queryParameter("limit"))
    }

    @Test
    fun `a session caught up before asks for what comes after the last number`() = runTest {
        messages.mark = SyncMark(after = 40)
        page(42, 41)

        sync.catchUp("srv", "s1")

        assertEquals(listOf<String?>("40"), asked())
    }

    /** Two at once would both ask from the same place. */
    @Test
    fun `a session catches up once at a time, others do not wait`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val asking = mutableListOf<String>()
        val slow = SessionSync(messages) { id -> asking += id; gate.await(); null }

        val runs = listOf("a" to "s1", "a" to "s1", "b" to "s2").map { (server, session) -> launch { slow.catchUp(server, session) } }
        runCurrent()
        assertEquals(listOf("a", "b"), asking)
        gate.complete(Unit)
        runs.forEach { it.join() }

        assertEquals(listOf("a", "b", "a"), asking)
    }

    /** The last number held goes in the question too: a server that has it is still the same one. */
    @Test
    fun `the last message held is asked for again to see it is still there`() = runTest {
        messages.mark = SyncMark(after = 40, anchor = Message(40, "assistant", "m40"))
        page(41, 40)

        sync.catchUp("srv", "s1")

        assertEquals(listOf<String?>("39"), asked())
    }

    /** A server restored from a backup numbers new messages below the last one held here. */
    @Test
    fun `a server that no longer has the last message held is read from its newest page`() = runTest {
        messages.mark = SyncMark(after = 40, anchor = Message(40, "assistant", "m40"))
        page()
        page(12, 11)

        assertIs<ApiResult.Ok<Unit>>(sync.catchUp("srv", "s1"))

        assertEquals(listOf<String?>("39", null), asked())
        assertEquals(listOf<Long?>(null), messages.asked, "the answer that does not fit is not stored")
    }

    @Test
    fun `the same number on another message is not the last message held`() = runTest {
        messages.mark = SyncMark(after = 40, anchor = Message(40, "assistant", "m40", timestamp = "2026-12-01T10:00:00Z"))
        page(41, 40)
        page(41, 40)

        sync.catchUp("srv", "s1")

        assertEquals(listOf<String?>("39", null), asked())
    }

    @Test
    fun `more than one page is followed until the newest`() = runTest {
        messages.mark = SyncMark(after = 40)
        page(42, 41, newer = 42)
        page(43)

        sync.catchUp("srv", "s1")

        assertEquals(listOf<String?>("40", "42"), asked())
        assertEquals(listOf<Long?>(40, 42), messages.asked)
    }

    @Test
    fun `when more is missing than the device keeps it starts over from the newest page`() = runTest {
        messages.mark = SyncMark(after = 1)
        page(2, newer = 2)
        page(3, newer = 3)
        page(4, newer = 4)
        page(900, 899, next = 899)

        sync.catchUp("srv", "s1")

        assertEquals(listOf<String?>("1", "2", "3", null), asked())
    }

    @Test
    fun `a page a rewind made stale is asked for again`() = runTest {
        messages.mark = SyncMark(after = 40)
        messages.rewinds = 1
        page(42, 41)
        page(43)

        assertIs<ApiResult.Ok<Unit>>(sync.catchUp("srv", "s1"))

        assertEquals(2, web.requestCount)
        assertEquals<List<Long?>?>(listOf(43L), messages.kept["srv" to "s1"]?.map { it.id })
    }

    @Test
    fun `a failure is told and stores nothing`() = runTest {
        web.enqueue(MockResponse.Builder().code(500).body("""{"error":"interno","detalle":"x"}""").build())

        assertIs<ApiResult.HttpError>(sync.catchUp("srv", "s1"))
        assertIs<ApiResult.HttpError>(sync.catchUp("unpaired", "s1"))
        assertEquals(emptyMap(), messages.kept)
    }

    /** A message still to be read changes later: the next catch-up must ask for it again. */
    @Test
    fun `an answer after a message still to be read is not the end of what is settled`() {
        val page = dev.inaki.core.api.MessagePage(
            listOf(
                dev.inaki.core.api.Message(9, "assistant", "otra"),
                dev.inaki.core.api.Message(8, "user", "en cola", delivery = dev.inaki.core.api.Message.QUEUED),
                dev.inaki.core.api.Message(7, "assistant", "una"),
            ),
            next = null,
        )

        assertEquals(7L, page.lastSettled())
    }
}
