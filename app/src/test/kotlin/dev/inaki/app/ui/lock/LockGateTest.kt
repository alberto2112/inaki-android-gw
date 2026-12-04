package dev.inaki.app.ui.lock

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.inaki.app.R
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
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

    private lateinit var focusManager: FocusManager

    private fun setContent() {
        compose.setContent {
            focusManager = LocalFocusManager.current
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

    @Test
    fun `a keyboard cannot move the focus under the lock`() {
        setContent()
        locked = true
        compose.waitForIdle()

        listOf(FocusDirection.Next, FocusDirection.Next, FocusDirection.Down, FocusDirection.Previous).forEach { direction ->
            compose.runOnIdle { focusManager.moveFocus(direction) }
            compose.runOnIdle { assertFalse(focused, "focus moved under the lock with $direction") }
        }
    }

    @Test
    fun `until the settings are known it only covers, and asks nothing`() {
        val unlockLabel = ApplicationProvider.getApplicationContext<Context>().getString(R.string.lock_unlock)
        var askable by mutableStateOf(false)
        var asked = 0
        compose.setContent {
            LockGate(locked = true, onUnlock = {}, onLeave = {}, onShown = { asked++ }, askable = askable) {
                Text("Mensaje privado")
            }
        }

        compose.onNodeWithText(unlockLabel).assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, asked) }

        askable = true
        compose.waitForIdle()

        compose.onNodeWithText(unlockLabel).assertExists()
        compose.runOnIdle { assertEquals(1, asked) }
    }
}
