package dev.inaki.core.servers

import dev.inaki.core.api.Session
import dev.inaki.core.api.User
import dev.inaki.core.events.ServerEvent
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.outbox.FakeOutbox
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class LiveEventsRecoveryTest {
    private val repo = FakeServerRepository()
    private val store = FakeSessionStore()
    private val marta = ServerPairing("dev1", User("marta", "Marta", "usuario"))
    private val streams = mutableMapOf<String, Channel<StreamUpdate>>()
    private val opened = mutableListOf<Pair<String, Long?>>()

    private fun live(applyBoom: Boolean = false) = LiveEvents(
        repo,
        if (applyBoom) object : SessionStore by store {
            override suspend fun setUnread(serverId: String, sessionId: String, unread: Int) {
                if (serverId == "srv-1") error("disk full")
                store.setUnread(serverId, sessionId, unread)
            }
        } else store,
        FakeMessageCache(),
        resync = {}, outbox = FakeOutbox(), resend = {}, folders = {},
    ) { server, last ->
        opened += server.id to last
        Channel<StreamUpdate>(Channel.UNLIMITED).also { streams[server.id] = it }.receiveAsFlow()
    }

    private suspend fun paired(id: String) = Server(id, "Casa", "https://$id", null, marta).also { repo.insert(it) }

    private fun TestScope.send(id: String, vararg events: ServerEvent) {
        events.forEach { streams.getValue(id).trySend(StreamUpdate.Event(it)) }
        runCurrent()
    }

    /** S5/S7: the app goes to the background and back: run() is cancelled and started again. */
    @Test
    fun `run cancelled and started again resumes from the persisted seq, one stream per server`() = runTest {
        paired("srv-1")
        val live = live()
        val job = backgroundScope.launch { live.run() }
        runCurrent()
        send("srv-1", ServerEvent.UnreadChanged("s1", 1, 7))
        job.cancel()
        runCurrent()

        backgroundScope.launch { live.run() }
        runCurrent()

        assertEquals(listOf("srv-1" to null, "srv-1" to 7L), opened)
    }

    /** S5: the stored Last-Event-ID is never ahead of what was applied: a failing apply must not persist its seq. */
    @Test
    fun `a failing apply does not persist its seq`() = runTest {
        paired("srv-1")
        val job = backgroundScope.launch { runCatching { live(applyBoom = true).run() } }
        runCurrent()
        send("srv-1", ServerEvent.UnreadChanged("s1", 1, 7))
        assertEquals(null, repo.lastEventId("srv-1"))
        job.cancel()
    }

    /** S7: one server's failing store call must not stop the other server's stream. */
    @Test
    fun `a failure while applying one server's event leaves the other server followed`() = runTest {
        paired("srv-1")
        paired("srv-2")
        var failure: Throwable? = null
        val job = backgroundScope.launch { runCatching { live(applyBoom = true).run() }.onFailure { failure = it } }
        runCurrent()
        send("srv-1", ServerEvent.UnreadChanged("s1", 1, 7))
        send("srv-2", ServerEvent.UnreadChanged("s1", 1, 8))
        assertTrue(failure == null && job.isActive, "run() died: $failure")
        assertEquals(8L, repo.lastEventId("srv-2"))
    }

    /** S7/S15: a re-pair stores seq=null; the restarted stream must not resume from the previous device's seq. */
    @Test
    fun `a stream restarted by a re-pair does not resume from the old Last-Event-ID`() = runTest {
        val server = paired("srv-1")
        repo.setLastEventId("srv-1", 41)
        backgroundScope.launch { live().run() }
        runCurrent()

        // ServerManager.pair order: update(pairing) first, setLastEventId(null) later.
        repo.update(server.copy(pairing = marta.copy(deviceId = "dev2")))
        runCurrent()
        repo.setLastEventId("srv-1", null)

        assertEquals(null, opened.last().second)
    }

    /** S7: a server whose event could not be applied says so and is followed again from what was applied. */
    @Test
    fun `a server whose apply failed reports it and is followed again from the applied seq`() = runTest {
        paired("srv-1")
        var failures = 1
        val live = LiveEvents(
            repo,
            object : SessionStore by store {
                override suspend fun setUnread(serverId: String, sessionId: String, unread: Int) {
                    if (failures-- > 0) error("disk busy")
                    store.setUnread(serverId, sessionId, unread)
                }
            },
            FakeMessageCache(),
            resync = {}, outbox = FakeOutbox(), resend = {}, folders = {},
        ) { server, last ->
            opened += server.id to last
            Channel<StreamUpdate>(Channel.UNLIMITED).also { streams[server.id] = it }.receiveAsFlow()
        }
        val seen = mutableListOf<StreamUpdate>()
        backgroundScope.launch { live.updates.collect { seen += it.update } }
        backgroundScope.launch { live.run() }
        runCurrent()
        repo.setLastEventId("srv-1", 6)

        send("srv-1", ServerEvent.UnreadChanged("s1", 1, 7))
        assertTrue(seen.any { it is StreamUpdate.Disconnected }, "no Disconnected for the failed server: $seen")
        assertEquals(listOf<Pair<String, Long?>>("srv-1" to null), opened)

        advanceTimeBy(LiveEvents.RETRY_AFTER_FAILURE_MILLIS + 1)
        assertEquals(listOf<Pair<String, Long?>>("srv-1" to null, "srv-1" to 6L), opened)
        send("srv-1", ServerEvent.UnreadChanged("s1", 1, 7))
        assertEquals(7L, repo.lastEventId("srv-1"))
    }
}
