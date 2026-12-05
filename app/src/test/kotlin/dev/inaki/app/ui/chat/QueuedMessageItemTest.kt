package dev.inaki.app.ui.chat

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import dev.inaki.app.R
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class QueuedMessageItemTest {
    @get:Rule
    val compose = createComposeRule()

    private val retry = ApplicationProvider.getApplicationContext<Context>().getString(R.string.chat_retry)

    @Test
    fun `a refused message offers to try again`() {
        var retried = 0
        compose.setContent { QueuedMessageItem("hola", failure = "no_autenticado", onCancel = {}, onRetry = { retried++ }) }

        compose.onNodeWithText(retry).performClick()

        assertEquals(1, retried)
    }

    @Test
    fun `a message still waiting for the network has nothing to try again`() {
        compose.setContent { QueuedMessageItem("hola", failure = null, onCancel = {}, onRetry = {}) }

        compose.onNodeWithText(retry).assertDoesNotExist()
    }
}
