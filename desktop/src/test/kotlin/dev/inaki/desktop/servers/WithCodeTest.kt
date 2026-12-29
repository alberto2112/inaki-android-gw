package dev.inaki.desktop.servers

import dev.inaki.app.ui.servers.ServerFormState
import kotlin.test.Test
import kotlin.test.assertEquals

class WithCodeTest {
    private val qr = "inaki://pair?token=ABCD-EFGH&addr=https://home.example:8443"

    @Test
    fun `the text of a QR fills the address of a new server`() {
        assertEquals(
            ServerFormState(alias = "home.example", url = "https://home.example", port = "8443", code = qr),
            ServerFormState().withCode(qr),
        )
    }

    @Test
    fun `a QR text typed letter by letter ends the same`() {
        val typed = qr.indices.fold(ServerFormState()) { form, last -> form.withCode(qr.take(last + 1)) }

        assertEquals(ServerFormState().withCode(qr), typed)
    }

    @Test
    fun `an alias already written stays`() {
        assertEquals("Home", ServerFormState(alias = "Home").withCode(qr).alias)
    }

    @Test
    fun `a code never moves a saved server`() {
        val saved = ServerFormState(id = "1", alias = "Home", url = "https://old.example")

        assertEquals(saved.copy(code = qr), saved.withCode(qr))
    }

    @Test
    fun `a bare token is only the code`() {
        val form = ServerFormState(url = "https://home.example")

        assertEquals(form.copy(code = "ABCD-EFGH"), form.withCode("ABCD-EFGH"))
    }
}
