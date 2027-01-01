package dev.inaki.app.ui.servers

import kotlin.test.Test
import kotlin.test.assertEquals

class TokenInputTest {
    @Test
    fun `case, dashes and spaces do not matter`() {
        for (text in listOf("abcd-efgh", " ABCD EFGH\n", "abcdefgh", "ABCD–EFGH")) assertEquals("ABCDEFGH", TokenInput.clean(text), text)
    }

    @Test
    fun `a zero is an O, an eight is a B, and one and nine are left out`() {
        assertEquals("OB27", TokenInput.clean("082719"))
    }

    @Test
    fun `no more than eight characters are kept`() {
        assertEquals("ABCDEFGH", TokenInput.clean("ABCDEFGHJK"))
    }

    @Test
    fun `typing in the middle and deleting across the dash are plain edits`() {
        assertEquals("ABXCD", TokenInput.edited("ABCD", 2, 2, "ABXCD"))
        assertEquals("ABCD", TokenInput.edited("ABCDE", 5, 5, "ABCD"))
        assertEquals("", TokenInput.edited("ABCDE", 0, 5, ""))
    }

    @Test
    fun `a whole token pasted anywhere takes the place of what was there`() {
        assertEquals("wxyz-2345", TokenInput.edited("ABCD", 4, 4, "ABCDwxyz-2345"))
        assertEquals("wxyz-2345", TokenInput.edited("ABCD", 1, 2, "Awxyz-2345CD"))
    }

    @Test
    fun `the text of a QR is taken without what was around it`() {
        val qr = "inaki://pair?token=ABCD-EFGH"

        assertEquals(qr, TokenInput.edited("ABCD", 2, 2, "AB${qr}CD"))
        assertEquals(qr, TokenInput.edited("ABCDEFGH", 0, 8, qr))
    }
}
