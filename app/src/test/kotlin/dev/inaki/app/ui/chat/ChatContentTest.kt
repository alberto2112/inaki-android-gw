package dev.inaki.app.ui.chat

import dev.inaki.core.api.Message
import dev.inaki.core.servers.KeptMessages
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the chat shows out of the device copy, the live steps and what was sent from here (chat-sync S12, S13). */
class ChatContentTest {
    private fun user(id: Long, text: String, client: String? = null) = Message(id, "user", text, clientMessageId = client)
    private fun answer(id: Long, text: String) = Message(id, "assistant", text)
    private fun step(id: Long, vararg names: String, text: String = "") = Message(
        id, "assistant", text,
        toolCalls = names.map { name -> buildJsonObject { put("id", JsonPrimitive("$id-$name")); put("name", JsonPrimitive(name)) } },
    )
    private fun result(id: Long, call: String) = Message(id, "tool", "ok", toolCallId = call)
    private fun kept(vararg rows: Message) = KeptMessages(rows.toList())
    private fun sent(key: String, text: String, client: String? = null) =
        ChatBubble(key, ChatRole.USER, text, pending = true, clientMessageId = client)

    /** Everything on screen, top to bottom: texts, and the names of the calls. */
    private fun ChatContent.lines() = shown().let { it.messages + it.turn?.items.orEmpty() }
        .map { bubble -> if (bubble.role == ChatRole.TOOLS) bubble.tools.joinToString("+") { it.name } else bubble.text }

    private fun ChatContent.call(name: String) = calling(0, name)
    private fun ChatContent.says(text: String) = doing(0) { it.withIntermediate(text) }

    @Test
    fun `a turn shows the same while it runs and once it is stored`() {
        val before = arrayOf(user(1, "a"), answer(2, "b"))
        var chat = ChatContent().withCopy(kept(*before)).sent(sent("local-0", "Busca", "k")).settled()
        val turn = listOf(user(3, "Busca", "k"), step(4, "web", text = "Miro"), result(5, "4-web"), step(6, "maps"), result(7, "6-maps"), answer(8, "Listo"))

        chat = chat.withCopy(kept(*before, turn[0])).settled().started(0).says("Miro").call("web").call("maps")
        val running = chat.lines()
        // The copy fills in while it runs: nothing shows twice.
        for (rows in 1..turn.size - 1) assertEquals(running, chat.withCopy(kept(*before, *turn.take(rows).toTypedArray())).settled().lines())

        chat = chat.withCopy(kept(*before, *turn.toTypedArray())).settled().ended()
        assertEquals(listOf("a", "b", "Busca", "Miro", "web+maps", "Listo"), chat.lines())
        assertEquals(chat.lines(), chat.fromCopy().lines())
        assertEquals("local-0", chat.fromCopy().shown().messages[2].key)
    }

    @Test
    fun `a message from elsewhere goes between the steps before and after it`() {
        val chat = ChatContent().withCopy(kept(user(1, "a"))).started(0).call("web")
            .withCopy(kept(user(1, "a"), step(2, "web"), user(3, "desde la web")))
            .call("maps")

        assertEquals(listOf("a", "web", "desde la web", "maps"), chat.lines())
    }

    /** The message arrives in the copy with its first steps, after their events. */
    @Test
    fun `steps stay below the message that asked for them when it comes late`() {
        val chat = ChatContent().withCopy(kept(user(1, "a"), answer(2, "b"))).started(0).says("Miro").call("web")
            .withCopy(kept(user(1, "a"), answer(2, "b"), user(3, "Busca"), step(4, "web", text = "Miro")))

        assertEquals(listOf("a", "b", "Busca", "Miro", "web"), chat.lines())
    }

    @Test
    fun `two equal messages in a row stay two`() {
        var chat = ChatContent().withCopy(kept(user(1, "ok"))).sent(sent("local-0", "ok", "k0")).sent(sent("local-1", "ok", "k1")).settled()
        assertEquals(3, chat.lines().size)

        chat = chat.withCopy(kept(user(1, "ok"), user(2, "ok", "k0"))).settled()
        assertEquals(listOf(false, false, true), chat.shown().messages.map { it.pending })

        // An older server gives no client id: the text tells, once per message.
        chat = chat.withCopy(kept(user(1, "ok"), user(2, "ok", "k0"), user(3, "ok"))).settled()
        assertEquals(listOf("m1", "local-0", "local-1"), chat.shown().messages.map { it.key })
    }

    @Test
    fun `a message that was stored and then erased does not come back as sent`() {
        val chat = ChatContent().withCopy(kept(user(1, "a"))).sent(sent("local-0", "b", "k")).settled()
            .withCopy(kept(user(1, "a"), user(2, "b", "k"))).settled()
            .withCopy(kept(user(1, "a"))).settled()

        assertEquals(listOf("a"), chat.lines())
    }

    @Test
    fun `a rewind takes the steps after it and leaves what is on its way`() {
        val chat = ChatContent().withCopy(kept(user(1, "a"), answer(2, "b"), user(3, "c"))).started(0).call("web").ended()
            .sent(sent("local-0", "nuevo", "k"), place = 2).settled()
            .truncated(3)

        assertEquals(listOf("a", "b", "nuevo"), chat.lines())
    }

    @Test
    fun `a message is lost only when the copy reaches back to it`() {
        val chat = ChatContent().withCopy(KeptMessages(listOf(user(10, "a"), answer(12, "b")), hasOlder = true))

        assertTrue(chat.lost(11))
        assertTrue(chat.lost(13))
        assertFalse(chat.lost(10))
        assertFalse(chat.lost(3))
    }
}
