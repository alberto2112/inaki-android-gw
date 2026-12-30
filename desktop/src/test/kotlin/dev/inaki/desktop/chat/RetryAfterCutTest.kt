package dev.inaki.desktop.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals

class RetryAfterCutTest {
    @get:Rule
    val compose = createComposeRule()

    private var online by mutableStateOf(true)
    private var missing by mutableStateOf(false)
    private var attempt by mutableStateOf(0)

    private fun change(change: () -> Unit) {
        change()
        compose.waitForIdle()
    }

    @Test
    fun `what was missing or on its way at a cut is asked for once it is over`() {
        compose.setContent { RetryAfterCut(online, missing, attempt) { missing = false; attempt += 1 } }
        change { missing = true }
        assertEquals(0, attempt, "it failed with the server there")
        change { online = false }
        change { online = true }
        assertEquals(1, attempt)

        change { online = false }
        change { online = true }
        assertEquals(1, attempt, "it is still on its way")
        change { missing = true }
        assertEquals(2, attempt)
        change { missing = true }
        assertEquals(2, attempt, "it failed with the server there")
    }
}
