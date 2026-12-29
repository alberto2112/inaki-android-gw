package dev.inaki.app.ui.sessions

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.inaki.app.data.view.SessionGrouping
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.core.api.Agent
import dev.inaki.core.api.User
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerPairing
import dev.inaki.core.servers.ServerStatus
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** The new session sheet: a tap on an agent starts the session, with nothing else to press. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NewSessionSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private val created = mutableListOf<Triple<String, String, Boolean>>()

    private fun server(id: String, alias: String, agents: List<String>) = ServerView(
        Server(id, alias, "https://$id", null, ServerPairing("d", User("m", "M", "usuario"))),
        agents.map { Agent(it.lowercase(), it, null) },
        ServerStatus.ONLINE,
    )

    private fun sheet(
        vararg targets: ServerView,
        grouping: SessionGrouping = SessionGrouping.NONE,
        tab: AgentKey? = null,
        ephemeral: Boolean = false,
        busy: Boolean = false,
        onServers: (() -> Unit)? = null,
    ) = compose.setContent {
        NewSessionSheet(
            layout = newSessionLayout(targets.toList(), grouping, tabAgent = tab),
            onCreate = { s, a, e -> created += Triple(s, a, e) },
            onDismiss = {},
            initiallyEphemeral = ephemeral,
            busy = busy,
            onServers = onServers,
        )
    }

    private fun tap(text: String) = compose.onNode(hasText(text) and hasClickAction()).performClick()

    @Test fun `one tap on an agent starts a persistent session with it`() {
        sheet(server("s1", "Casa", listOf("Atlas", "Nova")))
        tap("Nova")
        assertEquals(listOf(Triple("s1", "nova", false)), created.toList())
    }

    @Test fun `with the type switched the same tap starts an ephemeral`() {
        sheet(server("s1", "Casa", listOf("Atlas", "Nova")))
        tap("Ephemeral")
        tap("Atlas")
        assertEquals(listOf(Triple("s1", "atlas", true)), created.toList())
    }

    @Test @Config(sdk = [35], qualifiers = "w240dp-h800dp") fun `switching the type does not move the agents`() {
        sheet(server("s1", "Casa", listOf("Atlas", "Nova")))
        fun top() = compose.onNodeWithText("Nova").fetchSemanticsNode().positionInRoot.y
        val before = top()
        tap("Ephemeral")
        assertEquals(before, top())
    }

    @Test fun `it opens as ephemeral when asked`() {
        sheet(server("s1", "Casa", listOf("Atlas", "Nova")), ephemeral = true)
        compose.onNode(hasText("Ephemeral") and hasClickAction()).assertIsSelected()
        tap("Atlas")
        assertEquals(true, created.single().third)
    }

    @Test fun `many agents fit as a grid and each one starts its own session`() {
        sheet(server("s1", "Casa", listOf("Atlas", "Nova", "Sage")), server("s2", "Oficina", listOf("Faro", "Norte")), grouping = SessionGrouping.SERVER)
        compose.onNodeWithText("Oficina").assertIsDisplayed()
        tap("Norte")
        assertEquals(listOf(Triple("s2", "norte", false)), created.toList())
    }

    @Test fun `the agent of the tab on screen is always in sight`() {
        sheet(server("s1", "Casa", (1..40).map { "Agent$it" }), grouping = SessionGrouping.AGENT, tab = AgentKey("s1", "agent40"))
        compose.onNodeWithText("Agent40").assertIsDisplayed()
        tap("Agent40")
        assertEquals(listOf(Triple("s1", "agent40", false)), created.toList())
    }

    @Test fun `a single agent offers the two types directly`() {
        sheet(server("s1", "Casa", listOf("Atlas")))
        compose.onNodeWithText("New session with Atlas").assertIsDisplayed()
        tap("Ephemeral")
        tap("Persistent")
        assertEquals(listOf(true, false), created.map { it.third })
    }

    @Test fun `while a session is being created nothing starts another`() {
        sheet(server("s1", "Casa", listOf("Atlas", "Nova")), busy = true)
        compose.onNode(hasText("Nova") and hasClickAction()).assertIsNotEnabled()
    }

    @Test fun `without servers it leads to pairing one`() {
        var opened = 0
        sheet(onServers = { opened++ })
        tap("Servers")
        assertEquals(1, opened)
    }
}
