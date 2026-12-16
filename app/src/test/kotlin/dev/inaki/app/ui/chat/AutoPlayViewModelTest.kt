package dev.inaki.app.ui.chat

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The chat's auto-play switch (audio-autoplay S1) and the background mode offered with it (S5). */
class AutoPlayViewModelTest {
    private val main = UnconfinedTestDispatcher()

    @Before fun setMain() = Dispatchers.setMain(main)

    @After fun resetMain() = Dispatchers.resetMain()

    private val store = FakeAutoPlayStore()
    private val background = MutableStateFlow(false)
    /** The clock follows the test's virtual time. */
    private val now get() = 1_000_000L + main.scheduler.currentTime

    private fun advanceMinutes(minutes: Double) {
        main.scheduler.advanceTimeBy((minutes * 60_000).toLong())
        main.scheduler.runCurrent()
    }

    private fun viewModel() = AutoPlayViewModel(
        serverId = "srv",
        sessionId = "s1",
        store = store,
        background = background,
        enableBackground = { background.value = true },
        clock = { now },
    )

    @Test
    fun `a session starts with auto-play off`() {
        val model = viewModel()

        assertFalse(model.state.value.on)
        assertFalse(model.state.value.offering)
    }

    @Test
    fun `with background mode on, the switch turns auto-play on at once`() {
        background.value = true
        val model = viewModel()

        model.toggle()

        assertTrue(model.state.value.on)
        assertFalse(model.state.value.offering)
        assertEquals(mapOf("srv/s1" to now), store.opened.value)
    }

    @Test
    fun `with background mode off, the switch offers it first and changes nothing yet`() {
        val model = viewModel()

        model.toggle()

        assertTrue(model.state.value.offering)
        assertFalse(model.state.value.on)
        assertEquals(emptyMap(), store.opened.value)
    }

    @Test
    fun `only with the app open turns auto-play on and leaves background mode off`() {
        val model = viewModel()
        model.toggle()

        model.playOnlyInApp()

        assertTrue(model.state.value.on)
        assertFalse(model.state.value.offering)
        assertFalse(background.value)
    }

    @Test
    fun `turning background mode on from the offer turns both on`() {
        val model = viewModel()
        model.toggle()

        model.playInBackground()

        assertTrue(model.state.value.on)
        assertFalse(model.state.value.offering)
        assertTrue(background.value)
    }

    @Test
    fun `dismissing the offer changes nothing`() {
        val model = viewModel()
        model.toggle()

        model.dismissOffer()

        assertFalse(model.state.value.on)
        assertFalse(model.state.value.offering)
        assertFalse(background.value)
        assertEquals(emptyMap(), store.opened.value)
    }

    @Test
    fun `the switch and the strip's button turn auto-play off`() {
        background.value = true
        store.opened.value = mapOf("srv/s1" to now, "srv/s2" to now)
        val model = viewModel()
        assertTrue(model.state.value.on)

        model.toggle()
        assertFalse(model.state.value.on)

        model.toggle()
        model.turnOff()
        assertFalse(model.state.value.on)
        // Another session keeps its own.
        assertEquals(mapOf("srv/s2" to now), store.opened.value)
    }

    @Test
    fun `the window counts down by minutes, also with the chat open, and pauses at zero`() {
        background.value = true
        val model = viewModel()
        model.toggle()
        assertEquals(7, model.state.value.minutesLeft)

        advanceMinutes(0.5)
        assertEquals(7, model.state.value.minutesLeft)
        advanceMinutes(0.5)
        assertEquals(6, model.state.value.minutesLeft)
        advanceMinutes(5.5)
        assertEquals(1, model.state.value.minutesLeft)
        advanceMinutes(0.5)
        assertEquals(0, model.state.value.minutesLeft)
        assertTrue(model.state.value.on)
    }

    @Test
    fun `a message sent opens the window again`() {
        background.value = true
        val model = viewModel()
        model.toggle()
        advanceMinutes(9.0)
        assertEquals(0, model.state.value.minutesLeft)

        model.messageSent()

        assertEquals(7, model.state.value.minutesLeft)
        assertEquals(mapOf("srv/s1" to now), store.opened.value)
        advanceMinutes(2.0)
        assertEquals(5, model.state.value.minutesLeft)
    }

    @Test
    fun `a message sent with auto-play off opens nothing`() {
        val model = viewModel()

        model.messageSent()

        assertFalse(model.state.value.on)
        assertEquals(emptyMap(), store.opened.value)
    }
}
