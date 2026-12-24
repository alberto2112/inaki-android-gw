package dev.inaki.app.ui

import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A conversation leaves sliding to the right, with the Back button and with the Back gesture. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChatExitTransitionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: NavHostController

    @Before
    fun showApp() {
        compose.setContent {
            nav = rememberNavController()
            NavHost(
                nav,
                startDestination = StartRoute,
                popEnterTransition = { popEnter() },
                popExitTransition = { popExit() },
                predictivePopEnterTransition = { gesturePopEnter() },
                predictivePopExitTransition = { gesturePopExit() },
            ) {
                composable<StartRoute> { Text("start screen") }
                composable<MiddleRoute> { Box(Modifier.fillMaxSize().testTag("screen")) }
                composable<ChatRoute> { Box(Modifier.fillMaxSize().testTag("screen")) }
                composable<EphemeralRoute> { Box(Modifier.fillMaxSize().testTag("screen")) }
            }
        }
    }

    private fun open(route: Any) {
        compose.runOnUiThread { nav.navigate(route) }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    private fun bounds() = compose.onNodeWithTag("screen").fetchSemanticsNode().boundsInRoot

    private fun pressBack() {
        compose.runOnUiThread { nav.popBackStack() }
        compose.mainClock.advanceTimeBy(150)
    }

    private fun dragBack() {
        val dispatcher = compose.activity.onBackPressedDispatcher
        compose.runOnUiThread { dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_LEFT)) }
        settle()
        for (progress in listOf(0.25f, 0.5f)) {
            compose.runOnUiThread {
                dispatcher.dispatchOnBackProgressed(BackEventCompat(progress * 200, 0f, progress, BackEventCompat.EDGE_LEFT))
            }
            settle()
        }
    }

    /** Lets the finger's last move reach the transition, which waits for both the looper and a frame. */
    private fun settle() = repeat(3) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
    }

    private fun assertSlidRight(width: Float) {
        val now = bounds()
        assertTrue(now.left > 0f, "not moved: $now")
        assertEquals(width, now.width, "it must slide, not shrink")
        compose.onNodeWithText("start screen").assertIsDisplayed()
    }

    @Test
    fun `back from a conversation slides it to the right`() {
        open(ChatRoute("s", "c", "title"))
        val full = bounds().width
        pressBack()
        assertSlidRight(full)
    }

    @Test
    fun `the back gesture slides a conversation to the right`() {
        open(ChatRoute("s", "c", "title"))
        val full = bounds().width
        dragBack()
        assertSlidRight(full)
    }

    @Test
    fun `the back gesture slides an ephemeral conversation to the right`() {
        open(EphemeralRoute("s", "e"))
        val full = bounds().width
        dragBack()
        assertSlidRight(full)
    }

    @Test
    fun `other screens do not slide`() {
        open(MiddleRoute)
        pressBack()
        assertEquals(0f, bounds().left)
    }

    @Test
    fun `the back gesture still shrinks other screens`() {
        open(MiddleRoute)
        val full = bounds().width
        dragBack()
        val now = bounds()
        assertTrue(now.left > 0f && now.width < full, "not shrunk: $now")
    }
}
