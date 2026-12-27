package dev.inaki.app.devicetools

import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.devicetools.SmsListenRequest
import dev.inaki.core.devicetools.SmsListening
import dev.inaki.core.devicetools.SmsSessions
import dev.inaki.core.devicetools.SmsSubscription
import dev.inaki.core.devicetools.SmsSubscriptionStore
import dev.inaki.core.devicetools.WaitingSms
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Duration
import java.time.Instant
import kotlin.test.assertEquals

/** The wait before SMS enter their session (listen-sms S6). */
@OptIn(ExperimentalCoroutinesApi::class)
class SmsDeliveriesTest {
    private class Store : SmsSubscriptionStore {
        val rows = MutableStateFlow<List<SmsSubscription>>(emptyList())
        var held = listOf<WaitingSms>()
        val sent = mutableListOf<String>()
        override fun observe() = rows
        override suspend fun all() = rows.value
        override suspend fun put(subscription: SmsSubscription) { rows.value = listOf(subscription) }
        override suspend fun remove(serverId: String, sessionId: String) { rows.value = emptyList() }
        override suspend fun hold(subscription: SmsSubscription, text: String, at: Instant) { held = held + WaitingSms(held.size + 1L, text, at) }
        override suspend fun waiting(subscription: SmsSubscription) = held
        override suspend fun dropWaiting(subscription: SmsSubscription) { held = emptyList() }
        override suspend fun turns(subscription: SmsSubscription, since: Instant) = emptyList<Instant>()
        override suspend fun deliver(subscription: SmsSubscription, ids: List<Long>, text: String, at: Instant) { held = emptyList(); sent += text }
    }

    private object Sessions : SmsSessions {
        override suspend fun open(serverId: String, agentId: String, title: String, instructions: String) = "s1"
        override suspend fun update(serverId: String, sessionId: String, instructions: String) = SmsSessions.Update.DONE
    }

    @Test
    fun `an SMS waits for others, goes in once, and a worker stands by`() = runTest {
        val clock = { Instant.ofEpochMilli(currentTime) }
        val store = Store()
        val listening = SmsListening(store, Sessions, String::equals, granted = { true }, clock = clock)
        listening.start(AgentKey("srv", "dev"), "Dev", SmsListenRequest.Start("600", "x", null, 24), null)
        var outbox = 0
        val workers = mutableListOf<Duration>()
        val deliveries = SmsDeliveries(backgroundScope, listening, { outbox++ }, clock, workers::add)

        listening.receive("600", "uno")
        deliveries.kick()
        advanceTimeBy(5_000)
        listening.receive("600", "dos")
        deliveries.kick()
        advanceTimeBy(14_999)
        assertEquals(emptyList(), store.sent)
        advanceTimeBy(2)
        advanceUntilIdle()

        assertEquals(1, store.sent.size)
        assertEquals(1, outbox)
        assertEquals(listOf(30L, 25L), workers.map { it.seconds })
    }
}
