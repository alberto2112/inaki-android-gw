package dev.inaki.app.notifications

import dev.inaki.core.api.Message
import dev.inaki.core.events.ServerEvent
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.servers.LiveUpdate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class MessageNotificationsTest {
    private val updates = MutableSharedFlow<LiveUpdate>()
    private val onScreen = MutableStateFlow(false)
    private val shown = mutableListOf<IncomingMessage>()
    private val cleared = mutableListOf<Pair<String, String>>()
    private val surface = object : MessageNotificationSurface {
        override fun show(message: IncomingMessage) { shown += message }
        override fun clear(serverId: String, sessionId: String) { cleared += serverId to sessionId }
    }

    private fun notifications() = MessageNotifications(updates, onScreen, { _, sessionId -> SessionLabel("Title $sessionId", "agent-$sessionId") }, surface)

    private suspend fun emit(event: ServerEvent) = updates.emit(LiveUpdate("srv", StreamUpdate.Event(event)))

    private fun created(id: Long, role: String, content: String) =
        ServerEvent.MessageCreated("s1", Message(id = id, role = role, content = content), seq = id)

    @Test
    fun `off screen every agent message gets its own notification with its session title`() = runTest(UnconfinedTestDispatcher()) {
        backgroundScope.launch { notifications().run() }

        emit(created(1, "assistant", "First answer"))
        emit(created(2, "assistant", "Second answer"))

        assertEquals(
            listOf(
                IncomingMessage("srv", "s1", 1, "Title s1", "agent-s1", "First answer"),
                IncomingMessage("srv", "s1", 2, "Title s1", "agent-s1", "Second answer"),
            ),
            shown,
        )
    }

    @Test
    fun `own, tool and empty messages are not notified`() = runTest(UnconfinedTestDispatcher()) {
        backgroundScope.launch { notifications().run() }

        emit(created(1, "user", "hello"))
        emit(created(2, "tool", "{}"))
        emit(created(3, "assistant", "  \n "))

        assertEquals(emptyList(), shown)
    }

    @Test
    fun `on screen nothing is notified`() = runTest(UnconfinedTestDispatcher()) {
        onScreen.value = true
        backgroundScope.launch { notifications().run() }

        emit(created(1, "assistant", "Answer"))

        assertEquals(emptyList(), shown)
    }

    @Test
    fun `a long message is truncated on one line`() = runTest(UnconfinedTestDispatcher()) {
        backgroundScope.launch { notifications().run() }

        emit(created(1, "assistant", "## Title\n\n**bold**   `code` " + "x".repeat(400)))

        val text = shown.single().text
        assertEquals(MessageNotifications.PREVIEW_CHARS + 1, text.length)
        assertEquals("Title bold code x", text.take(17))
        assertEquals('…', text.last())
    }

    @Test
    fun `a file the agent sends is notified by its kind, not its file lines`() = runTest(UnconfinedTestDispatcher()) {
        backgroundScope.launch { notifications().run() }

        emit(created(1, "assistant", "@photo foto.jpg (image/jpeg) at file:p1\n@caption: Mira"))

        assertEquals("(photo) Mira", shown.single().text)
    }

    @Test
    fun `reading or deleting the session clears its notifications`() = runTest(UnconfinedTestDispatcher()) {
        backgroundScope.launch { notifications().run() }

        emit(ServerEvent.UnreadChanged("s1", 2, seq = 1))
        emit(ServerEvent.UnreadChanged("s1", 0, seq = 2))
        emit(ServerEvent.SessionDeleted("s2", seq = 3))

        assertEquals(listOf("srv" to "s1", "srv" to "s2"), cleared)
    }
}
