package dev.inaki.core.devicetools

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime

/** An in-memory [SmsSubscriptionStore]; [sent] holds what went to the outbox. */
class FakeSmsStore : SmsSubscriptionStore {
    val rows = MutableStateFlow<List<SmsSubscription>>(emptyList())
    val waiting = mutableMapOf<Pair<String, String>, List<WaitingSms>>()
    val turns = mutableMapOf<Pair<String, String>, List<Instant>>()
    val sent = mutableListOf<Pair<String, String>>()
    private var ids = 0L

    override fun observe(): Flow<List<SmsSubscription>> = rows
    override suspend fun all() = rows.value
    override suspend fun put(subscription: SmsSubscription) {
        rows.value = rows.value.filterNot { it.key() == subscription.key() } + subscription
    }
    override suspend fun remove(serverId: String, sessionId: String) {
        rows.value = rows.value.filterNot { it.key() == serverId to sessionId }
        waiting -= serverId to sessionId
    }
    override suspend fun hold(subscription: SmsSubscription, text: String, at: Instant) {
        waiting.merge(subscription.key(), listOf(WaitingSms(++ids, text, at))) { a, b -> a + b }
    }
    override suspend fun waiting(subscription: SmsSubscription) = waiting[subscription.key()].orEmpty()
    override suspend fun dropWaiting(subscription: SmsSubscription) { waiting -= subscription.key() }
    override suspend fun turns(subscription: SmsSubscription, since: Instant) =
        turns[subscription.key()].orEmpty().filter { it > since }.sorted()
    override suspend fun deliver(subscription: SmsSubscription, ids: List<Long>, text: String, at: Instant) {
        waiting[subscription.key()] = waiting(subscription).filterNot { it.id in ids }
        turns.merge(subscription.key(), listOf(at)) { a, b -> a + b }
        sent += subscription.sessionId to text
    }
    private fun SmsSubscription.key() = serverId to sessionId
}

class FakeSmsSessions : SmsSessions {
    val opened = mutableListOf<Triple<String, String, String>>()
    val updated = mutableListOf<Pair<String, String>>()
    var fails = false
    var update = SmsSessions.Update.DONE
    override suspend fun open(serverId: String, agentId: String, title: String, instructions: String): String? {
        if (fails) return null
        opened += Triple(agentId, title, instructions)
        return "ses-${opened.size}"
    }
    override suspend fun update(serverId: String, sessionId: String, instructions: String): SmsSessions.Update {
        updated += sessionId to instructions
        return update
    }
}

class SmsListeningTest {
    private var now = Instant.parse("2026-12-27T10:00:00Z")
    private val store = FakeSmsStore()
    private val sessions = FakeSmsSessions()
    private val dev = AgentKey("s1", "dev")
    private val ops = AgentKey("s1", "ops")
    private val granted = mutableSetOf(dev, ops)
    private val listening = SmsListening(
        store, sessions,
        sameNumber = { a, b -> a.filter(Char::isDigit).takeLast(9) == b.filter(Char::isDigit).takeLast(9) },
        granted = { it in granted },
        clock = { now },
        zone = { ZoneOffset.UTC },
    )

    private fun request(number: String = "+34600111222", hours: Int = 24, context: String? = null) =
        SmsListenRequest.Start(number, "agree on a time for dinner", context, hours)

    private suspend fun start(key: AgentKey = dev, request: SmsListenRequest.Start = request()) =
        listening.start(key, "Dev", request, "Isabelle")

    private fun pass(seconds: Long) { now = now.plusSeconds(seconds) }

    // --- start (listen-sms S2, S3, S10) ----------------------------------------------------------

    @Test
    fun `starting opens a session of its own with the purpose and the context`() = runTest {
        val started = assertIs<SmsStart.Listening>(start(request = request(context = "We talked about the 5th")))

        assertEquals(now.plus(Duration.ofHours(24)), started.subscription.until)
        val (agent, title, instructions) = sessions.opened.single()
        assertEquals("dev" to "SMS · Isabelle", agent to title)
        listOf("agree on a time for dinner", "We talked about the 5th", "+34600111222", "send_sms").forEach {
            assertTrue(it in instructions, it)
        }
    }

    @Test
    fun `a session that cannot be opened leaves nothing subscribed`() = runTest {
        sessions.fails = true
        assertEquals(SmsStart.SessionFailed, start())
        assertEquals(emptyList(), store.all())
    }

    @Test
    fun `starting again with the same number renews and keeps the session`() = runTest {
        start()
        pass(3600)
        val again = assertIs<SmsStart.Listening>(start(request = request("600 111 222", hours = 48)))

        assertEquals("ses-1", again.subscription.sessionId)
        assertEquals(now.plus(Duration.ofHours(48)), store.all().single().until)
        assertEquals(1, sessions.opened.size)
    }

    @Test
    fun `starting again when its session was deleted opens a new one`() = runTest {
        start()
        sessions.update = SmsSessions.Update.GONE
        assertEquals("ses-2", assertIs<SmsStart.Listening>(start()).subscription.sessionId)
        assertEquals(1, store.all().size)
    }

    @Test
    fun `another agent cannot listen to a number already listened to, until it ends`() = runTest {
        start()
        assertEquals(SmsStart.AlreadyListening, start(ops))
        pass(24 * 3600)
        assertIs<SmsStart.Listening>(start(ops))
    }

    // --- reception (S11) and grouping (S6) ---------------------------------------------------------

    @Test
    fun `an SMS from another number, or with the subscription over, is not kept`() = runTest {
        start()
        assertEquals(false, listening.receive("611000000", "hi"))
        pass(24 * 3600)
        assertEquals(false, listening.receive("600111222", "hi"))
        assertEquals(emptyMap(), store.waiting)
    }

