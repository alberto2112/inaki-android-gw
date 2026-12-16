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
    @Before fun setMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After fun resetMain() = Dispatchers.resetMain()

    private val store = FakeAutoPlayStore()
    private val background = MutableStateFlow(false)
    private var now = 1_000_000L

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
}
