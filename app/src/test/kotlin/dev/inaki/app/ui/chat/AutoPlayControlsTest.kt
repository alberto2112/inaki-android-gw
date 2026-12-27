package dev.inaki.app.ui.chat

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import dev.inaki.core.devicetools.ListenedSession
import dev.inaki.core.devicetools.SmsSubscription
import java.time.Instant

/** The chat's auto-play switch in its menu (audio-autoplay S1), its strip (S2) and the background offer (S5). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AutoPlayControlsTest {
    @get:Rule
    val compose = createComposeRule()

    private fun menu(on: Boolean, onAutoPlay: () -> Unit = {}) = compose.setContent {
        MaterialTheme {
            ChatMenu(
                onRename = {},
                onInstructions = {},
                onMarkUnread = {},
                onDelete = {},
                autoPlay = on,
                onAutoPlay = onAutoPlay,
            )
        }
    }

    @Test
    fun `auto-play is the menu's first item, with its switch, before the others`() {
        menu(on = false)
        compose.onNodeWithContentDescription("More options").performClick()

        val autoPlay = compose.onNodeWithText("Auto-play").assertIsOff().getUnclippedBoundsInRoot()
        val rename = compose.onNodeWithText("Rename session").getUnclippedBoundsInRoot()
        assertTrue(autoPlay.top < rename.top)
        compose.onNodeWithText("Session instructions").assertExists()
        compose.onNodeWithText("Mark as unread").assertExists()
        compose.onNodeWithText("Delete session").assertExists()
    }

    @Test
    fun `the menu's switch shows it on, and tapping it closes the menu and toggles`() {
        var toggled = 0
        menu(on = true) { toggled++ }
        compose.onNodeWithContentDescription("More options").performClick()

        compose.onNodeWithText("Auto-play").assertIsOn().performClick()

        assertEquals(1, toggled)
        compose.onNodeWithText("Rename session").assertDoesNotExist()
    }

    @Test
    fun `the strip says how many minutes are left and turns auto-play off`() {
        var off = 0
        compose.setContent { MaterialTheme { AutoPlayStrip(minutesLeft = 6, onTurnOff = { off++ }) } }

        compose.onNodeWithText("Automatic audio replies · 6 min left").assertExists()
        compose.onNodeWithText("Turn off").performClick()

        assertEquals(1, off)
    }

    @Test
    fun `once the window ran out the strip says it is paused until the next message`() {
        compose.setContent { MaterialTheme { AutoPlayStrip(minutesLeft = 0, onTurnOff = {}) } }

        compose.onNodeWithText("Automatic audio replies · paused until your next message").assertExists()
    }

    @Test
    fun `the offer explains background mode and each choice answers it`() {
        var onlyInApp = 0
        var background = 0
        compose.setContent {
            MaterialTheme {
                BackgroundOfferDialog(onOnlyInApp = { onlyInApp++ }, onBackground = { background++ }, onDismiss = {})
            }
        }

        compose.onNodeWithText("Listen with the screen locked?").assertExists()
        compose.onNodeWithText(
            "For replies to play with the screen locked, Inaki has to run in the background. You will see a permanent notification.",
        ).assertExists()
        compose.onNodeWithText("Only with the app open").performClick()
        compose.onNodeWithText("Turn on").performClick()

        assertEquals(1, onlyInApp)
        assertEquals(1, background)
    }

    @Test
    fun `a session with an SMS subscription can renew it, also when it is over`() {
        val sub = SmsSubscription("srv", "s1", "dev", "Dev", "600", "Isabelle", "x", 24, Instant.EPOCH)
        var renewed = 0
        compose.setContent {
            ChatMenu(onRename = {}, onInstructions = {}, onMarkUnread = {}, onDelete = {}, sms = ListenedSession(sub, active = false), onRenewSms = { renewed++ })
        }
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Ended", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Renew subscription", useUnmergedTree = true).performClick()
        assertEquals(1, renewed)
    }

    @Test
    fun `a session without a subscription has nothing to renew`() {
        menu(on = false)
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Renew subscription", useUnmergedTree = true).assertDoesNotExist()
    }
}
