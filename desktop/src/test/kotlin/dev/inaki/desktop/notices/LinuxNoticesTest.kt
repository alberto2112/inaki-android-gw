package dev.inaki.desktop.notices

import dev.inaki.app.notifications.IncomingMessage
import kotlin.test.Test
import kotlin.test.assertEquals

class LinuxNoticesTest {
    private class Board(override val readsMarks: Boolean) : NoticeBoard {
        val shown = mutableMapOf<Int, String>()
        var broken = false
        var click: (Int) -> Unit = {}
        private var last = 0

        override fun show(title: String, text: String) = if (broken) 0 else (++last).also { shown[it] = "$title: $text" }

        override fun close(id: Int) {
            shown -= id
        }

        override fun listen(onClick: (Int) -> Unit) {
            click = onClick
        }
    }

    private val opened = mutableListOf<Pair<String, String>>()
    private val counts = mutableListOf<Int>()

    private fun on(board: Board) = LinuxNotices(board, badge = { counts += it }, onOpen = { opened += it }).apply { begin() }

    private fun message(server: String, session: String, text: String = "Hi") = IncomingMessage(server, session, 1, "Trip", null, text)

    @Test
    fun `a click opens the session of the notice`() {
        val board = Board(readsMarks = false)
        val notices = on(board)
        notices.show(message("srv", "a"))
        notices.show(message("srv", "b"))

        board.click(2)
        board.click(9)

        assertEquals(listOf("srv" to "b"), opened)
    }

    @Test
    fun `read or gone, their notices are taken away`() {
        val board = Board(readsMarks = false)
        val notices = on(board)
        notices.show(message("srv", "a"))
        notices.show(message("srv", "b"))
        notices.show(message("old", "a"))

        notices.clear("srv", "a")
        assertEquals(setOf(2, 3), board.shown.keys)
        notices.keepOnly(setOf("srv"))
        assertEquals(setOf(2), board.shown.keys)
        board.click(1)
        assertEquals(emptyList(), opened)
    }

    @Test
    fun `what an agent writes is seen as it is`() {
        val text = "a < b & <img src=\"http://x\"> &amp;"
        val marks = Board(readsMarks = true)
        on(marks).show(message("srv", "a", text))
        assertEquals("Trip: a &lt; b &amp; &lt;img src=\"http://x\"&gt; &amp;amp;", marks.shown[1])

        val plain = Board(readsMarks = false)
        on(plain).show(message("srv", "a", text))
        assertEquals("Trip: $text", plain.shown[1])
    }

    @Test
    fun `one that could not be shown is nobody's`() {
        val board = Board(readsMarks = false).apply { broken = true }
        on(board).show(message("srv", "a"))
        board.click(0)
        assertEquals(emptyList(), opened)
    }

    @Test
    fun `the number is told`() {
        on(Board(readsMarks = false)).apply { unread(3) }.unread(0)
        assertEquals(listOf(3, 0), counts)
    }
}
