package dev.inaki.app.ui.share

import dev.inaki.app.ui.MainDispatcherRule
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.app.ui.sessions.ListEntry
import dev.inaki.core.api.Agent
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.Session
import dev.inaki.core.api.User
import dev.inaki.core.ephemeral.Ephemeral
import dev.inaki.core.servers.CachedSession
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerError
import dev.inaki.core.servers.ServerPairing
import dev.inaki.core.servers.ServerResult
import dev.inaki.core.servers.ServerStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShareViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val casa = ServerView(
        Server("srv-1", "Casa", "https://a", null, ServerPairing("d", User("m", "M", "usuario"))),
        listOf(Agent("inaki", "Iñaki", null)),
        ServerStatus.ONLINE,
    )
    private fun session(id: String, title: String?, updated: String) =
        Session(id, "inaki", Session.KIND_PERSISTENT, title, updated, updated)

    private val servers = MutableStateFlow<List<ServerView>?>(listOf(casa))
    private val sessions = MutableStateFlow(
        listOf(
            CachedSession("srv-1", session("s2", "Viaje a Asturias", "2026-12-03T10:00:00+00:00")),
            CachedSession("srv-1", session("s1", "Cumple de Marta", "2026-12-01T10:00:00+00:00")),
        ),
    )
    private val ephemerals = MutableStateFlow(listOf(Ephemeral("srv-1", "bbbbbbbb", "inaki", "Analítica", null, 1, 1)))
    private val handoffs = ShareHandoffs()
    private val created = mutableListOf<Pair<String, String>>()

    private val photo = SharedFile("content://fotos/1", "IMG_2041.jpg", "image/jpeg", 2_400_000)

    private fun vm(
        content: SharedContent = SharedContent("https://ejemplo.com", listOf(photo)),
        create: suspend (String, String) -> ServerResult<CachedSession> = { s, a ->
            created += s to a
            ServerResult.Ok(CachedSession(s, session("s-new", null, "2026-12-04T10:00:00+00:00")))
        },
    ) = ShareViewModel(content, servers, sessions, ephemerals, create, { s, a -> Ephemeral(s, "cccccccc", a, null, null, 1, 1) }, handoffs)

    /** RF-I6, mockup Compartir: the person picks where to leave it among their sessions, newest first. */
    @Test
    fun `the destinations are the sessions and ephemerals, and nothing is chosen yet`() {
        servers.value = listOf(casa.copy(agents = casa.agents + Agent("nova", "Nova", null)))
        val vm = vm()

        val state = vm.state.value
        assertEquals(listOf("Viaje a Asturias", "Cumple de Marta"), state.sections.persistent.map { it.title })
        assertEquals(listOf("Analítica"), state.sections.ephemeral.map { it.title })
        assertNull(state.selected)
        assertFalse(state.canSend)
    }

    /** RF-I6, RF-I5: the comment and the shared text go with the files to the chosen chat, which opens. */
    @Test
    fun `sending to a session hands the share to that chat and opens it`() {
        val vm = vm()
        val target = ShareTarget.Session("srv-1", "s1", "Cumple de Marta")

        vm.setComment("  mirá esto ")
        vm.select(target)
        assertTrue(vm.state.value.canSend)
        vm.send()

        assertEquals(target, vm.state.value.opened)
        assertEquals(Handoff(target, "mirá esto\n\nhttps://ejemplo.com", listOf(photo)), handoffs.take(target))
    }

    /** RF-I6 "o si abrir una nueva": a new persistent session is only created when sending. */
    @Test
    fun `a new persistent session is created when sending`() {
        val vm = vm()

        vm.select(ShareTarget.New("srv-1", "inaki", ephemeral = false))
        assertEquals(emptyList(), created)
        vm.send()

        assertEquals(listOf("srv-1" to "inaki"), created)
        val opened = ShareTarget.Session("srv-1", "s-new", null)
        assertEquals(opened, vm.state.value.opened)
        assertEquals(listOf(photo), handoffs.take(opened)?.files)
    }

    /** S9: a new ephemeral starts on this device; the share goes with its first turn. */
    @Test
    fun `a new ephemeral is created on this device when sending`() {
        val vm = vm()

        vm.select(ShareTarget.New("srv-1", "inaki", ephemeral = true))
        vm.send()

        val opened = ShareTarget.Ephemeral("srv-1", "cccccccc")
        assertEquals(opened, vm.state.value.opened)
        assertEquals("https://ejemplo.com", handoffs.take(opened)?.text)
    }

    /** With one agent there is nothing to choose: a new session with it, unless another place is picked. */
    @Test
    fun `a single agent is already chosen`() {
        val vm = vm()

        assertEquals(ShareTarget.New("srv-1", "inaki", ephemeral = false), vm.state.value.selected)
        assertEquals(emptyList(), created)
        vm.setEphemeral(true)
        assertEquals(ShareTarget.New("srv-1", "inaki", ephemeral = true), vm.state.value.selected)
        val session = ShareTarget.Session("srv-1", "s1", "Cumple de Marta")
        vm.select(session)
        assertEquals(session, vm.state.value.selected)
    }

    @Test
    fun `changing the type changes the new session already chosen, not an existing one`() {
        val vm = vm()

        vm.select(ShareTarget.New("srv-1", "inaki", ephemeral = false))
        vm.setEphemeral(true)
        assertEquals(ShareTarget.New("srv-1", "inaki", ephemeral = true), vm.state.value.selected)

        val session = ShareTarget.Session("srv-1", "s1", "Cumple de Marta")
        vm.select(session)
        vm.setEphemeral(false)
        assertEquals(session, vm.state.value.selected)
    }

    @Test
    fun `the search narrows the conversations and keeps what was chosen`() {
        val vm = vm()
        val session = ShareTarget.Session("srv-1", "s1", "Cumple de Marta")
        vm.select(session)

        vm.setQuery("astur")

        assertEquals(listOf("Viaje a Asturias"), vm.state.value.conversations.map { (it as ListEntry.Persistent).row.title })
        assertEquals(session, vm.state.value.selected)
        vm.setQuery(null)
        assertEquals(3, vm.state.value.conversations.size)
    }

    @Test
    fun `sending twice creates one session, and the choice stays while it is created`() {
        val answer = CompletableDeferred<ServerResult<CachedSession>>()
        val vm = vm(create = { s, a -> created += s to a; answer.await() })
        val target = ShareTarget.New("srv-1", "inaki", ephemeral = false)
        vm.select(target)

        vm.send()
        vm.send()
        vm.select(ShareTarget.Session("srv-1", "s1", null))
        vm.setEphemeral(true)
        assertEquals(target, vm.state.value.selected)
        answer.complete(ServerResult.Ok(CachedSession("srv-1", session("s-new", null, "2026-12-04T10:00:00+00:00"))))
        vm.send()

        assertEquals(listOf("srv-1" to "inaki"), created)
    }

    @Test
    fun `a text that is only a web address is a link`() {
        assertEquals(SharedLink("youtube.com", "/watch?v=abc"), sharedLink(" https://www.youtube.com/watch?v=abc "))
        assertEquals(SharedLink("example.com", ""), sharedLink("http://example.com/"))
        assertNull(sharedLink("mira https://example.com"))
        assertNull(sharedLink("mailto:a@example.com"))
        assertNull(sharedLink("hola"))
    }

    @Test
    fun `a session that cannot be created says so and keeps the share`() {
        val vm = vm(create = { _, _ -> ServerResult.Err(ServerError.Api(ApiResult.NetworkError(IOException("x")))) })

        vm.select(ShareTarget.New("srv-1", "inaki", ephemeral = false))
        vm.send()

        assertTrue(vm.state.value.createFailed)
        assertNull(vm.state.value.opened)
        assertTrue(vm.state.value.canSend)
    }

    /** RF-I8: the app checks the size before uploading (the server's default limit, 50 MB). */
    @Test
    fun `a file over the limit cannot be sent`() {
        val video = SharedFile("content://v/1", "video.mp4", "video/mp4", 60L * 1024 * 1024)
        val vm = vm(SharedContent(null, listOf(photo, video)))

        vm.select(ShareTarget.Session("srv-1", "s1", null))

        assertEquals(listOf("video.mp4"), vm.state.value.tooLarge)
        assertFalse(vm.state.value.canSend)
    }

    @Test
    fun `a handoff is taken once and only by its own chat`() {
        val target = ShareTarget.Session("srv-1", "s1", null)
        handoffs.put(Handoff(target, "hola", emptyList()))

        assertNull(handoffs.take(ShareTarget.Session("srv-1", "s2", null)))
        assertEquals("hola", handoffs.take(target)?.text)
        assertNull(handoffs.take(target))
    }
}
