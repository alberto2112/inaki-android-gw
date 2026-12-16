package dev.inaki.app.ui.chat

import dev.inaki.app.ui.settings.DeviceToolPermissions
import dev.inaki.core.devicetools.DeviceToolSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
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
    private val settings = MutableStateFlow(DeviceToolSettings())
    /** "Funcionar en segundo plano". */
    private var background: Boolean
        get() = settings.value.background
        set(value) = settings.update { it.copy(background = value) }
    /** The clock follows the test's virtual time. */
    private val now get() = 1_000_000L + main.scheduler.currentTime

    private fun advanceMinutes(minutes: Double) {
        main.scheduler.advanceTimeBy((minutes * 60_000).toLong())
        main.scheduler.runCurrent()
    }

    private fun viewModel(sdk: Int = 34) = AutoPlayViewModel(
        serverId = "srv",
        sessionId = "s1",
        store = store,
        settings = settings,
        enableBackground = { background = true },
        permissions = DeviceToolPermissions(sdk),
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
        background = true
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
        assertFalse(background)
    }

    @Test
    fun `turning background mode on from the offer asks the notifications first, like the Settings switch`() {
        val model = viewModel()
        model.toggle()

        model.playInBackground()

        assertFalse(model.state.value.offering)
        assertEquals(listOf(NOTIFICATIONS), model.state.value.asking)
        assertFalse(model.state.value.on)
        assertFalse(background)

        model.permissionsAnswered(setOf(NOTIFICATIONS))

        assertEquals(null, model.state.value.asking)
        assertTrue(model.state.value.on)
        assertTrue(background)
        assertFalse(model.state.value.locationNote)
    }

    @Test
    fun `with the notifications refused background mode stays off and auto-play plays only with the app open`() {
        val model = viewModel()
        model.toggle()
        model.playInBackground()

        model.permissionsAnswered(emptySet())

        assertFalse(background)
        assertTrue(model.state.value.on)
        assertEquals(null, model.state.value.asking)
    }

    @Test
    fun `with get location on, background location is asked after the notifications and its refusal shows the location note`() {
        settings.update { it.copy(getLocation = true) }
        val model = viewModel()
        model.toggle()
        model.playInBackground()
        model.permissionsAnswered(setOf(NOTIFICATIONS))

        assertEquals(listOf(BACKGROUND_LOCATION), model.state.value.asking)
        assertFalse(background)

        model.permissionsAnswered(emptySet())

        assertTrue(background)
        assertTrue(model.state.value.on)
        assertTrue(model.state.value.locationNote)

        model.dismissLocationNote()
        assertFalse(model.state.value.locationNote)
    }

    @Test
    fun `before Android 13 with get location off there is nothing to ask and both turn on at once`() {
        val model = viewModel(sdk = 32)
        model.toggle()

        model.playInBackground()

        assertEquals(null, model.state.value.asking)
        assertTrue(model.state.value.on)
        assertTrue(background)
    }

    @Test
    fun `dismissing the offer changes nothing`() {
        val model = viewModel()
        model.toggle()

        model.dismissOffer()

        assertFalse(model.state.value.on)
        assertFalse(model.state.value.offering)
        assertFalse(background)
        assertEquals(emptyMap(), store.opened.value)
    }

    @Test
    fun `the switch and the strip's button turn auto-play off`() {
        background = true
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
        background = true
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
        background = true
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

    private companion object {
        const val NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"
        const val BACKGROUND_LOCATION = "android.permission.ACCESS_BACKGROUND_LOCATION"
    }
}
