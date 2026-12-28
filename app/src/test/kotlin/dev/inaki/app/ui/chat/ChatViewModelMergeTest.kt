package dev.inaki.app.ui.chat

import dev.inaki.app.ui.MainDispatcherRule
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.DownloadedFileInfo
import dev.inaki.core.api.Message
import dev.inaki.core.api.MessagePage
import dev.inaki.core.api.SendResult
import dev.inaki.core.api.SendState
import dev.inaki.core.api.Session
import dev.inaki.core.events.ServerEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals

class ChatViewModelMergeTest {
    @get:Rule
    val main = MainDispatcherRule()

    private class Src : ChatSource {
        override val serverId = "srv"
        override val sessionId = "s1"
        val pages = ArrayDeque<CompletableDeferred<ApiResult<MessagePage>>>()
        val reads = mutableListOf<Long>()
        override val events = MutableSharedFlow<ServerEvent>(extraBufferCapacity = 16)
        override val reconnected = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
        override val queued = kotlinx.coroutines.flow.MutableStateFlow<List<dev.inaki.core.outbox.QueuedMessage>>(emptyList())
        override suspend fun queue(text: String, files: List<dev.inaki.core.api.Upload>, voice: dev.inaki.core.api.Upload?) = Unit
        override suspend fun retryQueued(id: Long) = Unit
        override suspend fun cancelQueued(id: Long) = Unit
        override suspend fun beginEdit(clientMessageId: String): dev.inaki.core.outbox.QueueEditor.Edit = error("unused")
        override suspend fun saveEdit(clientMessageId: String, text: String): Boolean = error("unused")
        override fun cancelEdit() = error("unused")
        override suspend fun session(): Session? = null
        override suspend fun lastSeq(): Long? = null
        val copy = FakeCopy()
        override val messages = copy.messages
        override suspend fun catchUp() = if (pages.isEmpty()) ApiResult.Ok(Unit) else copy.catchUp { pages.removeFirst().await() }
        override suspend fun olderPage(before: Long): ApiResult<MessagePage> = error("unused")
        override suspend fun keepOlder(before: Long, page: MessagePage) = copy.keepOlder(before, page)
        override suspend fun pageAround(messageId: Long): ApiResult<MessagePage> = error("unused")
        override suspend fun pageAfter(messageId: Long): ApiResult<MessagePage> = error("unused")
        val sentIds = mutableListOf<String>()
        override suspend fun send(text: String, files: List<dev.inaki.core.api.Upload>, voice: dev.inaki.core.api.Upload?, clientMessageId: String, wanted: () -> Boolean): ApiResult<SendResult> {
            sentIds += clientMessageId
            return ApiResult.Ok(SendResult(SendState.STARTED))
        }
        override suspend fun sendRewind(text: String, fromId: Long): ApiResult<SendResult> = ApiResult.Ok(SendResult(SendState.STARTED))
        override suspend fun dropFrom(fromId: Long) = Unit
        override suspend fun markRead(seq: Long): ApiResult<Int> { reads += seq; return ApiResult.Ok(0) }
        override suspend fun downloadTo(fileId: String, target: java.io.File): ApiResult<DownloadedFileInfo> = error("unused")
        override suspend fun cancel(): ApiResult<Boolean> = ApiResult.Ok(true)
        var deleteResult: ApiResult<Boolean> = ApiResult.Ok(true)
        override suspend fun delete(consolidate: Boolean?): ApiResult<Boolean> = deleteResult
        override suspend fun rename(title: String): Session? = null
        override suspend fun markUnread(): Boolean = false
        override suspend fun markOpened() = Unit
    }

    private fun Src.emit(event: ServerEvent): Boolean {
        copy.apply(event, "s1")
        return events.tryEmit(event)
    }

    private val src = Src()
    private fun msg(id: Long?, role: String, text: String) = Message(id, role, text, "2026-12-03T10:00:00+00:00", emptyList())
    private fun page(vararg newestFirst: Message) = CompletableDeferred<ApiResult<MessagePage>>(ApiResult.Ok(MessagePage(newestFirst.toList(), null)))

    /** chat-sync S1: a server restored from a backup has lower numbers; what it lost does not stay on screen. */
    @Test
    fun `what the refreshed copy no longer holds leaves the screen, and a live message stays`() {
        src.copy.holds(msg(1, "user", "a"), msg(8, "assistant", "perdido"))
        val pending = CompletableDeferred<ApiResult<MessagePage>>()
        src.pages += pending
        val vm = ChatViewModel("t", src)
        check(src.emit(ServerEvent.MessageCreated("s1", msg(9, "assistant", "en vivo"), 1)))
        vm.setDraft("a"); vm.send()

        pending.complete(ApiResult.Ok(MessagePage(listOf(msg(2, "assistant", "nuevo"), msg(1, "user", "a")), null)))

        assertEquals(listOf("a", "nuevo", "en vivo", "a"), vm.state.value.messages.map { it.text })
    }

