package dev.inaki.core.devicetools

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class SmsListenRequestTest {
    private fun parse(json: String) = SmsListenRequest.parse(Json.parseToJsonElement(json).jsonObject)
    private fun start(extra: String = "") = parse("""{"action":"start","number":"+34 600-111-222","purpose":"dinner"$extra}""")

    @Test
    fun `start lasts a day unless told otherwise, and never over 21 days`() {
        assertEquals(24, assertIs<SmsListenRequest.Start>(start()).hours)
        assertEquals(504, assertIs<SmsListenRequest.Start>(start(""","hours":504""")).hours)
        listOf("505", "0", "-1", "1.5", "\"x\"").forEach { assertIs<SmsListenRequest.Invalid>(start(""","hours":$it""")) }
    }

    @Test
    fun `a sender name, a missing number, purpose or action is invalid`() {
        listOf(
            """{"action":"start","number":"MyBank","purpose":"x"}""",
            """{"action":"start","purpose":"x"}""",
            """{"action":"start","number":"600111222"}""",
            """{"action":"stop"}""",
            """{"action":"pause"}""",
            """{}""",
        ).forEach { assertIs<SmsListenRequest.Invalid>(parse(it), it) }
    }

    @Test
    fun `texts that would not fit in the instructions are invalid`() {
        assertIs<SmsListenRequest.Invalid>(start(""","context":"${"a".repeat(SmsListenRequest.MAX_CONTEXT + 1)}""""))
    }

    @Test
    fun `stop and list`() {
        assertEquals("600111222", assertIs<SmsListenRequest.Stop>(parse("""{"action":"stop","number":"600111222"}""")).number)
        assertEquals(SmsListenRequest.List, parse("""{"action":"list"}"""))
    }
}
