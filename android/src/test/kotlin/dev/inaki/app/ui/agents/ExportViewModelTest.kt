package dev.inaki.app.ui.agents

import dev.inaki.app.ui.MainDispatcherRule
import dev.inaki.core.api.Agent
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.SendResult
import dev.inaki.core.api.SendState
import dev.inaki.core.api.Session
import dev.inaki.core.servers.CachedSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExportViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val listed = MutableStateFlow(listOf(Agent("Ana", "Ana"), Agent("dev", "Dev"), Agent("ops", "Ops")))
    private val sent = mutableListOf<String>()
    private var answer: ExportOutcome = ExportOutcome.Sent("inbox-dev")

    private fun viewModel(agentId: String = "dev") = ExportViewModel(agentId, listed) { command ->
        sent += command
        answer
    }

    // --- the command (S3, S4) -----------------------------------------------------------

    @Test
    fun `the default copy is this agent with what it uses and its data`() {
        assertEquals(
            "/backup export agentes=dev subagentes extensiones datos",
            ExportChoice(agents = listOf("dev")).command(),
        )
    }

    @Test
    fun `every agent and every part`() {
        val choice = ExportChoice(allAgents = true, agents = listOf("dev"), parts = ExportPart.entries.toSet())
        assertEquals("/backup export agentes=todos subagentes extensiones datos config workspace", choice.command())
    }

    @Test
    fun `chosen agents keep their case and order, and a part left out does not travel`() {
        val choice = ExportChoice(agents = listOf("Ana", "dev"), parts = setOf(ExportPart.WORKSPACE, ExportPart.CONFIG))
        assertEquals("/backup export agentes=Ana,dev config workspace", choice.command())
    }

    @Test
    fun `no agent chosen is not ready, all agents always is`() {
        assertFalse(ExportChoice(agents = emptyList()).ready)
        assertTrue(ExportChoice(allAgents = true, agents = emptyList()).ready)
    }

    // --- the screen state (S2, S3) ------------------------------------------------------

    @Test
    fun `the screen starts with this agent chosen and the default parts`() {
        val state = viewModel().state.value
        assertEquals(listOf("dev"), state.choice.agents)
        assertFalse(state.choice.allAgents)
        assertEquals(setOf(ExportPart.SUB_AGENTS, ExportPart.EXTENSIONS, ExportPart.DATA), state.choice.parts)
        assertEquals(listOf("Ana", "dev", "ops"), state.agents.map { it.id })
    }

    @Test
    fun `chosen agents follow the server's order, whatever the order they were ticked in`() {
        val vm = viewModel()
        vm.setAgent("ops", true)
        vm.setAgent("Ana", true)
        vm.setAgent("dev", false)
        assertEquals(listOf("Ana", "ops"), vm.state.value.choice.agents)
    }

    @Test
    fun `parts and all agents switch on and off`() {
        val vm = viewModel()
        vm.setPart(ExportPart.DATA, false)
        vm.setPart(ExportPart.WORKSPACE, true)
        vm.setAllAgents(true)
        val choice = vm.state.value.choice
        assertEquals(setOf(ExportPart.SUB_AGENTS, ExportPart.EXTENSIONS, ExportPart.WORKSPACE), choice.parts)
        assertTrue(choice.allAgents)
    }

    // --- confirming (S1, S7) ------------------------------------------------------------

    @Test
    fun `confirming sends the command once and reports the Bandeja to open`() {
        val vm = viewModel()
        vm.setAgent("ops", true)

        vm.confirm()

        assertEquals(listOf("/backup export agentes=dev,ops subagentes extensiones datos"), sent)
        assertEquals("inbox-dev", vm.state.value.sentTo)
        assertFalse(vm.state.value.sending)
    }

    @Test
    fun `nothing is sent with no agent chosen`() {
        val vm = viewModel()
        vm.setAgent("dev", false)

        vm.confirm()

        assertEquals(emptyList(), sent)
    }

    @Test
    fun `a second confirm while sending is ignored`() {
        val gate = CompletableDeferred<ExportOutcome>()
        val vm = ExportViewModel("dev", listed) { command -> sent += command; gate.await() }

        vm.confirm()
        assertTrue(vm.state.value.sending)
        vm.confirm()
        gate.complete(ExportOutcome.Sent("inbox-dev"))

        assertEquals(1, sent.size)
        assertEquals("inbox-dev", vm.state.value.sentTo)
    }

    @Test
    fun `a failure is shown and the choice is kept for another try`() {
        answer = ExportOutcome.Failed(ExportFailure.NETWORK)
        val vm = viewModel()
        vm.setPart(ExportPart.CONFIG, true)

        vm.confirm()

        assertEquals(ExportFailure.NETWORK, vm.state.value.failure?.reason)
        assertNull(vm.state.value.sentTo)
        assertTrue(ExportPart.CONFIG in vm.state.value.choice.parts)
        answer = ExportOutcome.Sent("inbox-dev")
        vm.confirm()
        assertNull(vm.state.value.failure)
        assertEquals("inbox-dev", vm.state.value.sentTo)
    }

    // --- what the server answered (S1, S6, S7) ------------------------------------------

    @Test
    fun `the Bandeja is the agent's inbox session on that server`() {
        val sessions = listOf(
            CachedSession("s1", session("p1", "dev", "persistente")),
            CachedSession("s1", session("b-ops", "ops", "bandeja")),
            CachedSession("s2", session("b-dev-other", "dev", "bandeja")),
            CachedSession("s1", session("b-dev", "dev", "bandeja")),
        )
        assertEquals("b-dev", inboxOf(sessions, "s1", "dev")?.id)
        assertNull(inboxOf(sessions, "s1", "Ana"))
    }

    @Test
    fun `an answered command opens the Bandeja, anything else says why`() {
        assertEquals(ExportOutcome.Sent("b"), outcomeOf(ApiResult.Ok(SendResult(SendState.COMMAND)), "b"))
        assertEquals(ExportOutcome.Failed(ExportFailure.OUTDATED), outcomeOf(ApiResult.Ok(SendResult(SendState.STARTED)), "b"))
        assertEquals(ExportOutcome.Failed(ExportFailure.NETWORK), outcomeOf(ApiResult.NetworkError(IOException("down")), "b"))
        assertEquals(
            ExportOutcome.Failed(ExportFailure.SERVER, 403),
            outcomeOf(ApiResult.HttpError(403, "no_permitido", "detalle"), "b"),
        )
    }

    private fun session(id: String, agent: String, kind: String) =
        Session(id, agent, kind, createdAt = "2026-12-20T00:00:00Z", updatedAt = "2026-12-20T00:00:00Z")
}
