package dev.inaki.app.ui.instructions

import dev.inaki.app.ui.MainDispatcherRule
import dev.inaki.core.servers.ServerError
import dev.inaki.core.servers.ServerResult
import dev.inaki.core.servers.SessionInstructions
import kotlinx.coroutines.CompletableDeferred
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SessionInstructionsViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private fun kept(text: String, pending: Boolean = false) = SessionInstructions("srv-1", "s1", text, pending)

    private var readAnswer: ServerResult<SessionInstructions> = ServerResult.Ok(kept("Sé breve."))
    private var readGate: CompletableDeferred<Unit>? = null
    private var reads = 0
    private var saveAnswer: ServerResult<SessionInstructions> = ServerResult.Ok(kept("Sé breve."))
    private var saveGate: CompletableDeferred<Unit>? = null
    private val saved = mutableListOf<String>()

    private fun vm() = SessionInstructionsViewModel(
        read = {
            reads++
            readGate?.await()
            readAnswer
        },
        save = { text ->
            saved += text
            saveGate?.await()
            saveAnswer
        },
    )

    @Test
    fun `opening reads the instructions and puts them in the editor`() {
        val gate = CompletableDeferred<Unit>()
        readGate = gate
        val vm = vm()
        assertTrue(vm.state.value.loading)

        gate.complete(Unit)

        val state = vm.state.value
        assertFalse(state.loading)
        assertEquals("Sé breve.", state.draft)
        assertEquals(kept("Sé breve."), state.saved)
        assertEquals(InstructionsMode.EDIT, state.mode)
        assertFalse(state.canSave)
    }

    @Test
    fun `instructions that cannot be read say so and can be read again`() {
        readAnswer = ServerResult.Err(ServerError.NotPaired)
        val vm = vm()
        assertTrue(vm.state.value.loadFailed)

        readAnswer = ServerResult.Ok(kept("Sé breve."))
        vm.retry()

        assertFalse(vm.state.value.loadFailed)
        assertEquals("Sé breve.", vm.state.value.draft)
        assertEquals(2, reads)
    }

    @Test
    fun `a changed draft can be saved, and the editor keeps it as the new saved text`() {
        saveAnswer = ServerResult.Ok(kept("## Tono\nSé breve y directo."))
        val vm = vm()

        vm.setDraft("## Tono\nSé breve y directo.")
        assertTrue(vm.state.value.canSave)
        vm.save()

        assertEquals(listOf("## Tono\nSé breve y directo."), saved)
        val state = vm.state.value
        assertEquals(kept("## Tono\nSé breve y directo."), state.saved)
        assertFalse(state.canSave)
        assertEquals(InstructionsNotice.SAVED, state.notice)
    }

    @Test
    fun `instructions saved without network say they will be sent later`() {
        saveAnswer = ServerResult.Ok(kept("Otra", pending = true))
        val vm = vm()

        vm.setDraft("Otra")
        vm.save()

        assertEquals(InstructionsNotice.QUEUED, vm.state.value.notice)
        assertTrue(vm.state.value.saved!!.pending)
    }

    @Test
    fun `a save the server refuses keeps the draft to try again`() {
        saveAnswer = ServerResult.Err(ServerError.NotPaired)
        val vm = vm()

        vm.setDraft("Otra")
        vm.save()

        val state = vm.state.value
        assertEquals(InstructionsNotice.SAVE_FAILED, state.notice)
        assertEquals("Otra", state.draft)
        assertTrue(state.canSave)
    }

    @Test
    fun `the draft cannot change or be saved twice while saving`() {
        val gate = CompletableDeferred<Unit>()
        saveGate = gate
        val vm = vm()

        vm.setDraft("Otra")
        vm.save()
        vm.setDraft("Cambio a mitad")
        vm.save()
        gate.complete(Unit)

        assertEquals(listOf("Otra"), saved)
    }

    @Test
    fun `the draft is capped at what the server takes`() {
        val vm = vm()

        vm.setDraft("x".repeat(4001))

        assertEquals("Sé breve.", vm.state.value.draft)
    }

    @Test
    fun `switching to preview keeps the draft`() {
        val vm = vm()
        vm.setDraft("**Hola**")

        vm.setMode(InstructionsMode.PREVIEW)

        assertEquals(InstructionsMode.PREVIEW, vm.state.value.mode)
        assertEquals("**Hola**", vm.state.value.draft)
    }

    @Test
    fun `going back without changes leaves at once`() {
        val vm = vm()

        vm.back()

        assertTrue(vm.state.value.leave)
    }

    @Test
    fun `going back with unsaved changes asks before discarding them`() {
        val vm = vm()
        vm.setDraft("Otra")

        vm.back()
        assertTrue(vm.state.value.confirmDiscard)
        assertFalse(vm.state.value.leave)

        vm.keepEditing()
        assertFalse(vm.state.value.confirmDiscard)

        vm.back()
        vm.discard()
        assertTrue(vm.state.value.leave)
        assertTrue(saved.isEmpty())
    }

    @Test
    fun `a shown notice is cleared`() {
        val vm = vm()
        vm.setDraft("Otra")
        vm.save()

        vm.noticeShown()

        assertNull(vm.state.value.notice)
    }

    @Test
    fun `only changed instructions within the limit can be saved, an empty text included`() {
        assertTrue(canSaveInstructions("Sé breve.", ""))
        assertTrue(canSaveInstructions("", "Sé breve."))
        assertFalse(canSaveInstructions(" Sé breve. ", "Sé breve."))
        assertFalse(canSaveInstructions("x".repeat(4001), ""))
    }
}
