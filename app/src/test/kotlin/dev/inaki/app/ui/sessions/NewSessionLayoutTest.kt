package dev.inaki.app.ui.sessions

import dev.inaki.app.data.view.SessionGrouping
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.core.api.Agent
import dev.inaki.core.api.User
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerPairing
import dev.inaki.core.servers.ServerStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** How the new session sheet lays its agents out under each way of grouping the sessions. */
class NewSessionLayoutTest {
    private fun server(id: String, alias: String, vararg agents: String) = ServerView(
        Server(id, alias, "https://$id", null, ServerPairing("d", User("m", "M", "usuario"))),
        agents.map { Agent(it, it.replaceFirstChar(Char::uppercase), null) },
        ServerStatus.ONLINE,
    )

    private val casa = server("s1", "Casa", "atlas", "nova")
    private val oficina = server("s2", "Oficina", "atlas")

    private fun NewSessionLayout.shape() = sections.map { section -> section.title to section.choices.map { it.key.serverId + "/" + it.key.agentId } }

    @Test
    fun `ungrouped, every agent is in one list that names its server`() {
        val layout = newSessionLayout(listOf(casa, oficina), SessionGrouping.NONE)

        assertEquals(listOf(null to listOf("s1/atlas", "s1/nova", "s2/atlas")), layout.shape())
        assertEquals(listOf<String?>("Casa", "Casa", "Oficina"), layout.sections.single().choices.map { it.serverAlias })
        assertNull(layout.featured)
    }

    @Test
    fun `with one server its name is never shown`() {
        for (grouping in SessionGrouping.entries) {
            val layout = newSessionLayout(listOf(casa), grouping)
            assertEquals(listOf(null to listOf("s1/atlas", "s1/nova")), layout.shape())
            assertEquals(setOf<String?>(null), layout.choices.map { it.serverAlias }.toSet())
        }
    }

    @Test
    fun `by server, one section per server in the order given`() {
        val layout = newSessionLayout(listOf(oficina, casa), SessionGrouping.SERVER)

        assertEquals(listOf("Oficina" to listOf("s2/atlas"), "Casa" to listOf("s1/atlas", "s1/nova")), layout.shape())
    }

    @Test
    fun `by agent, the tab's agent is set apart and the rest keep the saved order`() {
        val order = listOf(AgentKey("s2", "atlas"), AgentKey("s1", "nova"))
        val layout = newSessionLayout(listOf(casa, oficina), SessionGrouping.AGENT, order, AgentKey("s1", "nova"))

        assertEquals(AgentKey("s1", "nova"), layout.featured?.key)
        assertEquals(listOf(null to listOf("s2/atlas", "s1/atlas")), layout.shape())
    }

    @Test
    fun `an agent that cannot start a session is not set apart`() {
        assertNull(newSessionLayout(listOf(casa), SessionGrouping.AGENT, tabAgent = AgentKey("gone", "x")).featured)
        assertEquals(emptyList(), newSessionLayout(emptyList(), SessionGrouping.AGENT).choices)
    }
}
