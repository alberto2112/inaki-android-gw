package dev.inaki.core.devicetools

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import org.junit.Test
import kotlin.test.assertEquals

/**
 * What the agents read about each tool (client-declared-tools S1). The files are also in the tests
 * of the server, which checks that it takes them whole: a change here goes there too.
 */
class DeviceToolCatalogTest {
    private val json = Json { encodeDefaults = true }

    private fun expected(file: String): JsonArray =
        Json.parseToJsonElement(checkNotNull(javaClass.getResource("/devicetools/$file.json")).readText()).jsonArray

    private fun declared(tools: List<DeviceToolDeclaration>) =
        JsonArray(tools.map { json.encodeToJsonElement(DeviceToolDeclaration.serializer(), it) as JsonObject })

    @Test
    fun `a phone declares its tools with the texts the agents know`() {
        // One by one: a whole list that differs says little.
        declared(DeviceToolCatalog.phone).zip(expected("toolset_android")).forEach { (ours, theirs) -> assertEquals(theirs, ours) }
        assertEquals(expected("toolset_android"), declared(DeviceToolCatalog.phone))
    }

    @Test
    fun `a computer declares only the command`() {
        assertEquals(expected("toolset_computer"), declared(DeviceToolCatalog.computer))
    }

    @Test
    fun `every tool is declared by one kind of device`() {
        val names = (DeviceToolCatalog.phone + DeviceToolCatalog.computer).map { it.name }

        assertEquals(DeviceTool.entries.map { it.wire }.sorted(), names.sorted())
    }
}