    @Test
    fun `an SMS is not kept once the agent lost the tool`() = runTest {
        start()
        granted -= dev
        assertEquals(false, listening.receive("600111222", "hi"))
    }

    @Test
    fun `SMS within twenty seconds go in together, in order`() = runTest {
        start()
        assertEquals(true, listening.receive("600111222", "hola"))
        pass(10)
        listening.receive("600111222", "a las 9?")
        assertEquals(now.plusSeconds(10), listening.deliver().next)
        assertEquals(emptyList(), store.sent)

        pass(10)
        val delivery = listening.deliver()
        assertEquals(true to null, delivery.sent to delivery.next)
        val (session, text) = store.sent.single()
        assertEquals("ses-1", session)
        assertTrue(text.indexOf("hola") in 0 until text.indexOf("a las 9?"), text)
        assertTrue("Isabelle" in text && "+34600111222" in text && "2026-12-27 10:00" in text, text)
    }

    @Test
    fun `the fifteenth turn of an hour waits, grouped, for the first to be an hour old`() = runTest {
        start()
        val first = now.plusSeconds(20)
        repeat(14) {
            listening.receive("600111222", "n$it")
            pass(20)
            listening.deliver()
        }
        assertEquals(14, store.sent.size)

        listening.receive("600111222", "late 1")
        pass(60)
        listening.receive("600111222", "late 2")
        assertEquals(first.plusSeconds(3600), listening.deliver().next)
        assertEquals(14, store.sent.size)

        now = first.plusSeconds(3600)
        assertEquals(null, listening.deliver().next)
        assertTrue("late 1" in store.sent.last().second && "late 2" in store.sent.last().second)
    }

    @Test
    fun `an SMS received in time still goes in after the end`() = runTest {
        start(request = request(hours = 1))
        pass(3595)
        listening.receive("600111222", "just in time")
        pass(20)
        listening.deliver()
        assertEquals(1, store.sent.size)
    }

    // --- end and renewal (S9, S12) ------------------------------------------------------------------

    @Test
    fun `stopping ends it, drops what waited and keeps it renewable`() = runTest {
        start()
        listening.receive("600111222", "hola")
        assertEquals(true, listening.stop(dev, "600111222"))
        assertEquals(false, listening.stop(dev, "600111222"))
        assertEquals(emptyList(), listening.active(dev))
        pass(20)
        assertEquals(null, listening.deliver().next)
        assertEquals(emptyList(), store.sent)

        assertIs<SmsRenewal.Until>(listening.renew("s1", "ses-1"))
        assertEquals(1, listening.active(dev).size)
    }

    @Test
    fun `an agent cannot stop what another agent listens to`() = runTest {
        start()
        assertEquals(false, listening.stop(ops, "600111222"))
        assertEquals(1, listening.active(dev).size)
    }

    @Test
    fun `renewing starts the original duration again, also when it was over`() = runTest {
        start(request = request(hours = 48))
        pass(3600)
        assertEquals(SmsRenewal.Until(now.plus(Duration.ofHours(48))), listening.renew("s1", "ses-1"))
        pass(100 * 3600)
        assertEquals(SmsRenewal.Until(now.plus(Duration.ofHours(48))), listening.renew("s1", "ses-1"))
    }

    @Test
    fun `renewing changes nothing when another agent listens to the number or the tool is off`() = runTest {
        start(request = request(hours = 1))
        pass(3600)
        start(ops)
        assertEquals(SmsRenewal.AlreadyListening, listening.renew("s1", "ses-1"))
        listening.stop(ops, "600111222")
        granted -= dev
        assertEquals(SmsRenewal.NotAllowed, listening.renew("s1", "ses-1"))
        assertEquals(SmsRenewal.NotAllowed, listening.renew("s1", "nope"))
        assertEquals(emptyList(), listening.active(dev))
    }

    @Test
    fun `losing the tool ends its subscriptions, not those of others`() = runTest {
        start()
        start(ops, request("611222333"))
        granted -= dev
        listening.endUngranted()
        granted += dev
        assertEquals(0 to 1, listening.active(dev).size to listening.active(ops).size)
    }

    @Test
    fun `a session gone from the server takes its subscription with it`() = runTest {
        start()
        assertEquals("Isabelle", listening.sessionGone("s1", "ses-1")?.label)
        assertEquals(null, listening.sessionGone("s1", "ses-1"))
        assertEquals(emptyList(), store.all())
    }

    // --- automatic answers (S5) ---------------------------------------------------------------------

    @Test
    fun `an agent covers a number only while it listens to it`() = runTest {
        start()
        assertTrue(listening.covers(dev, listOf("600111222")))
        assertEquals(false, listening.covers(dev, listOf("600111222", "611222333")))
        assertEquals(false, listening.covers(dev, emptyList()))
        assertEquals(false, listening.covers(ops, listOf("600111222")))
        pass(24 * 3600)
        assertEquals(false, listening.covers(dev, listOf("600111222")))
    }

    @Test
    fun `whoever observes is told when a subscription runs out`() = runTest {
        val listening = SmsListening(store, sessions, String::equals, { true }, clock = { Instant.ofEpochMilli(currentTime) })
        listening.start(dev, "Dev", request(hours = 1), null)
        val seen = mutableListOf<Boolean>()
        backgroundScope.launch { listening.observe().collect { all -> seen += all.map { it.active } } }
        advanceTimeBy(3_599_000)
        assertEquals(listOf(true), seen)
        advanceTimeBy(2_000)
        assertEquals(listOf(true, false), seen)
    }

    @Test
    fun `an agent that lost the tool while the person was confirming does not start`() = runTest {
        granted -= dev
        assertEquals(SmsStart.NotAllowed, start())
        assertEquals(0 to 0, store.all().size to sessions.opened.size)
    }
}
