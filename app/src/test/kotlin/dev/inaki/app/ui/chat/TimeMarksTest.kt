package dev.inaki.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class TimeMarksTest {
    private val zone = ZoneId.of("Europe/Madrid")

    private fun at(text: String) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    private fun bubble(key: String, time: String?) =
        ChatBubble(key, ChatRole.USER, key, sentAt = time?.let(::at))

    @Test
    fun `first message of each day gets a day mark`() {
        val marks = timeMarks(
            listOf(bubble("a", "2026-12-12T09:14"), bubble("b", "2026-12-12T09:20"), bubble("c", "2026-12-13T08:03")),
            zone,
        )
        assertEquals(mapOf("a" to TimeMark.Day(at("2026-12-12T09:14")), "c" to TimeMark.Day(at("2026-12-13T08:03"))), marks)
    }

    @Test
    fun `a gap over 60 minutes in the same day gets an hour mark`() {
        val marks = timeMarks(
            listOf(bubble("a", "2026-12-12T09:00"), bubble("b", "2026-12-12T10:00"), bubble("c", "2026-12-12T11:01")),
            zone,
        )
        assertEquals(mapOf("a" to TimeMark.Day(at("2026-12-12T09:00")), "c" to TimeMark.Hour(at("2026-12-12T11:01"))), marks)
    }

    @Test
    fun `the gap is measured from the previous message, not the previous mark`() {
        val marks = timeMarks(
            listOf(bubble("a", "2026-12-12T09:00"), bubble("b", "2026-12-12T09:50"), bubble("c", "2026-12-12T10:40")),
            zone,
        )
        assertEquals(setOf("a"), marks.keys)
    }

    @Test
    fun `messages without a time get no mark and are skipped`() {
        val marks = timeMarks(
            listOf(bubble("a", "2026-12-12T09:00"), bubble("b", null), bubble("c", "2026-12-12T10:30")),
            zone,
        )
        assertEquals(mapOf("a" to TimeMark.Day(at("2026-12-12T09:00")), "c" to TimeMark.Hour(at("2026-12-12T10:30"))), marks)
    }

    @Test
    fun `server time with and without offset`() {
        assertEquals(at("2026-12-12T10:00"), parseServerTime("2026-12-12T09:00:00+00:00", zone))
        assertEquals(at("2026-12-12T10:00"), parseServerTime("2026-12-12T10:00:00.123", zone)!! / 1000 * 1000)
        assertNull(parseServerTime("nope", zone))
        assertNull(parseServerTime(null, zone))
    }
}
