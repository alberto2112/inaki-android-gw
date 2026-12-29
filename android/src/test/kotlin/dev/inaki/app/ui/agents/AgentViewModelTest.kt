package dev.inaki.app.ui.agents

import dev.inaki.app.data.db.AgentAvatar
import dev.inaki.app.data.devicetools.AgentToolGrantStore
import dev.inaki.app.ui.MainDispatcherRule
import dev.inaki.app.ui.settings.DeviceToolPermissions
import dev.inaki.app.ui.settings.DeviceToolSwitch
import dev.inaki.core.api.ApiResult
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.servers.ServerError
import dev.inaki.core.servers.ServerResult
import dev.inaki.core.devicetools.AgentToolGrant
import dev.inaki.core.devicetools.DeviceTool
import dev.inaki.core.devicetools.DeviceToolSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import dev.inaki.core.devicetools.ListenedSession
import dev.inaki.core.devicetools.SmsSubscription
import java.time.Instant

class AgentViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private class FakeGrants : AgentToolGrantStore {
        val state = MutableStateFlow<Map<AgentKey, AgentToolGrant>>(emptyMap())
        override val grants: Flow<Map<AgentKey, AgentToolGrant>> = state
        override suspend fun update(key: AgentKey, transform: (AgentToolGrant) -> AgentToolGrant) {
            state.value = state.value + (key to transform(state.value[key] ?: AgentToolGrant()))
        }
        override suspend fun prune(serverId: String, keep: Set<String>) = Unit
    }

    private val key = AgentKey("s1", "dev")
    private val ops = AgentKey("s1", "ops")
    private val store = FakeGrants()
    private val phone = MutableStateFlow(DeviceToolSettings())
    private val info = MutableStateFlow<AgentInfo?>(AgentInfo("Dev", "Writes code", "Home"))
    private val avatar = MutableStateFlow<AgentAvatar?>(null)
    private val saved = mutableListOf<AgentAvatar>()
    private val outdated = MutableStateFlow(false)
    private val operator = MutableStateFlow(true)
    private val photo = MutableStateFlow<java.io.File?>(null)
    private val sent = mutableListOf<ByteArray?>()
    private var answer: AvatarError? = null
    private val subscriptions = MutableStateFlow<List<ListenedSession>>(emptyList())
    private val stopped = mutableListOf<String>()
    private val vm by lazy {
        AgentViewModel(
            key, info, store, phone, avatar,
            saveAvatar = { saved += it; avatar.value = it },
            outdated = outdated,
            photo = photo,
            operator = operator,
            changePhoto = { sent += it; answer },
            permissions = DeviceToolPermissions(34),
            subscriptions = subscriptions,
            stopListening = { stopped += it.sessionId },
        )
    }
    private val notif = "android.permission.POST_NOTIFICATIONS"
    private val fine = "android.permission.ACCESS_FINE_LOCATION"
    private val bg = "android.permission.ACCESS_BACKGROUND_LOCATION"

    private val grant get() = store.state.value[key] ?: AgentToolGrant()

    @Test fun `every tool starts off and the screen shows what the server says`() {
        assertEquals(AgentToolGrant(), vm.state.value.grant)
        assertEquals(AgentInfo("Dev", "Writes code", "Home"), vm.state.value.info)
    }

    @Test fun `turning a tool on returns its permission steps and changes nothing yet`() {
        val steps = vm.toggle(DeviceToolSwitch.SEND_SMS, true)
        assertEquals(listOf(listOf("android.permission.SEND_SMS", "android.permission.READ_CONTACTS")), steps)
        assertFalse(grant.isEnabled(DeviceTool.SEND_SMS))
    }

    @Test fun `granted permissions turn the tool on for this agent only`() {
        vm.toggle(DeviceToolSwitch.NOTIFY, true)
        vm.resolved(DeviceToolSwitch.NOTIFY, setOf(notif))
        assertEquals(setOf(DeviceTool.NOTIFY), grant.tools)
        assertNull(store.state.value[ops])
        assertTrue(vm.state.value.grant.isEnabled(DeviceTool.NOTIFY))
    }

    @Test fun `refused permissions leave the tool off`() {
        vm.toggle(DeviceToolSwitch.NOTIFY, true)
        vm.resolved(DeviceToolSwitch.NOTIFY, emptySet())
        assertFalse(grant.isEnabled(DeviceTool.NOTIFY))
    }

    @Test fun `turning a tool off needs no permission and applies at once`() {
        store.state.value = mapOf(key to AgentToolGrant(setOf(DeviceTool.NOTIFY)))
        assertEquals(emptyList(), vm.toggle(DeviceToolSwitch.NOTIFY, false))
        assertFalse(grant.isEnabled(DeviceTool.NOTIFY))
    }

    @Test fun `turning off send_sms keeps the SMS flags of this agent`() {
        store.state.value = mapOf(key to AgentToolGrant(setOf(DeviceTool.SEND_SMS), smsSilent = true, smsContactsOnly = false))
        vm.toggle(DeviceToolSwitch.SEND_SMS, false)
        assertEquals(AgentToolGrant(smsSilent = true, smsContactsOnly = false), grant)
    }

    @Test fun `the SMS flags write this agent's own values`() {
        vm.setSmsSilent(true)
        vm.setSmsContactsOnly(false)
        assertEquals(AgentToolGrant(smsSilent = true, smsContactsOnly = false), grant)
        assertNull(store.state.value[ops])
    }

    @Test fun `find_contact has its own switch, independent of send_sms`() {
        store.state.value = mapOf(key to AgentToolGrant(setOf(DeviceTool.SEND_SMS)))
        vm.toggle(DeviceToolSwitch.FIND_CONTACT, true)
        vm.resolved(DeviceToolSwitch.FIND_CONTACT, setOf("android.permission.READ_CONTACTS"))
        assertEquals(setOf(DeviceTool.SEND_SMS, DeviceTool.FIND_CONTACT), grant.tools)
        vm.toggle(DeviceToolSwitch.FIND_CONTACT, false)
        assertEquals(setOf(DeviceTool.SEND_SMS), grant.tools)
    }

    @Test fun `location while background is on asks background location and notes a refusal`() {
        phone.value = DeviceToolSettings(background = true)
        assertEquals(listOf(listOf(fine, "android.permission.ACCESS_COARSE_LOCATION"), listOf(bg)), vm.toggle(DeviceToolSwitch.GET_LOCATION, true))
        vm.resolved(DeviceToolSwitch.GET_LOCATION, setOf(fine))
        assertTrue(grant.isEnabled(DeviceTool.GET_LOCATION))
        assertTrue(vm.locationNote.value)
    }

    @Test fun `background mode is not an agent switch`() {
        assertEquals(emptyList(), vm.toggle(DeviceToolSwitch.BACKGROUND, true))
        assertEquals(AgentToolGrant(), grant)
    }

    // --- sharing (operator-sharing S2, S3), now per agent ---------------------------------------

    @Test fun `turning sharing on shows the risk notice and changes nothing yet`() {
        vm.toggleSharing(true)
        assertTrue(vm.shareNotice.value)
        assertFalse(grant.sharedWithOperators)
    }

    @Test fun `cancelling the notice leaves sharing off`() {
        vm.toggleSharing(true)
        vm.dismissShareNotice()
        assertFalse(vm.shareNotice.value)
        assertFalse(grant.sharedWithOperators)
    }

    @Test fun `accepting the notice hides it and waits for the device lock`() {
        vm.toggleSharing(true)
        vm.acceptShareNotice()
        assertFalse(vm.shareNotice.value)
        assertFalse(grant.sharedWithOperators)
        vm.shareConfirmed()
        assertTrue(grant.sharedWithOperators)
        assertNull(store.state.value[ops])
    }

    @Test fun `the notice shows every time sharing is turned on`() {
        vm.toggleSharing(true)
        vm.acceptShareNotice()
        vm.shareConfirmed()
        vm.toggleSharing(false)
        vm.toggleSharing(true)
        assertTrue(vm.shareNotice.value)
    }

    @Test fun `turning sharing off needs no notice and applies at once`() {
        store.state.value = mapOf(key to AgentToolGrant(sharedWithOperators = true))
        vm.toggleSharing(false)
        assertFalse(vm.shareNotice.value)
        assertFalse(grant.sharedWithOperators)
    }

    // --- avatar and server state ----------------------------------------------------------------

    @Test fun `picking a color keeps only the local color, and the photo is the server's`() {
        vm.setAvatarColor(4)
        assertEquals(listOf(AgentAvatar(key, 4)), saved)
        val file = java.io.File("x-aaaaaaaaaaaa.webp")
        photo.value = file
        assertEquals(file, vm.state.value.photo)
    }

    @Test fun `an operator uploads the prepared bytes and the screen is not busy afterwards`() {
        val jpeg = byteArrayOf(1, 2, 3)
        vm.setAvatarPhoto(jpeg)
        assertEquals(listOf<ByteArray?>(jpeg), sent)
        assertNull(vm.avatarError.value)
        assertFalse(vm.avatarBusy.value)
    }

    @Test fun `removing the photo asks the server to remove it`() {
        vm.removeAvatarPhoto()
        assertEquals(listOf<ByteArray?>(null), sent)
    }

    @Test fun `someone who is not an operator cannot change the photo even if the call is made`() {
        operator.value = false
        assertFalse(vm.state.value.operator)
        vm.setAvatarPhoto(byteArrayOf(1))
        vm.removeAvatarPhoto()
        assertEquals(emptyList(), sent)
    }

    @Test fun `the screen state says whether the user is an operator`() {
        assertTrue(vm.state.value.operator)
        operator.value = false
        assertFalse(vm.state.value.operator)
    }

    @Test fun `an image that could not be prepared is reported and nothing is sent`() {
        vm.setAvatarPhoto(null)
        assertEquals(AvatarError.UNREADABLE, vm.avatarError.value)
        assertEquals(emptyList(), sent)
    }

    @Test fun `a failed change shows its error until dismissed or the next attempt`() {
        answer = AvatarError.TOO_LARGE
        vm.setAvatarPhoto(byteArrayOf(1))
        assertEquals(AvatarError.TOO_LARGE, vm.avatarError.value)
        vm.dismissAvatarError()
        assertNull(vm.avatarError.value)
        answer = AvatarError.NOT_OPERATOR
        vm.removeAvatarPhoto()
        answer = null
        vm.removeAvatarPhoto()
        assertNull(vm.avatarError.value)
    }

    @Test fun `the server's refusals map to their own error, anything else to a generic one`() {
        fun http(status: Int, error: String) =
            ServerResult.Err(ServerError.Api(ApiResult.HttpError(status, error, "")))
        assertEquals(AvatarError.NOT_OPERATOR, AvatarError.of(http(403, "solo_operadores")))
        assertEquals(AvatarError.INVALID_IMAGE, AvatarError.of(http(400, "imagen_invalida")))
        assertEquals(AvatarError.TOO_LARGE, AvatarError.of(http(413, "avatar_demasiado_grande")))
        assertEquals(AvatarError.FAILED, AvatarError.of(http(500, "interno")))
        assertEquals(AvatarError.FAILED, AvatarError.of(ServerResult.Err(ServerError.Api(ApiResult.NetworkError(java.io.IOException())))))
        assertEquals(AvatarError.FAILED, AvatarError.of(ServerResult.Err(ServerError.NotPaired)))
        assertNull(AvatarError.of(ServerResult.Ok(Unit)))
    }

    @Test fun `an outdated server and an agent no longer listed show on the screen`() {
        outdated.value = true
        info.value = null
        assertTrue(vm.state.value.outdated)
        assertNull(vm.state.value.info)
    }

    @Test fun `listening to SMS turns on once both permissions are given, and answers alone only when asked to`() {
        val asked = vm.toggle(DeviceToolSwitch.LISTEN_SMS, true).single()
        assertFalse(grant.isEnabled(DeviceTool.LISTEN_SMS))
        vm.resolved(DeviceToolSwitch.LISTEN_SMS, asked.toSet())
        assertTrue(grant.isEnabled(DeviceTool.LISTEN_SMS))
        assertFalse(grant.smsAutoReply)
        vm.setSmsAutoReply(true)
        assertTrue(grant.smsAutoReply)
    }

    @Test fun `the screen lists what this agent listens to now, and can end it`() {
        fun sub(session: String, agent: AgentKey) =
            SmsSubscription(agent.serverId, session, agent.agentId, "Dev", "600", null, "x", 24, Instant.MAX)
        subscriptions.value = listOf(
            ListenedSession(sub("a", key), active = true),
            ListenedSession(sub("b", key), active = false),
            ListenedSession(sub("c", ops), active = true),
        )
        assertEquals(listOf("a"), vm.listening.value.map { it.sessionId })
        vm.cancelListening(vm.listening.value.single())
        assertEquals(listOf("a"), stopped)
    }
}
