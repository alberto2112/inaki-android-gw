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
import kotlin.test.assertTrue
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
        invalid(buildJsonObject { put("to", " "); put("text", "hi") })
        invalid(buildJsonObject { put("to", JsonArray(listOf(JsonPrimitive(5)))); put("text", "hi") })
        invalid(buildJsonObject { put("to", JsonArray(listOf(JsonPrimitive("600")))); put("text", 7) })
        invalid(args(listOf("600", "  ")))
    }

    @Test
    fun `one number may come as plain text, and spaces around it are not part of it`() {
        val parsed = assertIs<SmsParse.Valid>(SmsPolicy.parse(buildJsonObject { put("to", " +34 600 "); put("text", " hi ") }))

        assertEquals(SmsRequest(listOf("+34 600"), " hi "), parsed.request)
        assertEquals(listOf("600"), assertIs<SmsParse.Valid>(SmsPolicy.parse(args(listOf(" 600", "600 ")))).request.to)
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

    // --- length (listen-sms S7) -------------------------------------------------------------------

    @Test
    fun `up to three parts fit`() {
        assertEquals(null, SmsPolicy.tooLong("hola", 1))
        assertEquals(null, SmsPolicy.tooLong("mañana quedamos", 3))
    }

    @Test
    fun `four parts say the size, the maximum and what makes it expensive`() {
        val detail = SmsPolicy.tooLong("Quedamos mañana, así 😀 así", 4)!!
        listOf("4 SMS", "3", "459", "201", "í", "😀", "Nothing was sent").forEach { assertTrue(it in detail, "$it in: $detail") }
        assertTrue("ñ" !in detail, detail)
    }

    @Test
    fun `a long text in the basic alphabet names no expensive characters`() {
        val detail = SmsPolicy.tooLong("a".repeat(500), 4)!!
        assertTrue("459" in detail && "201" !in detail, detail)
    }

    @Test
    fun `characters that take two places are named, so the advice is one that fits`() {
        val detail = SmsPolicy.tooLong("a".repeat(440) + "€".repeat(9) + "[", 4)!!
        listOf("459", "count twice", "€", "[").forEach { assertTrue(it in detail, "$it in: $detail") }
        assertTrue("201" !in detail, detail)
    }
}
