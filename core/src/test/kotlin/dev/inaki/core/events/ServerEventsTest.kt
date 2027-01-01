package dev.inaki.core.events

import dev.inaki.core.api.Message
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class ServerEventsTest {
    @Test
    fun `message created carries the durable seq and the message`() {
        val event = ServerEvents.parse(
            "message.created",
            """{"session_id":"s1","message":{"id":9,"role":"assistant","content":"hola","timestamp":"2026-12-02T10:00:00+00:00"}}""",
            "41",
        )

        val created = assertIs<ServerEvent.MessageCreated>(event)
        assertEquals(41L, created.seq)
        assertEquals("s1", created.sessionId)
        assertEquals("hola", created.message.content)
        assertEquals(9L, created.message.id)
    }

    @Test
    fun `session lifecycle events`() {
        val session = """{"session_id":"s2","agent_id":"inaki","tipo":"persistente","titulo":"Viaje",
            "creada":"2026-12-02T10:00:00+00:00","actualizada":"2026-12-02T10:00:00+00:00","no_leidos":1}"""

        assertEquals("s2", assertIs<ServerEvent.SessionCreated>(ServerEvents.parse("session.created", """{"session":$session}""", "1")).session.id)
        assertEquals("Viaje", assertIs<ServerEvent.SessionUpdated>(ServerEvents.parse("session.updated", """{"session":$session}""", "2")).session.title)
        assertEquals("s2", assertIs<ServerEvent.SessionDeleted>(ServerEvents.parse("session.deleted", """{"session_id":"s2"}""", "3")).sessionId)
        assertEquals(4, assertIs<ServerEvent.UnreadChanged>(ServerEvents.parse("unread.changed", """{"session_id":"s2","no_leidos":4}""", "4")).unread)
    }

    @Test
    fun `messages truncated carries the session and the first erased id`() {
        val event = assertIs<ServerEvent.MessagesTruncated>(
            ServerEvents.parse("messages.truncated", """{"session_id":"s1","desde_id":42}""", "9"),
        )

        assertEquals("s1", event.sessionId)
        assertEquals(42L, event.fromId)
        assertEquals(9L, event.seq)
    }

    @Test
    fun `turn outcome events`() {
        assertEquals("s1", assertIs<ServerEvent.TurnFinished>(ServerEvents.parse("turn.finished", """{"session_id":"s1"}""", "7")).sessionId)
        val failed = assertIs<ServerEvent.TurnFailed>(ServerEvents.parse("turn.failed", """{"session_id":"s1","error_clase":"cancelado"}""", "8"))
        assertEquals("cancelado", failed.errorClass)
        assertEquals(8L, failed.seq)
    }

    @Test
    fun `messages read by the agent, or taken back, are named by both ids`() {
        val data = """{"session_id":"s1","ids":[4,5],"client_message_ids":["c4"]}"""

        assertEquals(ServerEvent.MessagesTaken("s1", listOf(4, 5), listOf("c4"), 9), ServerEvents.parse("messages.taken", data, "9"))
        assertEquals(ServerEvent.MessagesWithdrawn("s1", listOf(4, 5), listOf("c4"), 10), ServerEvents.parse("messages.withdrawn", data, "10"))
    }

    @Test
    fun `a created message says whether the agent has still to read it`() {
        fun created(extra: String) = assertIs<ServerEvent.MessageCreated>(
            ServerEvents.parse("message.created", """{"session_id":"s1","message":{"id":4,"role":"user","content":"x"$extra}}""", "1"),
        ).message

        assertEquals(Message.QUEUED, created(""","entrega":"encolado"""").delivery)
        assertNull(created("").delivery)
    }

    @Test
    fun `transient turn events have no seq`() {
        val intermediate = assertIs<ServerEvent.TurnIntermediate>(
            ServerEvents.parse("turn.intermediate", """{"session_id":"s1","text":"buscando…"}""", null),
        )
        assertEquals("buscando…", intermediate.text)
        assertNull(intermediate.seq)
        assertIs<ServerEvent.TurnStarted>(ServerEvents.parse("turn.started", """{"session_id":"s1"}""", null))
        assertIs<ServerEvent.TurnThinking>(ServerEvents.parse("turn.thinking", """{"session_id":"s1"}""", null))
        assertIs<ServerEvent.InflightAck>(ServerEvents.parse("inflight.ack", """{"session_id":"s1"}""", null))
        assertEquals("process_photo", assertIs<ServerEvent.ToolStarted>(
            ServerEvents.parse("tool.started", """{"session_id":"s1","name":"process_photo"}""", null),
        ).name)
        val finished = assertIs<ServerEvent.ToolFinished>(
            ServerEvents.parse("tool.finished", """{"session_id":"s1","name":"process_photo","ok":false}""", null),
        )
        assertEquals(false, finished.ok)
    }

    @Test
    fun `a secret notice is transient and carries its text`() {
        val event = ServerEvents.parse("secret.notice", """{"session_id":"s1","text":"ABCD-EFGH"}""", null)

        assertEquals(ServerEvent.SecretNotice("s1", "ABCD-EFGH"), event)
        assertNull(event.seq)
    }

    @Test
    fun `control events`() {
        assertIs<ServerEvent.Resync>(ServerEvents.parse("resync", "{}", null))
        assertEquals(ServerEvent.FoldersChanged(8), ServerEvents.parse("folders.changed", "{}", "8"))
        assertIs<ServerEvent.ServerRestarting>(ServerEvents.parse("server.restarting", "{}", null))
    }

    @Test
    fun `unknown types and broken payloads are kept as unknown, never thrown`() {
        val unknown = assertIs<ServerEvent.Unknown>(ServerEvents.parse("session.archived", """{"session_id":"s1"}""", "12"))
        assertEquals("session.archived", unknown.type)
        assertEquals(12L, unknown.seq)
        assertIs<ServerEvent.Unknown>(ServerEvents.parse("turn.finished", "not json", "13"))
        assertIs<ServerEvent.Unknown>(ServerEvents.parse("unread.changed", """{"session_id":"s1"}""", "14"))
    }

    @Test
    fun `a non numeric id is not a seq`() {
        assertNull(ServerEvents.parse("turn.finished", """{"session_id":"s1"}""", "abc").seq)
    }

    @Test
    fun `device tool call carries who asked when another user requested it`() {
        val other = ServerEvents.parse(
            "device.tool_call",
            """{"call_id":"c","tool":"get_location","args":{},"requested_by":{"id":"marta","name":"Marta"}}""",
            null,
        )
        val own = ServerEvents.parse("device.tool_call", """{"call_id":"c","tool":"get_location","args":{}}""", null)

        assertEquals(
            dev.inaki.core.devicetools.Requester("marta", "Marta"),
            assertIs<ServerEvent.DeviceToolCallRequested>(other).call.requestedBy,
        )
        assertNull(assertIs<ServerEvent.DeviceToolCallRequested>(own).call.requestedBy)
    }

    @Test
    fun `device tool call is a transient event with the call, its agent and its expiry`() {
        val event = ServerEvents.parse(
            "device.tool_call",
            """{"call_id":"c_1","tool":"notify","args":{"title":"Hi","text":"there"},""" +
                """"agent":{"id":"dev","name":"Dev"},"expires_at":"2026-12-10T10:00:30Z"}""",
            null,
        )

        val requested = assertIs<ServerEvent.DeviceToolCallRequested>(event)
        assertIs<ServerEvent.Transient>(event)
        assertNull(requested.seq)
        assertEquals("c_1", requested.call.callId)
        assertEquals("notify", requested.call.tool)
        assertEquals("Hi", requested.call.args["title"]!!.jsonPrimitive.content)
        assertEquals(java.time.Instant.parse("2026-12-10T10:00:30Z"), requested.call.expiresAt)
        assertEquals(dev.inaki.core.devicetools.CallAgent("dev", "Dev"), requested.call.agent)
    }

    @Test
    fun `device tool call without an agent has none, and the old expira key is not read`() {
        val event = ServerEvents.parse(
            "device.tool_call",
            """{"call_id":"c","tool":"notify","args":{},"expira":"2026-12-10T10:00:30Z"}""",
            null,
        )

        val call = assertIs<ServerEvent.DeviceToolCallRequested>(event).call
        assertNull(call.agent)
        assertNull(call.expiresAt)
    }

    @Test
    fun `a cancelled device tool call is a transient event with its id`() {
        val event = ServerEvents.parse("device.tool_cancel", """{"call_id":"c_1"}""", null)

        assertEquals(ServerEvent.DeviceToolCallCancelled("c_1"), event)
        assertIs<ServerEvent.Transient>(event)
    }

    @Test
    fun `device tool call without a readable expiry has none`() {
        val missing = ServerEvents.parse("device.tool_call", """{"call_id":"c","tool":"get_location","args":{}}""", null)
        val garbage = ServerEvents.parse("device.tool_call", """{"call_id":"c","tool":"get_location","args":{},"expires_at":"soon"}""", null)
        val offset = ServerEvents.parse("device.tool_call", """{"call_id":"c","tool":"get_location","args":{},"expires_at":"2026-12-10T11:00:30+01:00"}""", null)

        assertNull(assertIs<ServerEvent.DeviceToolCallRequested>(missing).call.expiresAt)
        assertNull(assertIs<ServerEvent.DeviceToolCallRequested>(garbage).call.expiresAt)
        assertEquals(java.time.Instant.parse("2026-12-10T10:00:30Z"), assertIs<ServerEvent.DeviceToolCallRequested>(offset).call.expiresAt)
    }

    @Test
    fun `malformed device tool call is an unknown event like other malformed ones`() {
        val noId = ServerEvents.parse("device.tool_call", """{"tool":"notify","args":{}}""", null)
        val notJson = ServerEvents.parse("device.tool_call", "nope", null)

        assertEquals("device.tool_call", assertIs<ServerEvent.Unknown>(noId).type)
        assertIs<ServerEvent.Unknown>(notJson)
    }

    @Test
    fun `an existing transient event still parses after the device tool call was added`() {
        assertEquals("s1", assertIs<ServerEvent.TurnStarted>(ServerEvents.parse("turn.started", """{"session_id":"s1"}""", null)).sessionId)
    }
}
