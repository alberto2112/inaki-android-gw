package dev.inaki.app.ui.servers

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextRange
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerResult
import dev.inaki.core.servers.ServerStatus
import dev.inaki.core.tls.Fingerprint
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h800dp")
class ServerFormScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val saved = Server("s1", "Casa", "https://a.example", null, null)
    private val actions = object : ServerActions {
        override suspend fun get(id: String) = saved
        override suspend fun add(alias: String, url: String, port: Int?) = ServerResult.Ok(saved)
        override suspend fun edit(id: String, alias: String, url: String, port: Int?) = ServerResult.Ok(saved)
        override suspend fun pair(id: String, code: String, confirmed: Fingerprint?) = ServerResult.Ok(saved)
        override suspend fun remove(id: String) = Unit
        override suspend fun check(id: String) = ServerStatus.ONLINE
    }
    private lateinit var form: ServerFormViewModel

    private fun open(id: String? = null) {
        form = ServerFormViewModel(id, actions)
        compose.setContent { ServerFormScreen(form, scanOnOpen = false, pairOnOpen = true, onBack = {}, onDone = {}) }
    }

    private val token get() = compose.onNodeWithContentDescription("Registration token")
    private fun code() = compose.runOnIdle { form.state.value.code }

    @Test fun `a token is pasted whole over what was written`() {
        open()
        token.performTextInput("ab")
        token.performTextInput("wxyz-2345")
        assertEquals("WXYZ-2345", code())
        compose.onNodeWithText("Token complete.").assertExists()
    }

    @Test fun `deleting goes from one block to the other`() {
        open()
        token.performTextInput("abcde")
        assertEquals("ABCD-E", code())
        token.performTextReplacement("ABC")
        assertEquals("ABC", code())
        compose.onNodeWithText("3 of 8 characters.").assertExists()
    }

    @Test fun `a tap on a character writes there`() {
        open()
        token.performTextInput("abcdefgh")
        token.performScrollTo()
        // The third character of the second block.
        token.performTouchInput { click(Offset(width * 0.83f, centerY)) }
        compose.waitForIdle()
        token.performTextInput("x")
        assertEquals("ABCD-EFXG", code())
    }

    @Test fun `typing in the middle goes on from there`() {
        open()
        token.performTextInput("abcd")
        token.performTextInputSelection(TextRange(1))
        token.performTextInput("x")
        token.performTextInput("y")
        assertEquals("AXYB-CD", code())
    }

    @Test fun `the text of a QR as the address fills the form`() {
        open()
        compose.onNodeWithText("Address or QR").performTextInput("inaki://pair?token=ABCD-EFGH&addr=https://home.example:8443")
        compose.onNodeWithText("https://home.example").assertExists()
        compose.onNodeWithText("8443").assertExists()
        compose.onNodeWithText("QR code recognized.").assertExists()
    }

    @Test fun `half a token is explained`() {
        open()
        token.performTextInput("abc1")
        compose.onNodeWithText("A token never has a 1 or a 9. See if it is an I, an L or a G.").assertExists()
        compose.onNodeWithText("Save and pair").performScrollTo().performClick()
        compose.onNodeWithText("The token is not complete: it has 8 characters.").assertIsDisplayed()
    }

    @Test fun `a saved server asks for an address, not for a QR`() {
        open("s1")
        compose.onNodeWithText("Address").assertExists()
        compose.onNodeWithText("Address or QR").assertDoesNotExist()
    }
}
