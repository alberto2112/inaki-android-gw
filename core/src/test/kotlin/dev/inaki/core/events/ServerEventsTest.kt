package dev.inaki.core.events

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
    fun `turn outcome events`() {
        assertEquals("s1", assertIs<ServerEvent.TurnFinished>(ServerEvents.parse("turn.finished", """{"session_id":"s1"}""", "7")).sessionId)
        val failed = assertIs<ServerEvent.TurnFailed>(ServerEvents.parse("turn.failed", """{"session_id":"s1","error_clase":"cancelado"}""", "8"))
        assertEquals("cancelado", failed.errorClass)
        assertEquals(8L, failed.seq)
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
    fun `control events`() {
        assertIs<ServerEvent.Resync>(ServerEvents.parse("resync", "{}", null))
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
}
