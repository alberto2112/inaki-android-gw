package dev.inaki.app.ui.servers

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.inaki.core.api.User
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerPairing
import dev.inaki.core.servers.ServerStatus
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h800dp")
class ServersScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val checked = mutableListOf<String>()
    private var added = 0

    private fun screen(version: String? = null, status: ServerStatus = ServerStatus.ONLINE) = compose.setContent {
        val server = Server("s1", "Casa", "https://a.example", 8443, ServerPairing("d", User("m", "Marta", "operador")))
        ServersScreen(
            servers = listOf(ServerView(server, emptyList(), status, version)),
            onBack = {}, onAdd = { added++ }, onEdit = {}, onPair = {}, onOpenJournal = {},
            onCheck = { checked += it },
        )
    }

    @Test fun `tapping the connection state icon tests the connection`() {
        screen()
        compose.onNodeWithContentDescription("Connected").performClick()
        compose.runOnIdle { assertEquals(listOf("s1"), checked) }
    }

    @Test fun `the card lists the whole address, the version and who it is paired as`() {
        screen(version = "3.2.2")
        listOf("Address", "https://a.example:8443", "Version", "3.2.2", "Paired as", "Marta · operador")
            .forEach { compose.onNodeWithText(it).assertExists() }
    }

    @Test fun `a server that announces no version shows a dash`() {
        screen(version = null)
        compose.onNodeWithText("—").assertExists()
    }

    @Test fun `the devices open from the card, on a server that lists them`() {
        val opened = mutableListOf<String>()
        val casa = Server("s1", "Casa", "https://a.example", null, ServerPairing("d", User("m", "Marta", "operador")))
        val old = Server("s2", "Vieja", "https://b.example", null, ServerPairing("d", User("m", "Marta", "operador")))
        compose.setContent {
            ServersScreen(
                servers = listOf(ServerView(casa, emptyList(), ServerStatus.ONLINE, listsDevices = true), ServerView(old, emptyList(), ServerStatus.ONLINE)),
                onBack = {}, onAdd = {}, onEdit = {}, onPair = {}, onOpenJournal = {}, onOpenDevices = { opened += it },
            )
        }
        compose.onNodeWithText("Your devices").performClick()
        compose.runOnIdle { assertEquals(listOf("s1"), opened) }
    }

    @Test fun `an offline server says so on its icon button`() {
        screen(status = ServerStatus.OFFLINE)
        compose.onNodeWithContentDescription("Offline").assertExists()
    }

    @Test fun `the add button follows the last server`() {
        screen()
        compose.onNodeWithText("Add server").performClick()
        compose.runOnIdle { assertEquals(1, added) }
    }
}
