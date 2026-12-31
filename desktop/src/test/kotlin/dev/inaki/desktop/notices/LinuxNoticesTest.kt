package dev.inaki.desktop.notices

import dev.inaki.app.notifications.IncomingMessage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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

    private fun on(board: Board) = LinuxNotices(board, badge = { counts += it }, turns = Runnable::run, onOpen = { opened += it }).apply { begin() }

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
    fun `a desktop that shows them later reads their marks from then on`() {
        val board = object : NoticeBoard {
            var there = false
            var last = ""
            override val readsMarks get() = there
            override fun show(title: String, text: String) = if (there) 1.also { last = text } else 0
            override fun close(id: Int) = Unit
            override fun listen(onClick: (Int) -> Unit) = Unit
        }
        val notices = LinuxNotices(board, badge = {}, onOpen = {})
        notices.show(message("srv", "a", "<b>"))
        board.there = true
        notices.show(message("srv", "a", "<b>"))
        val end = System.nanoTime() + 5_000_000_000
        while (board.last.isEmpty() && System.nanoTime() < end) Thread.sleep(10)
        assertEquals("&lt;b&gt;", board.last)
    }

    @Test
    fun `a desktop that does not answer, or fails, holds nobody back`() {
        val answer = CountDownLatch(1)
        val shown = CountDownLatch(1)
        val board = object : NoticeBoard {
            override val readsMarks = false
            override fun show(title: String, text: String): Int {
                if (text == "fails") error("No desktop")
                if (text == "slow") answer.await(5, TimeUnit.SECONDS)
                if (text == "last") shown.countDown()
                return 1
            }
            override fun close(id: Int) = Unit
            override fun listen(onClick: (Int) -> Unit) = Unit
        }
        val notices = LinuxNotices(board, badge = {}, onOpen = {})
        notices.show(message("srv", "a", "fails"))
        notices.show(message("srv", "a", "slow"))
        notices.clear("srv", "a")
        notices.show(message("srv", "a", "last"))
        assertEquals(1L, shown.count, "it waited for the desktop")
        answer.countDown()
        assertTrue(shown.await(5, TimeUnit.SECONDS), "the ones after were not shown")
    }

    @Test
    fun `the number is told`() {
        on(Board(readsMarks = false)).apply { unread(3) }.unread(0)
        assertEquals(listOf(3, 0), counts)
    }
}
