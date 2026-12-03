package dev.inaki.app.ui.sessions

import dev.inaki.app.ui.servers.ServerView
import dev.inaki.core.api.Agent
import dev.inaki.core.api.Session
import dev.inaki.core.api.User
import dev.inaki.core.servers.CachedSession
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerPairing
import dev.inaki.core.servers.ServerStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SessionListTest {
    private val pairing = ServerPairing("d", User("marta", "Marta", "usuario"))
    private val casa = ServerView(
        Server("srv-1", "Casa", "https://a", null, pairing),
        listOf(Agent("inaki", "Iñaki", null), Agent("cocina", "Cocina", null)),
        ServerStatus.ONLINE,
    )
    private val pi = ServerView(Server("srv-2", "Pi", "https://b", null, pairing), listOf(Agent("inaki", "Pi Iñaki", null)), ServerStatus.OFFLINE)

    private fun cached(server: String, id: String, agent: String = "inaki", kind: String = Session.KIND_PERSISTENT, title: String? = "T $id", unread: Int = 0) =
        CachedSession(server, Session(id, agent, kind, title, "2026-12-01T00:00:00+00:00", "2026-12-02T00:00:00+00:00", unread))

    @Test
    fun `inbox sessions go apart from persistent ones and keep the store order`() {
        val sections = sessionSections(
            listOf(cached("srv-1", "b"), cached("srv-1", "in", kind = Session.KIND_INBOX, unread = 2), cached("srv-1", "a")),
            listOf(casa),
            SessionFilter.ALL,
            query = "",
        )

        assertEquals(listOf("in"), sections.inbox.map { it.sessionId })
        assertEquals(2, sections.inbox.single().unread)
        assertEquals(listOf("b", "a"), sections.persistent.map { it.sessionId })
    }

    @Test
    fun `rows carry the agent's name and initial, and a session of an unknown agent keeps its id`() {
        val rows = sessionSections(listOf(cached("srv-1", "a", agent = "cocina"), cached("srv-1", "b", agent = "gone")), listOf(casa), SessionFilter.ALL, "").persistent

        assertEquals("Cocina", rows[0].agentName)
        assertEquals('C', rows[0].agentInitial)
        assertEquals("gone", rows[1].agentName)
        assertEquals('G', rows[1].agentInitial)
    }

    @Test
    fun `the server alias shows only when there is more than one server`() {
        val one = sessionSections(listOf(cached("srv-1", "a")), listOf(casa), SessionFilter.ALL, "")
        val two = sessionSections(listOf(cached("srv-1", "a"), cached("srv-2", "a")), listOf(casa, pi), SessionFilter.ALL, "")

        assertNull(one.persistent.single().serverAlias)
        assertEquals(listOf("Casa", "Pi"), two.persistent.map { it.serverAlias })
        assertEquals("Pi Iñaki", two.persistent[1].agentName)
    }

    @Test
    fun `sessions of a server that is no longer loaded are dropped`() {
        val sections = sessionSections(listOf(cached("srv-9", "a"), cached("srv-1", "b")), listOf(casa), SessionFilter.ALL, "")

        assertEquals(listOf("b"), sections.persistent.map { it.sessionId })
    }

    @Test
    fun `the query matches title or agent name, ignoring case`() {
        val all = listOf(cached("srv-1", "a", title = "Compras del súper"), cached("srv-1", "b", agent = "cocina", title = "Otra"), cached("srv-1", "c", title = null))

        assertEquals(listOf("a"), sessionSections(all, listOf(casa), SessionFilter.ALL, "  SÚPER ").persistent.map { it.sessionId })
        assertEquals(listOf("b"), sessionSections(all, listOf(casa), SessionFilter.ALL, "coc").persistent.map { it.sessionId })
    }

    @Test
    fun `the ephemeral filter hides inbox and persistent sessions, the persistent one hides the inbox`() {
        val all = listOf(cached("srv-1", "in", kind = Session.KIND_INBOX), cached("srv-1", "a"))

        val ephemeral = sessionSections(all, listOf(casa), SessionFilter.EPHEMERAL, "")
        val persistent = sessionSections(all, listOf(casa), SessionFilter.PERSISTENT, "")

        assertEquals(emptyList(), ephemeral.inbox + ephemeral.persistent)
        assertEquals(emptyList(), persistent.inbox)
        assertEquals(listOf("a"), persistent.persistent.map { it.sessionId })
    }

    @Test
    fun `the overall status is connected when any server answers and none needs the person`() {
        val unpaired = ServerView(Server("srv-3", "Nuevo", "https://c", null, null), emptyList(), ServerStatus.UNPAIRED)
        val keyChanged = pi.copy(status = ServerStatus.KEY_CHANGED)

        assertEquals(OverallStatus.CONNECTED, overallStatus(listOf(pi, casa)))
        assertEquals(OverallStatus.OFFLINE, overallStatus(listOf(pi, unpaired)))
        assertEquals(OverallStatus.ATTENTION, overallStatus(listOf(keyChanged, pi)))
        assertEquals(OverallStatus.UNPAIRED, overallStatus(listOf(unpaired)))
        assertEquals(OverallStatus.UNPAIRED, overallStatus(emptyList()))
        assertEquals(OverallStatus.CHECKING, overallStatus(listOf(pi.copy(status = null))))
    }

    @Test
    fun `a server that needs the person outranks one that answers, an unreachable one does not`() {
        val revoked = pi.copy(status = ServerStatus.REVOKED)
        val keyChanged = pi.copy(status = ServerStatus.KEY_CHANGED)

        assertEquals(OverallStatus.ATTENTION, overallStatus(listOf(casa, revoked)))
        assertEquals(OverallStatus.ATTENTION, overallStatus(listOf(keyChanged, casa)))
        assertEquals(OverallStatus.CONNECTED, overallStatus(listOf(casa, pi.copy(status = ServerStatus.OFFLINE))))
    }
}
