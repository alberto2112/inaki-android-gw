package dev.inaki.app.devicetools

import dev.inaki.core.devicetools.Confirmation
import dev.inaki.core.devicetools.SmsConfirmationRequest
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class ConfirmationNotificationSyncTest {
    private val broker = ConfirmationBroker()
    private val onScreen = MutableStateFlow(false)
    private val shown = mutableListOf<Long>()
    private val cancelled = mutableListOf<Long>()
    private val surface = object : ConfirmationNotificationSurface {
        override fun show(pending: PendingConfirmation) { shown += pending.id }
        override fun cancel(id: Long) { cancelled += id }
    }
    private val request = SmsConfirmationRequest(listOf("+34600"), emptyList(), "hola", null)

    @Test
    fun `off screen a request is notified and the notification goes when it is answered`() = runTest(UnconfinedTestDispatcher()) {
        backgroundScope.launch { ConfirmationNotificationSync(broker.pending, onScreen, surface).run() }
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { broker.confirm(request) }
        val id = broker.pending.value.single().id

        assertEquals(listOf(id), shown)

        broker.answer(id, Confirmation.APPROVED)

        assertEquals(listOf(id), cancelled)
    }

    @Test
    fun `on screen nothing is notified and showing the app dismisses what was`() = runTest(UnconfinedTestDispatcher()) {
        backgroundScope.launch { ConfirmationNotificationSync(broker.pending, onScreen, surface).run() }
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { broker.confirm(request) }
        val id = broker.pending.value.single().id
        assertEquals(listOf(id), shown)

        onScreen.value = true
        assertEquals(listOf(id), cancelled)

        onScreen.value = false
        assertEquals(listOf(id, id), shown)
    }

    @Test
    fun `a request that arrives on screen is not notified`() = runTest(UnconfinedTestDispatcher()) {
        onScreen.value = true
        backgroundScope.launch { ConfirmationNotificationSync(broker.pending, onScreen, surface).run() }
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { broker.confirm(request) }

        assertEquals(emptyList(), shown)
    }
}
