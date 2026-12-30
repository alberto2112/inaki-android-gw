package dev.inaki.desktop

import dev.inaki.core.api.Upload
import dev.inaki.core.outbox.Outbox
import dev.inaki.core.outbox.QueuedMessage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import java.io.IOException
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class UnfinishedTest {
    private val copying = CompletableDeferred<Unit>()
    private val added = CopyOnWriteArrayList<String>()

    /** It only adds, and the files of the first one take their time. */
    private val outbox = object : Outbox by Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Outbox::class.java), { _, method, _ -> error(method.name) }) as Outbox {
        override suspend fun add(serverId: String, sessionId: String, text: String, now: Long, files: List<Upload>, voice: Upload?, clientMessageId: String): QueuedMessage {
            if (text == "film") copying.await()
            added += text
            return QueuedMessage(1, serverId, sessionId, text, now)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val unfinished = Unfinished(scope)
    private val ordered = OrderedOutbox(outbox)

    /** The main thread, which runs nothing more once the window is closed. */
    private class Loop : CoroutineDispatcher() {
        @Volatile
        var ended = false

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            if (!ended) block.run()
        }
    }

    @After
    fun stop() = scope.cancel()

    @Test
    fun `a text does not overtake the files before it, and closing waits for both`() = runBlocking {
        val loop = Loop()
        val window = CoroutineScope(SupervisorJob() + loop)
        window.launch { unfinished.run { ordered.add("srv", "s1", "film", 1) } }
        window.launch { unfinished.run { ordered.add("srv", "s1", "text", 2) } }
        window.launch { unfinished.run { ordered.add("srv", "s2", "another session", 3) } }
        assertEquals(listOf("another session"), added)

        loop.ended = true
        window.cancel()
        val end = async(Dispatchers.Default) { unfinished.end() }
        delay(50)
        assertFalse(end.isCompleted)
        copying.complete(Unit)
        withTimeout(5_000) { end.await() }
        assertEquals(listOf("another session", "film", "text"), added)
    }

    @Test
    fun `what fails is told to whoever asked, and does not hold the end`() = runBlocking {
        assertFailsWith<IOException> { unfinished.run { throw IOException("gone") } }
        withTimeout(5_000) { unfinished.end() }
    }
}
