package dev.inaki.app.ui.chat

import dev.inaki.core.api.Message
import dev.inaki.core.servers.KeptMessages
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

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
    private fun ChatContent.says(text: String) = saying(0, text)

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

    private fun ChatContent.runs() = shown().let { it.messages + it.turn?.items.orEmpty() }.flatMap { it.tools }.map { it.name to it.ok }

    /** The history holds only what a tool answered (a shell's own words): how it ended is known from the events. */
    @Test
    fun `a call that failed stays failed once the turn is stored`() {
        val rows = arrayOf(user(1, "a"), step(2, "shell", "web"), Message(3, "tool", "ls: /x: No such file", toolCallId = "2-shell"), Message(4, "tool", "Error rates fell", toolCallId = "2-web"), answer(5, "Listo"))
        val chat = ChatContent().withCopy(kept(rows[0])).started(0)
            .call("shell").called(0, "shell", false).call("web").called(0, "web", true)
            .withCopy(kept(*rows)).ended()
        val expected = listOf("shell" to false, "web" to true)

        assertEquals(expected, chat.runs())
        assertEquals(expected, chat.fromCopy().runs())
        assertEquals(expected, chat.fromCopy().fromCopy().runs())
    }

    @Test
    fun `a call already running when the chat opened shows how it ended`() {
        val rows = arrayOf(user(1, "a"), step(2, "shell"))
        val chat = ChatContent().started(0).withCopy(kept(*rows)).called(0, "shell", false)
            .withCopy(kept(*rows, result(3, "2-shell"), answer(4, "Listo"))).ended().fromCopy()

        assertEquals(listOf("shell" to false), chat.runs())
    }

    @Test
    fun `a group of calls keeps its key once the turn is stored`() {
        val rows = arrayOf(user(1, "a"), step(2, "web"), result(3, "2-web"), step(4, "maps", text = "Miro"), result(5, "4-maps"), answer(6, "Listo"))
        val live = ChatContent().withCopy(kept(rows[0])).started(0).call("web").says("Miro").call("maps").withCopy(kept(*rows)).ended()
        fun ChatContent.groups() = shown().messages.filter { it.role == ChatRole.TOOLS }.map { it.key }

        assertEquals(2, live.groups().size)
        assertEquals(live.groups(), live.fromCopy().groups())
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

    /**
     * Turns with everything that can overlap: catch-ups that answer with what the server held when
     * asked, after the events told by then, and connections that drop events. Whenever all has arrived,
     * each step the server stored shows once; once the turn ends, the chat shows what one opened
     * right then would.
     */
    @Test
    fun `whatever the order, each step ends up once`() {
        for (seed in 0 until 4000) Simulation(seed).run()
    }

    private inner class Simulation(private val seed: Int) {
        private val random = Random(seed)
        /** Calls told apart by name: then each one heard must show once at every moment, not only at the end. */
        private val distinct = seed % 2 == 0
        private val heardCalls = mutableListOf<String>()
        private val rows = mutableListOf(user(1, "a"), answer(2, "b"))
        private val events = ArrayDeque<(ChatContent) -> ChatContent>()
        private val answers = ArrayDeque<Triple<List<Message>, Boolean, Int>>()
        private var told = 0
        private var heard = 0
        private val log = mutableListOf<String>()
        private var chat = ChatContent()
        private var opened = false
        private var before = 0

        fun run() {
            if (random.nextInt(3) == 0) {
                // A turn cut before its answer.
                rows += user(id(), "Antes")
                rows += step(id(), if (distinct) "cut" else "t0")
                if (random.nextBoolean()) rows += result(id(), "${id() - 1}-${if (distinct) "cut" else "t0"}")
            }
            before = rows.size
            if (random.nextBoolean()) open()
            rows += user(id(), "Busca")
            tell("turn") { it.started(0) }
            repeat(random.nextInt(1, 6)) { turnStep(it) }
            if (!opened) open()
            arrive()
            // Up to date, the way each tool event asks for it.
            chat = chat.withCopy(KeptMessages(rows.toList())).settled()
            val calls = rows.flatMap { it.toolCalls.orEmpty() }.map { it["name"]!!.toString().trim('"') }
            assertEquals(where("calls"), calls.sorted(), chat.calls().sorted())
            assertEquals(where("texts"), rows.filter { it.role != "tool" && it.content.isNotEmpty() }.map { it.content }, chat.texts())

            rows += answer(id(), "Listo")
            tell("end") { it.ended() }
            arrive()
            chat = chat.withCopy(KeptMessages(rows.toList())).settled().fromCopy()
            assertEquals(where("end"), ChatContent().withCopy(KeptMessages(rows.toList())).lines(), chat.lines())
        }

        private fun turnStep(number: Int) {
            val text = if (random.nextBoolean()) "Paso ${random.nextInt(3)}-$number" else ""
            val names = List(random.nextInt(1, 4)) { if (distinct) "t$number.$it" else "t${random.nextInt(2)}" }
            val row = Message(
                id(), "assistant", text,
                toolCalls = names.mapIndexed { i, name -> buildJsonObject { put("id", JsonPrimitive("$number-$i")); put("name", JsonPrimitive(name)) } },
            )
            rows += row
            if (text.isNotEmpty()) tell("says $text") { it.saying(0, text) }
            meanwhile()
            for ((i, name) in names.withIndex()) {
                tell("start $name") { heardCalls += name; it.calling(0, name) }
                meanwhile()
                rows += result(id(), "$number-$i")
                tell("finish $name") { it.called(0, name, true) }
                meanwhile()
            }
        }

        private fun id() = rows.last().id!! + 1

        private fun open() {
            opened = true
            log += "open"
            dropEvents()
            chat = ChatContent().let { if (rows.size > before) it.started(0) else it }.withCopy(KeptMessages(rows.take(random.nextInt(0, rows.size + 1))))
            answers.clear()
            ask(whole = true)
        }

        private fun tell(name: String, event: (ChatContent) -> ChatContent) {
            if (!opened) return
            told++
            events += { log += name; event(it) }
        }

        private fun hear() {
            val event = events.removeFirstOrNull() ?: return
            heard++
            chat = event(chat).settled()
            checkNow()
        }

        private fun dropEvents() {
            events.clear()
            heard = told
        }

        private fun ask(whole: Boolean) {
            answers += Triple(rows.toList(), whole, told)
        }

        /** Some of what is on its way arrives, a catch-up is asked for, or the connection drops. */
        private fun meanwhile() {
            repeat(random.nextInt(4)) {
                when (random.nextInt(8)) {
                    0, 1, 2 -> hear()
                    3, 4 -> answer()
                    5 -> if (opened) ask(whole = false)
                    6 -> if (opened && random.nextInt(3) == 0) {
                        // Reconnected: the steps told meanwhile are not told again.
                        log += "reconnect"
                        dropEvents()
                        ask(whole = true)
                    }
                    else -> if (!opened) open()
                }
            }
        }

        private fun answer() {
            val (held, whole, before) = answers.removeFirstOrNull() ?: return
            while (heard < before) hear()
            log += "answer to ${held.last().id}${if (whole) " whole" else ""}"
            chat = chat.withCopy(KeptMessages(held)).settled().let { if (whole) it.fromCopy() else it }
            checkNow()
        }

        private fun checkNow() {
            // The list crashes on a repeated key.
            val keys = chat.bubbles().map { it.key }
            assertEquals(where("keys"), keys.distinct(), keys)
            if (!distinct) return
            val calls = chat.calls()
            assertEquals(where("repeated"), calls.distinct(), calls)
            assertEquals(where("missing"), emptyList<String>(), heardCalls - calls.toSet())
        }

        private fun arrive() {
            while (events.isNotEmpty() || answers.isNotEmpty()) {
                if (random.nextBoolean()) hear() else answer()
            }
        }

        private fun where(what: String) = "seed $seed, $what, after $log"
    }

    private fun ChatContent.bubbles() = shown().let { it.messages + it.turn?.items.orEmpty() }
    private fun ChatContent.calls() = bubbles().flatMap { it.tools }.map { it.name }
    private fun ChatContent.texts() = bubbles().filter { it.role != ChatRole.TOOLS }.map { it.text }
}
