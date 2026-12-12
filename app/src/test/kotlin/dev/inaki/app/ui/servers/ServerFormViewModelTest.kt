package dev.inaki.app.ui.servers

import dev.inaki.app.data.db.ServerAvatar
import dev.inaki.app.ui.MainDispatcherRule
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.User
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerError
import dev.inaki.core.servers.ServerPairing
import dev.inaki.core.servers.ServerResult
import dev.inaki.core.servers.ServerStatus
import dev.inaki.core.tls.Fingerprint
import org.junit.Rule
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServerFormViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val key = Fingerprint.fromPin("q".repeat(42) + "A")!!
    private val pairing = ServerPairing("dev", User("marta", "Marta", "usuario"))

    private class FakeActions : ServerActions {
        val servers = mutableMapOf<String, Server>()
        val pairCalls = mutableListOf<Triple<String, String, Fingerprint?>>()
        var pairAnswers = ArrayDeque<ServerResult<Server>>()
        var removed = mutableListOf<String>()
        var checkAnswer = ServerStatus.ONLINE
        val avatars = mutableMapOf<String, ServerAvatar>()
        val avatarWrites = mutableListOf<ServerAvatar>()

        override suspend fun get(id: String) = servers[id]
        override suspend fun add(alias: String, url: String, port: Int?): ServerResult<Server> {
            if (alias.isBlank()) return ServerResult.Err(ServerError.BlankAlias)
            if (!url.startsWith("https://")) return ServerResult.Err(ServerError.InvalidAddress)
            return ServerResult.Ok(Server("new-1", alias, url, port, null).also { servers[it.id] = it })
        }
        override suspend fun edit(id: String, alias: String, url: String, port: Int?): ServerResult<Server> {
            val current = servers[id] ?: return ServerResult.Err(ServerError.NotFound)
            return ServerResult.Ok(current.copy(alias = alias, url = url, port = port).also { servers[id] = it })
        }
        override suspend fun pair(id: String, code: String, confirmed: Fingerprint?): ServerResult<Server> {
            pairCalls += Triple(id, code, confirmed)
            return pairAnswers.removeFirst()
        }
        override suspend fun remove(id: String) {
            removed += id
            servers.remove(id)
        }
        override suspend fun check(id: String) = checkAnswer
        override suspend fun avatar(id: String) = avatars[id]
        override suspend fun setAvatar(avatar: ServerAvatar) {
            avatarWrites += avatar
            avatars[avatar.serverId] = avatar
        }
    }

    private val actions = FakeActions()

    private fun paired(id: String = "new-1") = ServerResult.Ok(Server(id, "Casa", "https://casa", null, pairing))

    @Test
    fun `adding a server with a code pairs it and finishes`() {
        actions.pairAnswers += paired()
        val vm = ServerFormViewModel(null, actions)

        vm.update { it.copy(alias = "Casa", url = "https://casa", code = "ABCD-EFGH") }
        vm.save()

        assertEquals(listOf(Triple("new-1", "ABCD-EFGH", null as Fingerprint?)), actions.pairCalls)
        assertTrue(vm.state.value.done)
    }

    @Test
    fun `adding a server without a code keeps it unpaired and finishes`() {
        val vm = ServerFormViewModel(null, actions)

        vm.update { it.copy(alias = "Casa", url = "https://casa", port = "6498") }
        vm.save()

        assertEquals(6498, actions.servers.getValue("new-1").port)
        assertEquals(emptyList(), actions.pairCalls)
        assertTrue(vm.state.value.done)
    }

    @Test
    fun `a bad port is refused before anything is saved`() {
        val vm = ServerFormViewModel(null, actions)

        vm.update { it.copy(alias = "Casa", url = "https://casa", port = "70000") }
        vm.save()

        assertEquals(FormProblem.INVALID_PORT, vm.state.value.problem)
        assertTrue(actions.servers.isEmpty())
    }

    @Test
    fun `an address the manager refuses shows why and saves nothing`() {
        val vm = ServerFormViewModel(null, actions)

        vm.update { it.copy(alias = "Casa", url = "http://casa") }
        vm.save()

        assertEquals(FormProblem.INVALID_ADDRESS, vm.state.value.problem)
        assertFalse(vm.state.value.done)
    }

    @Test
    fun `a server with its own certificate asks to confirm the fingerprint, then pairs with it`() {
        actions.pairAnswers += ServerResult.Err(ServerError.ConfirmFingerprint(key))
        actions.pairAnswers += paired()
        val vm = ServerFormViewModel(null, actions)
        vm.update { it.copy(alias = "Casa", url = "https://casa", code = "ABCD-EFGH") }

        vm.save()
        assertEquals(key.display, vm.state.value.confirmFingerprint)
        assertFalse(vm.state.value.done)

        vm.confirmFingerprint()

        assertEquals(key, actions.pairCalls.last().third)
        assertNull(vm.state.value.confirmFingerprint)
        assertTrue(vm.state.value.done)
    }

    @Test
    fun `rejecting the fingerprint sends nothing more and keeps the server unpaired`() {
        actions.pairAnswers += ServerResult.Err(ServerError.ConfirmFingerprint(key))
        val vm = ServerFormViewModel(null, actions)
        vm.update { it.copy(alias = "Casa", url = "https://casa", code = "ABCD-EFGH") }
        vm.save()

        vm.rejectFingerprint()

        assertEquals(1, actions.pairCalls.size)
        assertNull(vm.state.value.confirmFingerprint)
        assertEquals(FormProblem.FINGERPRINT_REJECTED, vm.state.value.problem)
        assertEquals("new-1", vm.state.value.id)
        assertFalse(vm.state.value.done)
    }

    @Test
    fun `a failed pairing after adding keeps the new server and lets the person retry`() {
        actions.pairAnswers += ServerResult.Err(ServerError.Api(ApiResult.HttpError(401, "token_invalido", "x")))
        actions.pairAnswers += paired()
        val vm = ServerFormViewModel(null, actions)
        vm.update { it.copy(alias = "Casa", url = "https://casa", code = "ABCD-EFGH") }

        vm.save()
        assertEquals(FormProblem.TOKEN_REJECTED, vm.state.value.problem)
        assertEquals("new-1", vm.state.value.id)

        vm.update { it.copy(code = "WXYZ-2345") }
        vm.save()

        assertEquals(1, actions.servers.size)
        assertTrue(vm.state.value.done)
    }

    @Test
    fun `pairing errors map to what the person can do about them`() {
        fun api(error: ApiResult<Nothing>) = ServerError.Api(error)
        assertEquals(FormProblem.TOO_MANY_ATTEMPTS, api(ApiResult.HttpError(429, "canjes_agotados", "x")).toProblem())
        assertEquals(FormProblem.UNREACHABLE, api(ApiResult.NetworkError(IOException())).toProblem())
        assertEquals(FormProblem.SERVER_ERROR, api(ApiResult.HttpError(500, "error_interno", "x")).toProblem())
        assertEquals(FormProblem.CERTIFICATE_MISMATCH, ServerError.CertificateMismatch.toProblem())
        assertEquals(FormProblem.INVALID_CODE, ServerError.InvalidCode.toProblem())
        assertEquals(FormProblem.BLANK_ALIAS, ServerError.BlankAlias.toProblem())
    }

    @Test
    fun `editing loads the server, saves without a code and keeps the pairing`() {
        actions.servers["srv-1"] = Server("srv-1", "Casa", "https://casa", 443, pairing)
        val vm = ServerFormViewModel("srv-1", actions)

        assertEquals("Casa", vm.state.value.alias)
        assertEquals("443", vm.state.value.port)
        assertEquals(pairing, vm.state.value.pairing)

        vm.update { it.copy(url = "https://10.0.0.7", port = "") }
        vm.save()

        assertEquals(Server("srv-1", "Casa", "https://10.0.0.7", null, pairing), actions.servers["srv-1"])
        assertEquals(emptyList(), actions.pairCalls)
        assertTrue(vm.state.value.done)
    }

    @Test
    fun `checking and removing act on the loaded server`() {
        actions.servers["srv-1"] = Server("srv-1", "Casa", "https://casa", null, pairing)
        actions.checkAnswer = ServerStatus.KEY_CHANGED
        val vm = ServerFormViewModel("srv-1", actions)

        vm.check()
        assertEquals(ServerStatus.KEY_CHANGED, vm.state.value.status)

        vm.remove()
        assertEquals(listOf("srv-1"), actions.removed)
        assertTrue(vm.state.value.done)
    }


    @Test
    fun `after a rejected fingerprint, confirming does nothing and saving again asks again`() {
        actions.pairAnswers += ServerResult.Err(ServerError.ConfirmFingerprint(key))
        actions.pairAnswers += ServerResult.Err(ServerError.ConfirmFingerprint(key))
        val vm = ServerFormViewModel(null, actions)
        vm.update { it.copy(alias = "Casa", url = "https://casa", code = "ABCD-EFGH") }
        vm.save()
        vm.rejectFingerprint()

        vm.confirmFingerprint()
        assertEquals(listOf<Fingerprint?>(null), actions.pairCalls.map { it.third })

        vm.save()
        assertEquals(listOf<Fingerprint?>(null, null), actions.pairCalls.map { it.third })
        assertEquals(key.display, vm.state.value.confirmFingerprint)
        assertNull(vm.state.value.problem)
    }

    @Test
    fun `an avatar picked while adding is stored under the new server`() {
        val vm = ServerFormViewModel(null, actions)

        vm.update { it.copy(alias = "Casa", url = "https://casa") }
        vm.setAvatarColor(4)
        vm.setAvatarPhoto(byteArrayOf(7, 8))
        vm.save()

        assertEquals(listOf(ServerAvatar("new-1", color = 4, photo = byteArrayOf(7, 8))), actions.avatarWrites)
        assertTrue(vm.state.value.done)
    }

    @Test
    fun `editing loads the avatar and saves only when it changed`() {
        actions.servers["s1"] = Server("s1", "Casa", "https://casa", null, pairing)
        actions.avatars["s1"] = ServerAvatar("s1", color = 2, photo = byteArrayOf(1))
        val vm = ServerFormViewModel("s1", actions)
        assertEquals(2, vm.state.value.avatarColor)
        assertTrue(vm.state.value.avatarPhoto!!.contentEquals(byteArrayOf(1)))

        vm.save()
        assertEquals(emptyList(), actions.avatarWrites)

        val again = ServerFormViewModel("s1", actions)
        again.removeAvatarPhoto()
        again.save()
        assertEquals(listOf(ServerAvatar("s1", color = 2)), actions.avatarWrites)
    }

    @Test
    fun `the connection test reports while it runs and ends with the status`() {
        actions.servers["s1"] = Server("s1", "Casa", "https://casa", null, pairing)
        val vm = ServerFormViewModel("s1", actions)

        vm.check()

        assertFalse(vm.state.value.checking)
        assertEquals(ServerStatus.ONLINE, vm.state.value.status)
    }

    @Test
    fun `a color picked before the stored avatar loads keeps the stored photo`() = kotlinx.coroutines.test.runTest {
        val load = kotlinx.coroutines.CompletableDeferred<ServerAvatar?>()
        val slow = object : ServerActions by actions {
            override suspend fun avatar(id: String) = load.await()
        }
        actions.servers["s1"] = Server("s1", "Casa", "https://casa", null, pairing)
        val vm = ServerFormViewModel("s1", slow)

        vm.setAvatarColor(5)
        load.complete(ServerAvatar("s1", color = 1, photo = byteArrayOf(1)))
        vm.save()

        assertEquals(listOf(ServerAvatar("s1", color = 5, photo = byteArrayOf(1))), actions.avatarWrites)
    }
}
