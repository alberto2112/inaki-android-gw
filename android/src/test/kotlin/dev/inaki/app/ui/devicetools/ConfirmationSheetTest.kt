package dev.inaki.app.ui.devicetools

import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import dev.inaki.app.devicetools.PendingConfirmation
import dev.inaki.core.devicetools.CallAgent
import dev.inaki.core.devicetools.DeviceConfirmationRequest
import dev.inaki.core.devicetools.ListenSmsConfirmationRequest
import dev.inaki.core.devicetools.SmsConfirmationRequest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The two buttons of a confirmation are always whole on screen, however long what is asked. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h700dp")
class ConfirmationSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private fun buttonsFit(request: DeviceConfirmationRequest) {
        var allowed = 0
        compose.setContent { ConfirmationSheet(PendingConfirmation(1, request), onAllow = { allowed++ }, onReject = {}) }
        compose.waitForIdle()
        val button = compose.onNodeWithText(if (request is SmsConfirmationRequest) "Send" else "Allow")
        val bottom = button.getUnclippedBoundsInRoot().bottom
        assertTrue(bottom <= 700.dp, "the button ends at $bottom")
        button.performClick()
        assertEquals(1, allowed)
    }

    private fun listen(purpose: String) = ListenSmsConfirmationRequest("+34600", "Isabelle", purpose, 24, null, agent = CallAgent("dev", "Dev"))

    @Test
    fun `with a purpose of a few lines`() = buttonsFit(listen("agree on a time for dinner ".repeat(6)))

    @Test
    fun `with the longest purpose`() = buttonsFit(listen("dinner on Friday ".repeat(29)))

    @Test
    fun `with a long SMS`() =
        buttonsFit(SmsConfirmationRequest(List(12) { "+3460000000$it" }, emptyList(), "word ".repeat(91), null, null, null))
}
