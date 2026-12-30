package dev.inaki.app.ui.agents

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.inaki.app.data.db.AgentAvatar
import dev.inaki.app.data.devicetools.AgentToolGrantStore
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.app.ui.servers.ServersScreen
import dev.inaki.app.ui.settings.DeviceToolPermissions
import dev.inaki.core.api.Agent
import dev.inaki.core.api.User
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.devicetools.AgentToolGrant
import dev.inaki.core.devicetools.DeviceTool
import dev.inaki.core.devicetools.DeviceToolSettings
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerPairing
import dev.inaki.core.servers.ServerStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import dev.inaki.core.devicetools.ListenedSession
import dev.inaki.core.devicetools.SmsSubscription
import java.time.Instant

/** The agent screen and the servers screen that leads to it (per-agent-device-tools S13, design L10). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AgentScreensTest {
    @get:Rule
    val compose = createComposeRule()

    @Before fun setMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After fun resetMain() = Dispatchers.resetMain()

    private class FakeGrants(initial: Map<AgentKey, AgentToolGrant> = emptyMap()) : AgentToolGrantStore {
        val state = MutableStateFlow(initial)
        override val grants: Flow<Map<AgentKey, AgentToolGrant>> = state
        override suspend fun update(key: AgentKey, transform: (AgentToolGrant) -> AgentToolGrant) {
            state.value = state.value + (key to transform(state.value[key] ?: AgentToolGrant()))
        }
        override suspend fun prune(serverId: String, keep: Set<String>) = Unit
    }

    private val key = AgentKey("s1", "dev")

    private fun screen(
        store: FakeGrants = FakeGrants(),
        outdated: Boolean = false,
        onOpenDeviceTools: () -> Unit = {},
        onExport: (() -> Unit)? = null,
        operator: Boolean = false,
        photo: java.io.File? = null,
        subscriptions: List<ListenedSession> = emptyList(),
        stopListening: suspend (SmsSubscription) -> Unit = {},
    ) {
        val vm = AgentViewModel(
            key,
            flowOf(AgentInfo("Dev", "Writes code", "Home")),
            store,
            flowOf(DeviceToolSettings()),
            flowOf<AgentAvatar?>(null),
            saveAvatar = {},
            outdated = flowOf(outdated),
            photo = flowOf(photo),
            operator = flowOf(operator),
            changePhoto = { null },
            permissions = DeviceToolPermissions(34),
            subscriptions = flowOf(subscriptions),
            stopListening = stopListening,
        )
        compose.setContent { AgentScreen(key, vm, onBack = {}, onOpenDeviceTools = onOpenDeviceTools, onExport = onExport) }
    }

    @Test fun `only an operator sees the export entry, and it opens the export screen`() {
        var opened = 0
        screen(onExport = { opened++ })
        compose.onNodeWithText("Export…").performScrollTo().performClick()
        assertEquals(1, opened)
    }

    @Test fun `without the export action there is no export entry`() {
        screen()
        compose.onNodeWithText("Export…").assertDoesNotExist()
    }

    @Test fun `the export screen sends the chosen copy and opens the Bandeja`() {
        val sent = mutableListOf<String>()
        var openedInbox: String? = null
        val vm = ExportViewModel("dev", flowOf(listOf(Agent("dev", "Dev"), Agent("ops", "Ops")))) {
            sent += it
            ExportOutcome.Sent("inbox-dev")
        }
        compose.setContent { ExportScreen("Dev", vm, onBack = {}, onSent = { openedInbox = it }) }

        compose.onNodeWithText("Ops").performClick()
        compose.onNodeWithText("Workspace").performScrollTo().performClick()
        compose.onNode(hasText("Export") and hasClickAction()).performScrollTo().performClick()

        compose.waitForIdle()
        assertEquals(listOf("/backup export agentes=dev,ops subagentes extensiones datos workspace"), sent)
        assertEquals("inbox-dev", openedInbox)
    }

    @Test fun `with no agent chosen the export button is disabled`() {
        val vm = ExportViewModel("dev", flowOf(listOf(Agent("dev", "Dev")))) { ExportOutcome.Sent("x") }
        compose.setContent { ExportScreen("Dev", vm, onBack = {}, onSent = {}) }

        compose.onNodeWithText("Dev").performClick()

        compose.onNode(hasText("Export") and hasClickAction()).performScrollTo().assertIsNotEnabled()
    }

    // --- the photo is the server's: only operators get its actions (agent-avatar S10) ---------------

    @Test fun `an operator sees the photo actions, and remove only when there is a photo`() {
        screen(operator = true)
        compose.onNodeWithContentDescription("Change avatar").performClick()
        compose.onNodeWithText("Choose a photo").assertExists()
        compose.onNodeWithText("Remove photo").assertDoesNotExist()
    }

    @Test fun `an operator with a server photo can replace and remove it`() {
        val photo = java.io.File.createTempFile("avatar", ".webp")
        screen(operator = true, photo = photo)
        compose.onNodeWithContentDescription("Change avatar").performClick()
        compose.onNodeWithText("Choose a photo").assertExists()
        compose.onNodeWithText("Remove photo").assertExists()
    }

    @Test fun `someone who is not an operator picks only the color, and has no way to touch the photo`() {
        screen(operator = false)
        compose.onNodeWithContentDescription("Change avatar").performClick()
        compose.onNodeWithText("Choose a photo").assertDoesNotExist()
        compose.onNodeWithText("Remove photo").assertDoesNotExist()
        compose.onNodeWithText("Color").assertExists()
    }

    @Test fun `someone who is not an operator sees a photo with nothing to edit`() {
        val photo = java.io.File.createTempFile("avatar", ".webp")
        screen(operator = false, photo = photo)
        compose.onNodeWithContentDescription("Change avatar").assertDoesNotExist()
    }

    @Test fun `the agent screen shows the agent, its server and every tool off`() {
        screen()
        compose.onNodeWithText("Writes code").assertExists()
        compose.onNodeWithText("On Home").assertExists()
        compose.onNodeWithText("Dev only sees and uses what you turn on.").assertExists()
        for (tool in listOf("get_location", "notify", "find_contact", "send_sms", "take_photo", "take_screenshot")) compose.onNodeWithText(tool).assertIsOff()
    }

    @Test fun `SMS flags are not clickable while send_sms is off and keep their values`() {
        val store = FakeGrants(mapOf(key to AgentToolGrant(smsSilent = true, smsContactsOnly = false)))
        screen(store)
        compose.onNodeWithText("Send without asking").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Contacts only").assertIsNotEnabled()
        compose.onNodeWithText("Send without asking").performClick()
        assertEquals(AgentToolGrant(smsSilent = true, smsContactsOnly = false), store.state.value[key])
    }

    @Test fun `SMS flags work once send_sms is on, for this agent`() {
        val store = FakeGrants(mapOf(key to AgentToolGrant(setOf(DeviceTool.SEND_SMS))))
        screen(store)
        compose.onNodeWithText("Send without asking").performScrollTo().assertIsEnabled().performClick()
        assertEquals(true, store.state.value[key]?.smsSilent)
    }

    @Test fun `the servers screen opens the tools journal, also with no server`() {
        var opened = 0
        compose.setContent {
            ServersScreen(servers = emptyList(), onBack = {}, onAdd = {}, onEdit = {}, onPair = {}, onOpenJournal = { opened++ })
        }
        compose.onNodeWithText("Journal").performClick()
        assertEquals(1, opened)
    }

    @Test fun `each capture has its own silent switch, usable once the capture is on`() {
        val store = FakeGrants(mapOf(key to AgentToolGrant(setOf(DeviceTool.TAKE_PHOTO))))
        screen(store)
        compose.onNodeWithText("Take screenshots without asking").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Take photos without asking").performScrollTo().assertIsEnabled().performClick()
        assertEquals(AgentToolGrant(setOf(DeviceTool.TAKE_PHOTO), photoSilent = true), store.state.value[key])
    }

    @Test fun `turning screenshots on says the accessibility service is still off`() {
        val store = FakeGrants()
        screen(store)
        compose.onNodeWithText("Open accessibility settings").assertDoesNotExist()
        compose.onNodeWithText("take_screenshot").performScrollTo().performClick()
        assertEquals(setOf(DeviceTool.TAKE_SCREENSHOT), store.state.value[key]?.tools)
        compose.onNodeWithText("Open accessibility settings").performScrollTo().assertExists()
    }

    @Test fun `sharing asks the risk notice naming the agent`() {
        screen()
        compose.onNodeWithText("Share with operators").performScrollTo().performClick()
        compose.onNodeWithText("Other operators of the server will be able to ask Dev", substring = true).assertExists()
    }

    @Test fun `an outdated server is said on the screen, and the footer opens the phone settings`() {
        var opened = 0
        screen(outdated = true, onOpenDeviceTools = { opened++ })
        compose.onNodeWithText("Home needs an update", substring = true).assertExists()
        compose.onNodeWithText("Open device tools settings").performScrollTo().performClick()
        assertEquals(1, opened)
    }

    // --- servers screen ---------------------------------------------------------------------

    private fun servers(grants: Map<AgentKey, AgentToolGrant>, outdated: Set<String> = emptySet(), onOpenAgent: (AgentKey) -> Unit = {}, onEdit: (String) -> Unit = {}) {
        val view = ServerView(
            Server("s1", "Home", "https://home", null, ServerPairing("d1", User("u1", "Ana", "owner"))),
            listOf(Agent("dev", "Dev"), Agent("ops", "Ops")),
            ServerStatus.ONLINE,
        )
        compose.setContent {
            ServersScreen(listOf(view), onBack = {}, onAdd = {}, onEdit = onEdit, onPair = {}, onOpenJournal = {}, onOpenAgent = onOpenAgent, grants = grants, outdated = outdated)
        }
    }

    @Test fun `each agent row says how many phone tools it has on and opens its screen`() {
        val opened = mutableListOf<AgentKey>()
        servers(mapOf(key to AgentToolGrant(setOf(DeviceTool.NOTIFY, DeviceTool.SEND_SMS))), onOpenAgent = { opened += it })
        compose.onNodeWithText("2 phone tools on").assertExists()
        compose.onNodeWithText("No phone tools").assertExists()
        compose.onNodeWithText("Ops").performClick()
        assertEquals(listOf(AgentKey("s1", "ops")), opened)
    }

    @Test fun `the pencil edits the server, and an outdated server says it needs an update`() {
        val edited = mutableListOf<String>()
        servers(emptyMap(), outdated = setOf("s1"), onEdit = { edited += it })
        compose.onNodeWithText("Needs an update for phone tools").assertExists()
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Edit server")).performClick()
        assertEquals(listOf("s1"), edited)
    }

    @Test fun `a number listened to says how long is left and can be cancelled`() {
        val until = Instant.now().plusSeconds(23 * 3600 + 1800)
        val sub = SmsSubscription(key.serverId, "s9", key.agentId, "Dev", "600", "Isabelle", "x", 24, until)
        var stopped: String? = null
        screen(subscriptions = listOf(ListenedSession(sub, active = true)), stopListening = { stopped = it.sessionId })
        compose.onNodeWithText("Isabelle").performScrollTo().assertExists()
        compose.onNodeWithText("· in 23 hours", substring = true).assertExists()
        compose.onNodeWithContentDescription("Stop listening to Isabelle").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals("s9", stopped)
    }
}
