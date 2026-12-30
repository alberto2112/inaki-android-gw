package dev.inaki.app.devicetools

import dev.inaki.core.devicetools.Confirmation
import dev.inaki.core.devicetools.SmsConfirmationRequest
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ConfirmationBrokerTest {
    private val broker = ConfirmationBroker()
    private val request = SmsConfirmationRequest(listOf("+34600"), listOf("+34611"), "hola", null)

    @Test
    fun `a request is pending until answered and approval returns approved`() = runTest(UnconfinedTestDispatcher()) {
        val answer = async { broker.confirm(request) }

        val pending = broker.pending.value.single()
        assertEquals(request, pending.request)
        assertTrue(broker.answer(pending.id, Confirmation.APPROVED))

        assertEquals(Confirmation.APPROVED, answer.await())
        assertTrue(broker.pending.value.isEmpty())
    }

    @Test
    fun `rejection returns rejected`() = runTest(UnconfinedTestDispatcher()) {
        val answer = async { broker.confirm(request) }

        broker.answer(broker.pending.value.single().id, Confirmation.REJECTED)

        assertEquals(Confirmation.REJECTED, answer.await())
    }

    @Test
    fun `the first answer wins and a second one is refused`() = runTest(UnconfinedTestDispatcher()) {
        val answer = async { broker.confirm(request) }
        val id = broker.pending.value.single().id

        assertTrue(broker.answer(id, Confirmation.REJECTED))
        assertFalse(broker.answer(id, Confirmation.APPROVED))

        assertEquals(Confirmation.REJECTED, answer.await())
    }

    @Test
    fun `a cancelled request is cleaned up`() = runTest(UnconfinedTestDispatcher()) {
        val job = launch(start = CoroutineStart.UNDISPATCHED) { broker.confirm(request) }
        val id = broker.pending.value.single().id

        job.cancel()
        job.join()

        assertTrue(broker.pending.value.isEmpty())
        assertFalse(broker.answer(id, Confirmation.APPROVED))
    }

    @Test
    fun `an unknown id is refused and requests are answered independently`() = runTest(UnconfinedTestDispatcher()) {
        val first = async { broker.confirm(request) }
        val second = async { broker.confirm(request.copy(text = "otro")) }
        val (a, b) = broker.pending.value

        assertFalse(broker.answer(-1, Confirmation.APPROVED))
        broker.answer(b.id, Confirmation.APPROVED)

        assertEquals(Confirmation.APPROVED, second.await())
        assertTrue(first.isActive)
        assertEquals(listOf(a), broker.pending.value)
        broker.answer(a.id, Confirmation.REJECTED)
        assertEquals(Confirmation.REJECTED, first.await())
    }
}
