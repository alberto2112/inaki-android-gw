package dev.inaki.core.devicetools

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class SmsPolicyTest {
    private fun args(to: List<String>, text: String = "hello") = buildJsonObject {
        put("to", JsonArray(to.map { JsonPrimitive(it) }))
        put("text", text)
    }

    private fun invalid(args: JsonObject) = assertIs<SmsParse.Invalid>(SmsPolicy.parse(args))

    @Test
    fun `a well formed request keeps the numbers in order`() {
        val parsed = assertIs<SmsParse.Valid>(SmsPolicy.parse(args(listOf("+34600", "611"), "hi there")))

        assertEquals(listOf("+34600", "611"), parsed.request.to)
        assertEquals("hi there", parsed.request.text)
    }

    @Test
    fun `an empty recipient list is invalid`() {
        invalid(args(emptyList()))
    }

    @Test
    fun `more than 20 recipients is invalid and exactly 20 is fine`() {
        invalid(args((1..21).map { "6000000$it" }))
        assertIs<SmsParse.Valid>(SmsPolicy.parse(args((1..20).map { "6000000$it" })))
    }

    @Test
    fun `blank text is invalid`() {
        invalid(args(listOf("600"), text = "   "))
    }

    @Test
    fun `wrong argument types are invalid`() {
        invalid(buildJsonObject { put("text", "hi") })
        invalid(buildJsonObject { put("to", "600"); put("text", "hi") })
        invalid(buildJsonObject { put("to", JsonArray(listOf(JsonPrimitive(5)))); put("text", "hi") })
        invalid(buildJsonObject { put("to", JsonArray(listOf(JsonPrimitive("600")))); put("text", 7) })
        invalid(args(listOf("600", "  ")))
    }

    @Test
    fun `repeated numbers are sent once`() {
        val parsed = assertIs<SmsParse.Valid>(SmsPolicy.parse(args(listOf("600", "611", "600"))))

        assertEquals(listOf("600", "611"), parsed.request.to)
    }

    @Test
    fun `contacts only separates unknown recipients and keeps the rest`() {
        val split = SmsPolicy.partition(listOf("600", "611", "622"), contactsOnly = true, inContacts = setOf("611"))

        assertEquals(listOf("611"), split.allowed)
        assertEquals(listOf("600", "622"), split.refused)
    }

    @Test
    fun `without contacts only everybody goes on`() {
        val split = SmsPolicy.partition(listOf("600", "611"), contactsOnly = false, inContacts = emptySet())

        assertEquals(listOf("600", "611"), split.allowed)
        assertEquals(emptyList(), split.refused)
    }

    @Test
    fun `the result keeps the order of to and gives refused ones not_in_contacts`() {
        val result = SmsPolicy.result(
            to = listOf("600", "611", "622"),
            refused = listOf("600"),
            sent = mapOf("611" to SmsStatus.SENT, "622" to SmsStatus.FAILED),
        )

        val rows = result["results"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("600", "611", "622"), rows.map { it["to"]!!.jsonPrimitive.content })
        assertEquals(listOf("not_in_contacts", "sent", "failed"), rows.map { it["status"]!!.jsonPrimitive.content })
    }
}
