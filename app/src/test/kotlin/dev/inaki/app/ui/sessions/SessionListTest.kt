package dev.inaki.app.ui.sessions

import dev.inaki.app.ui.servers.ServerView
import dev.inaki.core.api.Agent
import dev.inaki.core.api.Session
import dev.inaki.core.api.User
import dev.inaki.core.ephemeral.Ephemeral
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
        assertEquals("gone", rows[1].agentName)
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

    private fun eph(server: String, id: String, agent: String = "inaki", title: String? = "E $id") =
        Ephemeral(server, id, agent, title, null, createdAt = 1, updatedAt = 2)

    /** S9: ephemerals are listed apart, after the persistent sessions; they follow the filter and the search. */
    @Test
    fun `ephemerals have their own section and follow the filter and the search`() {
        val sessions = listOf(cached("srv-1", "a"))
        val ephemerals = listOf(eph("srv-1", "e1", title = "Dudas sobre la analítica"), eph("srv-1", "e2", agent = "cocina", title = null), eph("srv-9", "gone"))

        val all = sessionSections(sessions, listOf(casa), SessionFilter.ALL, "", ephemerals)
        assertEquals(listOf("e1", "e2"), all.ephemeral.map { it.ephId })
        assertEquals("Cocina", all.ephemeral[1].agentName)
        assertEquals(listOf("a"), all.persistent.map { it.sessionId })

        val only = sessionSections(sessions, listOf(casa), SessionFilter.EPHEMERAL, "", ephemerals)
        assertEquals(emptyList(), only.persistent)
        assertEquals(listOf("e1", "e2"), only.ephemeral.map { it.ephId })

        assertEquals(emptyList(), sessionSections(sessions, listOf(casa), SessionFilter.PERSISTENT, "", ephemerals).ephemeral)
        assertEquals(listOf("e1"), sessionSections(sessions, listOf(casa), SessionFilter.ALL, "analít", ephemerals).ephemeral.map { it.ephId })
        assertEquals(listOf("e2"), sessionSections(sessions, listOf(casa), SessionFilter.ALL, "cocina", ephemerals).ephemeral.map { it.ephId })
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

    /** chat-list-cards S7: the last message as one line, said by its author. */
    @Test
    fun `previewLine names the author and flattens the text, a file stands for an empty one`() {
        val agent = dev.inaki.core.api.Message(1, "assistant", "**Hola**\n\nmundo", null)
        val mine = dev.inaki.core.api.Message(2, "user", "vale", null)
        val file = dev.inaki.core.api.Message(
            3, "assistant", "", null,
            attachments = listOf(dev.inaki.core.api.Attachment("f1", "foto.jpg", "image/jpeg", 10)),
        )

        assertEquals("Iñaki: Hola mundo", previewLine(agent, agentName = "Iñaki", you = "Tú"))
        assertEquals("Tú: vale", previewLine(mine, agentName = "Iñaki", you = "Tú"))
        assertEquals("Iñaki: foto.jpg", previewLine(file, agentName = "Iñaki", you = "Tú"))
    }

    /** chat-list-cards S5: one list by date, no groups, the inbox pinned first. */
    @Test
    fun `by date puts the inbox first, then sessions and ephemerals mixed newest first`() {
        fun at(id: String, kind: String, updated: String) =
            CachedSession("srv-1", Session(id, "inaki", kind, id, "2026-12-01T00:00:00+00:00", updated))
        val sessions = listOf(
            at("new", Session.KIND_PERSISTENT, "2026-12-10T10:00:00+00:00"),
            at("old", Session.KIND_PERSISTENT, "2026-12-08T10:00:00+00:00"),
            at("inbox", Session.KIND_INBOX, "2026-12-01T10:00:00+00:00"),
        )
        val midday = java.time.OffsetDateTime.parse("2026-12-09T10:00:00+00:00").toInstant().toEpochMilli()
        val ephemerals = listOf(Ephemeral("srv-1", "e1", "inaki", "eph", null, createdAt = 1, updatedAt = midday))

        val entries = sessionSections(sessions, listOf(casa), SessionFilter.ALL, "", ephemerals).byDate()

        assertEquals(
            listOf("inbox", "new", "e1", "old"),
            entries.map { entry ->
                when (entry) {
                    is ListEntry.Persistent -> entry.row.sessionId
                    is ListEntry.Temporary -> entry.row.ephId
                }
            },
        )
    }

    @Test
    fun `a server that needs the person outranks one that answers, an unreachable one does not`() {
        val revoked = pi.copy(status = ServerStatus.REVOKED)
        val keyChanged = pi.copy(status = ServerStatus.KEY_CHANGED)

        assertEquals(OverallStatus.ATTENTION, overallStatus(listOf(casa, revoked)))
        assertEquals(OverallStatus.ATTENTION, overallStatus(listOf(keyChanged, casa)))
        assertEquals(OverallStatus.CONNECTED, overallStatus(listOf(casa, pi.copy(status = ServerStatus.OFFLINE))))
    }

    /** Inside an agent's tab the agent goes without saying, unless nothing else is left. */
    @Test
    fun `the row detail drops the agent only when something else remains`() {
        assertEquals("Iñaki · Casa · Working", rowDetail("Iñaki", "Casa", "Working", showAgent = true))
        assertEquals("Casa · Working", rowDetail("Iñaki", "Casa", "Working", showAgent = false))
        assertEquals("Iñaki", rowDetail("Iñaki", null, null, showAgent = false))
    }
}
