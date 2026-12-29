package dev.inaki.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import kotlinx.serialization.Serializable
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@Serializable
internal data object StartRoute

@Serializable
internal data object MiddleRoute

@Serializable
internal data object TopRoute

/** Leaving a screen with its Back button, pressed more than once while the screen is still fading out. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LeaveScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var nav: NavHostController

    @Before
    fun showApp() {
        compose.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = StartRoute) {
                composable<StartRoute> { entry ->
                    Column {
                        Text("start screen")
                        TextButton(onClick = { nav.leave(entry) }) { Text("back from start") }
                    }
                }
                composable<MiddleRoute> { entry ->
                    Column {
                        Text("middle screen")
                        TextButton(onClick = { nav.leave(entry) }) { Text("back from middle") }
                    }
                }
                composable<TopRoute> { entry ->
                    TextButton(onClick = { nav.leave(entry) }) { Text("back from top") }
                }
            }
        }
    }

    private fun open(route: Any) {
        compose.runOnUiThread { nav.navigate(route) }
    }

    /** Presses [button] [times] times a frame apart, so every press lands before the transition ends. */
    private fun pressQuickly(button: String, times: Int) {
        compose.mainClock.autoAdvance = false
        repeat(times) {
            compose.onNodeWithText(button).performClick()
            compose.mainClock.advanceTimeByFrame()
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
    }

    @Test
    fun `one press goes back to the previous screen`() {
        open(MiddleRoute)
        compose.waitForIdle()
        pressQuickly("back from middle", times = 1)
        compose.onNodeWithText("start screen").assertIsDisplayed()
    }

    @Test
    fun `several quick presses do not leave a blank screen`() {
        open(MiddleRoute)
        compose.waitForIdle()
        pressQuickly("back from middle", times = 3)
        compose.onNodeWithText("start screen").assertIsDisplayed()
    }

    @Test
    fun `several quick presses go back one screen only`() {
        open(MiddleRoute)
        compose.waitForIdle()
        open(TopRoute)
        compose.waitForIdle()
        pressQuickly("back from top", times = 2)
        compose.onNodeWithText("middle screen").assertIsDisplayed()
    }

    @Test
    fun `the first screen stays when it is asked to leave`() {
        pressQuickly("back from start", times = 1)
        compose.onNodeWithText("start screen").assertIsDisplayed()
        assertEquals(true, compose.runOnUiThread { nav.currentDestination?.hasRoute<StartRoute>() })
    }

    @Test
    fun `a press while the screen is still fading in goes back`() {
        compose.mainClock.autoAdvance = false
        open(MiddleRoute)
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        pressQuickly("back from middle", times = 1)
        compose.onNodeWithText("start screen").assertIsDisplayed()
        compose.onNodeWithText("middle screen").assertDoesNotExist()
    }
}
