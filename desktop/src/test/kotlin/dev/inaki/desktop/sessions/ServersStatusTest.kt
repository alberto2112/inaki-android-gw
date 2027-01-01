package dev.inaki.desktop.sessions

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import dev.inaki.app.ui.sessions.OverallStatus
import dev.inaki.desktop.InakiTheme
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import org.junit.Rule

/** How the servers are, told by the button that goes to them. */
class ServersStatusTest {
    @get:Rule
    val compose = createComposeRule()
    private val locale = Locale.getDefault()

    @BeforeTest
    fun english() = Locale.setDefault(Locale.ENGLISH)

    @AfterTest
    fun back() = Locale.setDefault(locale)

    private fun assertTold(status: OverallStatus, away: List<String>, told: String) {
        compose.setContent { InakiTheme { ServersButton(status, away, onClick = {}) } }
        compose.onNode(hasContentDescription("Servers") and hasContentDescription(told)).assertIsDisplayed()
    }

    @Test
    fun connected() = assertTold(OverallStatus.CONNECTED, emptyList(), "Connected")

    @Test
    fun `with some of them away it says which`() = assertTold(OverallStatus.CONNECTED, listOf("Home", "Office"), "Connected · No connection to Home, Office.")

    @Test
    fun checking() = assertTold(OverallStatus.CHECKING, emptyList(), "Checking…")

    @Test
    fun `with none there it is enough to say so`() = assertTold(OverallStatus.OFFLINE, listOf("Home"), "Offline")

    @Test
    fun `needing the person goes before one being away`() = assertTold(OverallStatus.ATTENTION, listOf("Home"), "Needs attention")

    @Test
    fun `not paired`() = assertTold(OverallStatus.UNPAIRED, emptyList(), "Not paired")
}