    /** The same with the chat open: the server comes back with less than it had. */
    @Test
    fun `reconnecting drops what the copy no longer holds`() {
        src.pages += page(msg(8, "assistant", "perdido"), msg(1, "user", "a"))
        val vm = ChatViewModel("t", src)
        src.copy.holds(msg(1, "user", "a"), msg(8, "assistant", "perdido"))
        src.pages += page(msg(1, "user", "a"))

        check(src.reconnected.tryEmit(Unit))

        assertEquals(listOf("a"), vm.state.value.messages.map { it.text })
    }

    /** Offline history S3: the kept copy shows at once, while the server's page is on its way. */
    @Test
    fun `the kept copy shows while the page loads`() {
        src.copy.holds(msg(1, "user", "hola"), msg(2, "assistant", "qué tal"))
        val pending = CompletableDeferred<ApiResult<MessagePage>>()
        src.pages += pending
        val vm = ChatViewModel("t", src)

        assertEquals(listOf("hola", "qué tal"), vm.state.value.messages.map { it.text })
        assertEquals(true, vm.state.value.loading)

        pending.complete(ApiResult.Ok(MessagePage(listOf(msg(3, "user", "nuevo"), msg(2, "assistant", "qué tal")), 2)))

        // The older message continues the page: it stays.
        assertEquals(listOf("hola", "qué tal", "nuevo"), vm.state.value.messages.map { it.text })
        assertEquals(false, vm.state.value.loading)
    }

    /** S5: resync reloads; a message sent from here whose echo was missed must not appear twice. */
    @Test
    fun `a resync does not duplicate a sent message that the reloaded page already holds`() {
        src.pages += page()
        val vm = ChatViewModel("T", src)
        vm.setDraft("hola"); vm.send()
        src.pages += page(msg(5, "user", "hola"))

        check(src.emit(ServerEvent.Resync))

        assertEquals(listOf("hola"), vm.state.value.messages.map { it.text })
    }

    /** chat-sync S10: the same text twice in a row is two messages, whichever the server's copy brings first. */
    @Test
    fun `two identical texts in a row stay two messages`() {
        src.pages += page()
        val vm = ChatViewModel("T", src)
        vm.setDraft("sí"); vm.send()
        vm.setDraft("sí"); vm.send()
        val (first, second) = src.sentIds

        check(src.emit(ServerEvent.MessageCreated("s1", msg(6, "user", "sí").copy(clientMessageId = second), 1)))

        assertEquals(listOf(true, false), vm.state.value.messages.map { it.pending })
        src.pages += page(msg(6, "user", "sí").copy(clientMessageId = second), msg(5, "user", "sí").copy(clientMessageId = first))
        check(src.reconnected.tryEmit(Unit))
        assertEquals(listOf<Long?>(5, 6), vm.state.value.messages.map { it.id })
        assertEquals(listOf(false, false), vm.state.value.messages.map { it.pending })
    }

    /** chat-sync S10: an old message with the same text does not confirm the one on its way. */
    @Test
    fun `a message on its way survives a page with an older one of the same text`() {
        src.pages += page(msg(1, "user", "sí"))
        val vm = ChatViewModel("T", src)
        vm.setDraft("sí"); vm.send()

        src.pages += page(msg(1, "user", "sí"))
        check(src.reconnected.tryEmit(Unit))

        assertEquals(listOf("sí" to false, "sí" to true), vm.state.value.messages.map { it.text to it.pending })
    }

    /** S5: an event applied while the first page is in flight must survive the page landing. */
    @Test
    fun `a message created while the first page loads is not dropped by the page`() {
        val first = CompletableDeferred<ApiResult<MessagePage>>()
        src.pages += first
        val vm = ChatViewModel("T", src)
        check(src.emit(ServerEvent.MessageCreated("s1", msg(9, "assistant", "nuevo"), 3)))
        first.complete(ApiResult.Ok(MessagePage(listOf(msg(1, "user", "viejo")), null)))

        assertEquals(listOf("viejo", "nuevo"), vm.state.value.messages.map { it.text })
    }

    /** S5: the page already holds the user message (real id) and its echo (null id) arrives after: one bubble. */
    @Test
    fun `an echo with a null id after a page that has the message is not duplicated`() {
        src.pages += page(msg(5, "user", "hola"))
        val vm = ChatViewModel("T", src)

        check(src.emit(ServerEvent.MessageCreated("s1", msg(null, "user", "hola"), 10)))

        assertEquals(listOf("hola"), vm.state.value.messages.map { it.text })
    }

    /** S5: read is marked with the event's seq, also for events of other sessions it must not read. */
    @Test
    fun `an event of another session never marks this session read`() {
        src.pages += page()
        ChatViewModel("T", src)
        check(src.emit(ServerEvent.MessageCreated("other", msg(5, "assistant", "x"), 3)))
        assertEquals(emptyList(), src.reads)
    }

    /** S4: deleting a session another device already deleted closes the chat instead of failing. */
    @Test
    fun `deleting a session that is already gone closes the chat`() {
        src.pages += page()
        src.deleteResult = ApiResult.HttpError(404, "sesion_no_encontrada", "x")
        val vm = ChatViewModel("T", src)
        vm.askDelete()
        vm.confirmDelete(null)
        assertEquals(true, vm.state.value.deleted)
        assertEquals(null, vm.state.value.problem)
    }
}
