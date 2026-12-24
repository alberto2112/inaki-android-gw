package dev.inaki.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertNull

/** Back from a conversation goes to the sessions, and Back again leaves the app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OpenConversationTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: NavHostController

    @Before
    fun showApp() {
        compose.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = SessionsRoute) {
                composable<SessionsRoute> { Text("sessions") }
                composable<MiddleRoute> { Text("middle") }
                composable<ChatRoute> { Text("chat ${it.toRoute<ChatRoute>().sessionId}") }
                composable<EphemeralRoute> { Text("ephemeral") }
            }
        }
    }

    private fun open(route: Any) {
        compose.runOnUiThread { nav.openConversation(route) }
        compose.waitForIdle()
    }

    private fun pressBack() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test
    fun `back goes to the sessions however many conversations were opened`() {
        open(ChatRoute("s", "a"))
        open(ChatRoute("s", "b"))
        open(EphemeralRoute("s", "e"))
        open(ChatRoute("s", "c"))
        compose.onNodeWithText("chat c").assertIsDisplayed()
        pressBack()
        compose.onNodeWithText("sessions").assertIsDisplayed()
    }

    @Test
    fun `back skips the screen the conversation was opened from`() {
        compose.runOnUiThread { nav.navigate(MiddleRoute) }
        open(ChatRoute("s", "a"))
        pressBack()
        compose.onNodeWithText("sessions").assertIsDisplayed()
    }

    @Test
    fun `back from the sessions leaves the app`() {
        open(ChatRoute("s", "a"))
        open(ChatRoute("s", "b"))
        pressBack()
        compose.runOnUiThread { assertNull(nav.previousBackStackEntry, "nothing is left below the sessions") }
    }
}
