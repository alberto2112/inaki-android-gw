package dev.inaki.app.ui.chat

import dev.inaki.core.api.UserDevice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

/** Choosing the devices of a chat (client-declared-tools S5). */
@OptIn(ExperimentalCoroutinesApi::class)
class DeviceChoiceTest {
    private val mac = UserDevice("mac", "Mac", "macos", connected = true, current = true, tools = listOf("run_on_user_computer"))
    private val phone = UserDevice("phone", "Pixel", "android", connected = true, tools = listOf("get_location"))
    private val studio = UserDevice("studio", "Studio", "linux", tools = listOf("run_on_user_computer"))
    private val tablet = UserDevice("tablet", "Tablet", "android")

    private class Source(var all: List<UserDevice>?, var kept: Set<String>?) : ChatDevicesSource {
        val sent = mutableListOf<Set<String>>()
        var refuses = false
        var asked = 0

        /** Holds the next answers to a change until it completes. */
        var gate: CompletableDeferred<Unit>? = null
        override suspend fun devices() = all
        override suspend fun chosenDevices() = kept.also { asked++ }
        override suspend fun chooseDevices(ids: Set<String>): Set<String>? {
            sent += ids
            gate?.await()
            if (refuses) return null
            return ids.also { kept = it }
        }
    }

    private val source = Source(listOf(mac, phone, studio, tablet), emptySet())
    private var failures = 0

    private fun TestScope.choice() = DeviceChoice(source, backgroundScope) { failures++ }.also { it.refresh() }
    private suspend fun DeviceChoice.now() = devices.first()
    private fun check(block: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher()) { block() }

    @Test
    fun `it starts with what the server has, and a choice replaces it whole`() = check {
        source.kept = setOf("phone")
        val choice = choice()
        assertEquals(ChatDevices(listOf(mac, phone, studio, tablet), setOf("phone")), choice.now())

        choice.choose("studio", true)
        choice.choose("phone", false)

        assertEquals(listOf(setOf("phone", "studio"), setOf("studio")), source.sent)
        assertEquals(listOf(studio), choice.now().using)
        assertEquals(0, failures)
    }

    @Test
    fun `with only this device nothing more is asked`() = check {
        source.all = listOf(mac)

        assertTrue(choice().now().others.isEmpty())
        assertEquals(0, source.asked)
    }

    @Test
    fun `what is ticked shows at once, and goes back when it is refused`() = check {
        val choice = choice()
        val gate = CompletableDeferred<Unit>()
        source.gate = gate
        source.refuses = true

        choice.choose("phone", true)
        assertEquals(setOf("phone"), choice.chosen)

        gate.complete(Unit)
        assertEquals(emptySet(), choice.chosen)
        assertEquals(1, failures)
    }

    @Test
    fun `what is ticked while another change is on its way goes after it, and a refresh does not undo it`() = check {
        val choice = choice()
        val gate = CompletableDeferred<Unit>()
        source.gate = gate

        choice.choose("phone", true)
        choice.choose("studio", true)
        choice.refresh()
        assertEquals(setOf("phone", "studio"), choice.chosen)
        assertEquals(listOf(setOf("phone")), source.sent.map { it - "studio" }.distinct())

        gate.complete(Unit)
        assertEquals(setOf("phone", "studio"), choice.chosen)
        assertEquals(setOf("phone", "studio"), source.kept)
    }

    /** Sending only what was ticked here would drop the phone. */
    @Test
    fun `a choice made before the kept one is known is added to it`() = check {
        source.kept = null
        val choice = choice()
        source.kept = setOf("phone")

        choice.choose("studio", true)

        assertEquals(setOf("phone", "studio"), source.kept)
    }

    @Test
    fun `without connection nothing is sent and the choice stays as it was`() = check {
        source.kept = null
        val choice = choice()

        choice.choose("studio", true)

        assertEquals(emptyList(), source.sent)
        assertEquals(emptySet(), choice.chosen)
        assertEquals(1, failures)
    }

    @Test
    fun `a device that grants nothing cannot be added, only taken out, and is not in use`() {
        val devices = ChatDevices(listOf(mac, phone, tablet), setOf("phone"))
        assertEquals(listOf(phone, tablet), devices.others)
        assertFalse(devices.canChange(tablet))
        assertFalse(devices.canChange(mac))
        assertTrue(devices.canChange(phone))

        val left = devices.copy(chosen = setOf("phone", "tablet"))
        assertTrue(left.canChange(tablet))
        assertEquals(listOf(phone), left.using)
    }

    @Test
    fun `each system has its name, also one this app does not know`() {
        val names = listOf("android", "macos", "linux", "windows", "fridge", null).map { UserDevice("x", "x", it).system }
        assertEquals(listOf("Android", "macOS", "Linux", "Windows", "Fridge", null), names)
    }
}
