package dev.inaki.app.ui.chat

import dev.inaki.core.api.Message
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolDetailTest {

    private fun call(id: String, name: String, arguments: String? = null): JsonObject = buildJsonObject {
        put("id", JsonPrimitive(id))
        put(
            "function",
            buildJsonObject {
                put("name", JsonPrimitive(name))
                arguments?.let { put("arguments", JsonPrimitive(it)) }
            },
        )
    }

    private fun trail(vararg messages: Message) = messages.toList().toTrail { null }

    @Test
    fun `a call from the history carries its arguments and its result`() {
        val tools = trail(
            Message(1, "assistant", "", toolCalls = listOf(call("c1", "web_search", """{"query":"casa Bilbao","max_results":5,"filters":{"region":"ES"}}"""))),
            Message(2, "tool_result", "[{\"title\":\"Casas\"}]", toolCallId = "c1"),
        ).single().tools

        val run = tools.single()
        assertEquals(
            listOf(ToolArg("query", "\"casa Bilbao\""), ToolArg("max_results", "5"), ToolArg("filters", """{"region":"ES"}""")),
            run.args,
        )
        assertEquals("[{\"title\":\"Casas\"}]", run.output)
        assertTrue(run.hasDetail)
    }

    @Test
    fun `the result the server stores with the tool role goes with its call and marks a failure`() {
        val run = trail(
            Message(1, "assistant", "", toolCalls = listOf(call("c1", "tts", """{"text":"hola"}"""))),
            Message(2, "tool", "Error: timeout", toolCallId = "c1"),
        ).single().tools.single()

        assertEquals("Error: timeout", run.output)
        assertEquals(false, run.ok)
    }

    @Test
    fun `a result that says it failed marks the call`() {
        fun ok(output: String) = trail(
            Message(1, "assistant", "", toolCalls = listOf(call("c1", "t"))),
            Message(2, "tool", output, toolCallId = "c1"),
        ).single().tools.single().ok

        for (failed in listOf("""{"success": false, "error": "x"}""", """{"path":"a","success":false}""", """{"ok": false}""", "NOT EXECUTED — the user cancelled")) {
            assertEquals(failed, false, ok(failed))
        }
        for (fine in listOf("""{"success": true}""", """{"content":"{\\"success\\": false}"}""", "listo")) assertEquals(fine, true, ok(fine))
    }

    @Test
    fun `what the server says of the result counts over how it reads`() {
        val runs = trail(
            Message(1, "assistant", "", toolCalls = listOf(call("c1", "shell"), call("c2", "news"))),
            Message(2, "tool", "ls: no such file", toolCallId = "c1", toolOk = false),
            Message(3, "tool", "Error rates fell", toolCallId = "c2", toolOk = true),
        ).single().tools

        assertEquals(listOf(false, true), runs.map { it.ok })
    }

    /** Some models number the calls from the start in every message. */
    @Test
    fun `calls with the same id in other messages keep their own result`() {
        val runs = trail(
            Message(1, "assistant", "", toolCalls = listOf(call("call_0", "a"))),
            Message(2, "tool", "one", toolCallId = "call_0", toolOk = false),
            Message(3, "assistant", "", toolCalls = listOf(call("call_0", "b"))),
            Message(4, "tool", "two", toolCallId = "call_0", toolOk = true),
        ).single().tools

        assertEquals(listOf("one" to false, "two" to true), runs.map { it.output to it.ok })
    }

    @Test
    fun `arguments that are not a json object are kept whole`() {
        val run = trail(Message(1, "assistant", "", toolCalls = listOf(call("c1", "shell", "no-es-json")))).single().tools.single()

        assertEquals(listOf(ToolArg("", "no-es-json")), run.args)
        assertNull(run.output)
    }

    @Test
    fun `a call without arguments has no arguments and a live call has no detail`() {
        val run = trail(Message(1, "assistant", "", toolCalls = listOf(call("c1", "memory")))).single().tools.single()

        assertNull(run.args)
        assertFalse(run.hasDetail)
        assertFalse(ToolRun("maps", null).hasDetail)
    }

    @Test
    fun `the call line reads like a call`() {
        assertEquals("web_search(query=\"x\", n=5)", ToolRun("web_search", true, listOf(ToolArg("query", "\"x\""), ToolArg("n", "5"))).callLine())
        assertEquals("shell(raw)", ToolRun("shell", true, listOf(ToolArg("", "raw"))).callLine())
        assertEquals("memory()", ToolRun("memory", true).callLine())
    }

    @Test
    fun `a long output is cut and says how much was left out`() {
        assertEquals(TruncatedText("short", 0), "short".truncatedTo(10))
        assertEquals(TruncatedText("abcde", 3), "abcdefgh".truncatedTo(5))
    }
}
