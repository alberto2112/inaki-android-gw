package dev.inaki.app.ui.servers

import kotlin.test.Test
import kotlin.test.assertEquals

class WithCodeTest {
    private val qr = "inaki://pair?token=ABCD-EFGH&addr=https://home.example:8443"
    private val filled = ServerFormState(alias = "home.example", url = "https://home.example", port = "8443", code = qr)

    @Test
    fun `the text of a QR fills the address of a new server`() {
        assertEquals(filled, ServerFormState().withCode(qr))
        assertEquals("ABCDEFGH", filled.token)
        assertEquals(TokenStatus.QR, filled.tokenStatus)
    }

    @Test
    fun `the text of a QR pasted as the address does the same`() {
        assertEquals(filled, ServerFormState().withAddress(" $qr\n"))
        assertEquals(filled, ServerFormState(url = "https://").withAddress("https://$qr"))
    }

    @Test
    fun `an alias already written stays`() {
        assertEquals("Home", ServerFormState(alias = "Home").withCode(qr).alias)
    }

    @Test
    fun `a code never moves a saved server`() {
        val saved = ServerFormState(id = "1", alias = "Home", url = "https://old.example")

        assertEquals(saved.copy(code = qr), saved.withCode(qr))
        assertEquals(saved.copy(url = qr), saved.withAddress(qr))
    }

    @Test
    fun `a QR without an address leaves the one there was, and asks for it when there is none`() {
        val bare = "inaki://pair?token=ABCD-EFGH"

        assertEquals(ServerFormState(url = "https://a", code = bare), ServerFormState(url = "https://a").withAddress(bare))
        assertEquals(TokenStatus.QR_WITHOUT_ADDRESS, ServerFormState().withAddress(bare).tokenStatus)
    }

    @Test
    fun `a damaged QR fills nothing and says so, until something good comes`() {
        val form = ServerFormState(url = "https://a", code = "ABCD")
        val refused = form.copy(problem = FormProblem.INVALID_CODE)

        for (bad in listOf("inaki://pair?token=ABCD-EFGH&pin=short", "inaki://pair?token=ABC", "https://home.example")) {
            assertEquals(refused, form.withCode(bad), bad)
        }
        assertEquals(refused, form.withAddress("inaki://pair?pin=x"))
        assertEquals(null, refused.withCode("ABCDE").problem)
    }

    @Test
    fun `an address is only the address, and a QR typed by hand waits for the save`() {
        assertEquals(ServerFormState(url = "https://a"), ServerFormState().withAddress("https://a"))
        val typed = qr.indices.fold(ServerFormState()) { form, last -> form.withAddress(qr.take(last + 1)) }
        assertEquals(ServerFormState(url = qr), typed)
    }

    @Test
    fun `a token is kept as the server writes it`() {
        val form = ServerFormState(url = "https://home.example")

        assertEquals(form.copy(code = "ABCD-EFGH"), form.withCode("abcdefgh"))
        assertEquals("ABC", form.withCode("abc").code)
        assertEquals("", form.withCode("").code)
    }

    @Test
    fun `the state of the token follows what is written`() {
        val form = ServerFormState()

        assertEquals(TokenStatus.EMPTY, form.tokenStatus)
        assertEquals(TokenStatus.PARTIAL, form.withCode("ABC").tokenStatus)
        assertEquals(TokenStatus.COMPLETE, form.withCode("ABCDEFGH").tokenStatus)
        assertEquals(TokenStatus.NEVER_ONE_OR_NINE, form.withCode("ABC1").tokenStatus)
        assertEquals(TokenStatus.PARTIAL, form.withCode("ABC1").withCode("ABCD").tokenStatus)
    }

    @Test
    fun `changing the token of a QR leaves a bare token, without its pin`() {
        assertEquals("ABCD-EFG", filled.withCode("ABCDEFG").code)
    }
}
