package dev.inaki.desktop.chat

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import dev.inaki.desktop.AppOnServer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The devices a conversation uses besides this computer (client-declared-tools S5). */
@OptIn(ExperimentalTestApi::class)
class DevicesTest : AppOnServer() {
    private val mac = """{"id":"dev1","name":"Mac","platform":"macos","connected":true,"current":true,"tools":[]}"""
    private val phone = """{"id":"phone","name":"Pixel 8","platform":"android","connected":true,"current":false,"tools":["get_location","listen_sms","send_sms","fridge_door"]}"""
    private val studio = """{"id":"studio","name":"Studio","platform":"linux","connected":false,"current":false,"tools":["run_on_user_computer"]}"""
    private val tablet = """{"id":"tablet","name":"Tablet","platform":null,"connected":false,"current":false,"tools":[]}"""

    private fun openTrip() {
        openPaired("s1" to server.session("s1", "Trip"), "s2" to server.session("s2", "Work"))
        waitFor("Trip")
        click("Trip")
        waitFor("Write to start")
    }

    private fun row(name: String) = compose.onNode(hasText(name))

    private fun goneText(text: String) = compose.waitUntil(10_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isEmpty() }

    @Test
    fun `another device is chosen for one conversation, and it stays in sight`() {
        server.devices = listOf(mac, phone, studio, tablet).joinToString()
        openTrip()

        press("Other devices")
        waitFor("Always in use in this chat")
        waitFor("Android, connected. Location, SMS, fridge door")
        waitFor("Linux, not connected. Commands")
        waitFor("Gives Atlas no tools. They are turned on in its app.")
        row("Tablet").assertIsNotEnabled()
        row("Pixel 8").assertIsOff()
        click("Pixel 8")
        waitFor("Also using: Pixel 8")
        click("Studio")
        waitFor("Also using: Pixel 8, Studio")
        row("Studio").assertIsOn()
        compose.waitUntil(10_000) { server.chosenDevices["s1"]?.toSet() == setOf("phone", "studio") }
        click("Pixel 8")
        compose.waitUntil(10_000) { server.chosenDevices["s1"] == listOf("studio") }
    }

    @Test
    fun `what other operators share can be chosen, and says whose it is`() {
        server.devices = mac
        server.sharedDevices = """{"id":"px","name":"Pixel","platform":"android","connected":true,"tools":["get_location"],"owner":{"id":"ana","name":"Ana"}}"""
        openTrip()

        waitForButton("Other devices")
        press("Other devices")
        waitFor("Shared by other operators")
        waitFor("Pixel (Ana)")
        click("Pixel (Ana)")
        waitFor("Also using: Pixel (Ana)")
        compose.waitUntil(10_000) { server.chosenDevices["s1"] == listOf("px") }
    }

    @Test
    fun `what was chosen on another device shows, and only in its conversation`() {
        server.devices = listOf(mac, phone).joinToString()
        server.chosenDevices["s1"] = listOf("phone")
        openTrip()
        waitFor("Also using: Pixel 8")

        click("Work")
        goneText("Also using")
        waitForButton("Other devices")
    }

    @Test
    fun `with no other device, or a server that does not tell them, there is nothing to choose`() {
        server.devices = mac
        openTrip()
        compose.waitUntil(10_000) { "/v1/devices" in server.answered }
        compose.waitForIdle()

        assertTrue(compose.onAllNodes(hasContentDescription("Other devices")).fetchSemanticsNodes().isEmpty())
        assertTrue(server.requests.none { it.url.encodedPath == "/v1/sessions/s1/devices" })
    }

    @Test
    fun `in an ephemeral the choice stays here and goes with what is written`() {
        server.devices = listOf(mac, phone).joinToString()
        openPaired()
        press("New ephemeral session")
        waitForButton("Other devices")
        press("Other devices")
        waitFor("Pixel 8")
        click("Pixel 8")
        waitFor("Also using: Pixel 8")
        // A click anywhere else closes the list.
        compose.onAllNodes(isRoot())[0].performMouseInput { click(Offset(400f, 200f)) }
        goneText("Always in use in this chat")

        compose.onNode(hasSetTextAction()).performTextInput("Where is it")
        click("Send")
        compose.waitUntil(10_000) { server.turns.size == 1 }
        assertTrue("\"device_ids\":[\"phone\"]" in server.turns.single())
        assertEquals(emptyMap(), server.chosenDevices.toMap())

        server.answerTurn("Where is it", "At home", title = "Keys")
        waitFor("At home")
        restart()
        click("Ephemeral")
        click("Keys")
        waitFor("Also using: Pixel 8")
    }
}
