package dev.inaki.app.ui.devicetools

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import dev.inaki.app.devicetools.ConfirmationBroker
import dev.inaki.core.devicetools.SmsConfirmationRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A pending confirmation stays out of a screenshot being taken (capture-tools S4). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ConfirmationHostTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `the next confirmation waits until the screenshot is done`() {
        val broker = ConfirmationBroker()
        val scope = CoroutineScope(Dispatchers.Unconfined)
        scope.launch { broker.confirm(SmsConfirmationRequest(listOf("611"), emptyList(), "hola", null)) }
        val capturing = MutableStateFlow(true)

        compose.setContent { ConfirmationHost(broker, capturing) }
        compose.onNodeWithText("hola").assertDoesNotExist()

        capturing.value = false
        compose.waitForIdle()
        compose.onNodeWithText("hola").assertIsDisplayed()
        scope.cancel()
    }
}
