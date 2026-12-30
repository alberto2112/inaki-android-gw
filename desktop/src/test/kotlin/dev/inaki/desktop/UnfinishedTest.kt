package dev.inaki.desktop

import dev.inaki.core.api.Upload
import dev.inaki.core.outbox.Outbox
import dev.inaki.core.outbox.QueuedMessage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class UnfinishedTest {
    private val copying = CompletableDeferred<Unit>()
    private val added = mutableListOf<String>()

    /** It only adds, and the files of the first one take their time. */
    private val outbox = object : Outbox by Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Outbox::class.java), { _, method, _ -> error(method.name) }) as Outbox {
        override suspend fun add(serverId: String, sessionId: String, text: String, now: Long, files: List<Upload>, voice: Upload?, clientMessageId: String): QueuedMessage {
            if (text == "film") copying.await()
            added += text
            return QueuedMessage(1, serverId, sessionId, text, now)
        }
    }

    @Test
    fun `a text does not overtake the files before it, and closing waits for both`() = runTest(UnconfinedTestDispatcher()) {
        val unfinished = Unfinished()
        val ordered = OrderedOutbox(outbox, unfinished)
        launch { ordered.add("srv", "s1", "film", 1) }
        launch { ordered.add("srv", "s1", "text", 2) }
        launch { ordered.add("srv", "s2", "another session", 3) }
        assertEquals(listOf("another session"), added)

        val end = async { unfinished.end() }
        assertFalse(end.isCompleted)
        copying.complete(Unit)
        assertEquals(listOf("another session", "film", "text"), added)
        assertTrue(end.isCompleted)
    }
}
