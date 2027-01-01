package dev.inaki.app.ui.servers

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.inaki.core.api.UserDevice
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The person's devices on a server (remove-devices S1, S2). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h800dp")
class DevicesScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val phone = UserDevice("me", "Pixel 8", "android", connected = true, current = true)
    private val mac = UserDevice("mac", "Studio", "macos", connected = true)
    private val old = UserDevice("old", "Tablet", lastUsed = "2025-10-03T08:00:00Z")
    private val removed = mutableListOf<String>()
    private var retries = 0

    private fun screen(state: OwnDevicesState) = compose.setContent {
        DevicesScreen(state, "Casa", onBack = {}, onRetry = { retries++ }, onRemove = { removed += it.id })
    }

    @Test fun `each device says what it is and when it was used, and this phone cannot be removed`() {
        screen(OwnDevicesState(listOf(phone, mac, old)))
        listOf("This phone", "macOS, connected", "Last used on October 3, 2025").forEach { compose.onNodeWithText(it).assertExists() }
        compose.onNodeWithContentDescription("Remove Pixel 8").assertDoesNotExist()
    }

    @Test fun `removing one asks first`() {
        screen(OwnDevicesState(listOf(phone, mac, old)))
        compose.onNodeWithContentDescription("Remove Tablet").performClick()
        compose.onNodeWithText("Remove “Tablet”?").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertEquals(emptyList(), removed) }

        compose.onNodeWithContentDescription("Remove Tablet").performClick()
        compose.onNodeWithText("Remove").performClick()
        compose.runOnIdle { assertEquals(listOf("old"), removed) }
    }

    @Test fun `what went wrong is told`() {
        screen(OwnDevicesState(listOf(phone, old), loadFailed = true, notRemoved = old))
        compose.onNodeWithText("“Tablet” could not be removed.").assertExists()
        compose.onNodeWithText("Retry").performClick()
        compose.runOnIdle { assertEquals(1, retries) }
    }
}
