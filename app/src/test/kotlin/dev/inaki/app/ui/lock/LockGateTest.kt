package dev.inaki.app.ui.lock

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LockGateTest {
    @get:Rule
    val compose = createComposeRule()

    private var locked by mutableStateOf(false)
    private var focused = false
    private val field = FocusRequester()

    private fun setContent() {
        compose.setContent {
            LockGate(locked = locked, onUnlock = {}, onLeave = {}) {
                Text("Mensaje privado")
                Box(
                    Modifier
                        .size(10.dp)
                        .focusRequester(field)
                        .onFocusChanged { focused = it.isFocused }
                        .focusable(),
                )
            }
        }
    }

    @Test
    fun `what is under the lock cannot be read by accessibility services`() {
        setContent()
        compose.onNodeWithText("Mensaje privado").assertExists()

        locked = true
        compose.waitForIdle()

        compose.onNodeWithText("Mensaje privado").assertDoesNotExist()
    }

    @Test
    fun `locking takes the focus away from what is under it, and it cannot get it back`() {
        setContent()
        compose.runOnIdle { field.requestFocus() }
        compose.runOnIdle { assertTrue(focused) }

        locked = true
        compose.waitForIdle()
        compose.runOnIdle { assertFalse(focused, "focus left when locking") }

        compose.runOnIdle { field.requestFocus() }
        compose.runOnIdle { assertFalse(focused, "focus refused while locked") }
    }

    @Test
    fun `unlocking gives the content back`() {
        setContent()
        locked = true
        compose.waitForIdle()

        locked = false
        compose.waitForIdle()

        compose.onNodeWithText("Mensaje privado").assertExists()
        compose.runOnIdle { field.requestFocus() }
        compose.runOnIdle { assertTrue(focused) }
    }

    @Test
    fun `where the person was survives a lock and unlock`() {
        var created = 0
        compose.setContent {
            LockGate(locked = locked, onUnlock = {}, onLeave = {}) {
                remember { created++ }
                Text("x")
            }
        }

        locked = true
        compose.waitForIdle()
        locked = false
        compose.waitForIdle()

        assertEquals(1, created)
    }
}
