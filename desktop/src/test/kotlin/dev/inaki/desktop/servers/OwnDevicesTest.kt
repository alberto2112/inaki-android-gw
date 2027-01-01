package dev.inaki.desktop.servers

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import dev.inaki.desktop.AppOnServer
import kotlin.test.assertEquals
import org.junit.Test

/** The person's devices on a server, and leaving it (remove-devices S1, S2, S5, S6). */
class OwnDevicesTest : AppOnServer() {
    private val mine = """{"id":"dev1","name":"Studio","platform":"macos","connected":true,"current":true}"""
    private val phone = """{"id":"phone","name":"Pixel 8","platform":"android","connected":true}"""
    private val old = """{"id":"old","name":"Tablet","platform":"android","last_used":"2025-10-03T08:00:00Z"}"""

    private fun count(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().size

    private fun toServers() {
        press("Servers")
        waitFor("Paired as")
    }

    @Test
    fun `an old device is removed from the list once it is confirmed`() {
        server.devices = "$mine,$phone,$old"
        server.removesDevices = true
        openPaired("s1" to server.session("s1", "Groceries"))
        toServers()
        click("Your devices")
        waitFor("Your devices on Home")
        waitFor("Android, connected")
        waitFor("Android, last used on October 3, 2025")
        assertEquals(0, compose.onAllNodes(hasContentDescription("Remove Studio")).fetchSemanticsNodes().size)

        press("Remove Tablet")
        waitFor("It will no longer have access to Home.")
        click("Cancel")
        compose.waitForIdle()
        assertEquals(emptyList(), server.removedDevices)

        press("Remove Tablet")
        click("Remove")
        compose.waitUntil(10_000) { count("Tablet") == 0 }
        assertEquals(listOf("old"), server.removedDevices)
        assertEquals(1, count("Pixel 8"))

        press("Back")
        waitFor("Paired as")
    }

    @Test
    fun `an older server has no such list`() {
        server.devices = "$mine,$phone"
        openPaired("s1" to server.session("s1", "Groceries"))
        toServers()

        assertEquals(0, count("Your devices"))
    }

    @Test
    fun `removing the server unlinks this computer there`() {
        server.removesDevices = true
        openPaired("s1" to server.session("s1", "Groceries"))
        toServers()
        click("Edit server")
        click("Remove server")
        click("Remove")

        waitFor("Add server")
        compose.waitUntil(10_000) { server.removedDevices.isNotEmpty() }
        assertEquals(listOf("dev1"), server.removedDevices)
    }
}
