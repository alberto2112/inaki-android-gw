package dev.inaki.app.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.inaki.core.api.UserDevice
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** The devices a chat uses besides this phone (client-declared-tools S5). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DevicesSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private val here = UserDevice("here", "Pixel", "android", connected = true, current = true)
    private val mac = UserDevice("mac", "MacBook", "macos", connected = true, tools = listOf("run_on_user_computer"))
    private val old = UserDevice("old", "Old phone", "android", tools = listOf("get_location", "listen_sms", "send_sms", "fridge_door"))
    private val tablet = UserDevice("tablet", "Tablet")

    @Test
    fun `each device says what it is and what it gives the agent, and only one that gives something can be chosen`() {
        var devices by mutableStateOf(ChatDevices(listOf(here, mac, old, tablet), setOf("old")))
        val asked = mutableListOf<Pair<String, Boolean>>()
        compose.setContent {
            MaterialTheme {
                DevicesList(devices, "Atlas", onChoose = { id, use ->
                    asked += id to use
                    devices = devices.copy(chosen = if (use) devices.chosen + id else devices.chosen - id)
                })
            }
        }

        compose.onNodeWithText("This phone").assertExists()
        compose.onNodeWithText("Always in use in this chat").assertExists()
        compose.onNodeWithText("macOS, connected. Commands").assertExists()
        compose.onNodeWithText("Android, not connected. Location, SMS, fridge door").assertExists()
        compose.onNodeWithText("Gives Atlas no tools. They are turned on in its app.").assertExists()
        compose.onNodeWithText("Tablet").assertIsNotEnabled()

        compose.onNodeWithText("MacBook").assertIsOff().performClick().assertIsOn()
        compose.onNodeWithText("Old phone").assertIsOn().performClick().assertIsOff()
        assertEquals(listOf("mac" to true, "old" to false), asked)
    }

    @Test
    fun `what other operators share goes apart and says whose it is`() {
        val theirs = UserDevice("px", "Pixel", "android", connected = true, tools = listOf("get_location"), owner = UserDevice.Owner("ana", "Ana"))
        var devices by mutableStateOf(ChatDevices(listOf(here, mac)))
        compose.setContent {
            MaterialTheme {
                Column {
                    DevicesList(devices, "Atlas", onChoose = { id, _ -> devices = devices.copy(chosen = setOf(id)) })
                    DevicesInUse(devices, onOpen = {})
                }
            }
        }
        compose.onNodeWithText("Shared by other operators").assertDoesNotExist()

        devices = ChatDevices(listOf(here, theirs))
        compose.onNodeWithText("Shared by other operators").assertExists()
        compose.onNodeWithText("Pixel (Ana)").assertIsOff().performClick().assertIsOn()
        compose.onNodeWithText("Also using: Pixel (Ana)").assertExists()
    }

    @Test
    fun `the line over the box names the ones in use and opens the list`() {
        var devices by mutableStateOf(ChatDevices(listOf(here, mac, old, tablet)))
        var opened = 0
        compose.setContent { MaterialTheme { DevicesInUse(devices, onOpen = { opened++ }) } }
        compose.onNodeWithText("Also using", substring = true).assertDoesNotExist()

        devices = devices.copy(chosen = setOf("mac", "old", "tablet"))
        compose.onNodeWithText("Also using: MacBook, Old phone").performClick()

        assertEquals(1, opened)
    }

    @Test
    fun `the chat menu has the devices only when there is another one`() {
        var opened = 0
        var other by mutableStateOf(false)
        compose.setContent {
            MaterialTheme { ChatMenu({}, {}, {}, {}, onDevices = { opened++; Unit }.takeIf { other }) }
        }
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Session instructions").assertExists()
        compose.onNodeWithText("Other devices").assertDoesNotExist()

        other = true
        compose.onNodeWithText("Other devices").performClick()
        assertEquals(1, opened)
        compose.onNodeWithText("Session instructions").assertDoesNotExist()
    }
}
