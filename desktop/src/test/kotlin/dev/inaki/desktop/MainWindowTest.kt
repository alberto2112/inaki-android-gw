package dev.inaki.desktop

import dev.nucleusframework.application.NucleusWindow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class MainWindowTest {
    private val focus = MutableStateFlow(true)
    private val asked = mutableListOf<String>()
    private val system = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(NucleusWindow::class.java)) { _, method, _ ->
        if (method.name == "getFocusFlow") focus else null.also { asked += method.name }
    } as NucleusWindow
    private val window = MainWindow()

    @Test
    fun `it is in sight while it is the one in use and somebody is there`() = runTest(UnconfinedTestDispatcher()) {
        assertFalse(window.inSight.value)
        backgroundScope.launch { window.follow(system) }
        assertTrue(window.inSight.value)

        window.away(true)
        assertFalse(window.inSight.value)
        focus.value = false
        window.away(false)
        assertFalse(window.inSight.value)

        focus.value = true
        assertTrue(window.inSight.value)
    }

    @Test
    fun `closed, it tells and comes back when asked`() = runTest(UnconfinedTestDispatcher()) {
        backgroundScope.launch { window.follow(system) }
        window.onHide = { asked += "told" }

        window.hide()
        assertEquals(listOf("told", "hide"), asked)
        asked.clear()
        window.show("srv" to "trip")

        assertEquals(listOf("show", "setMinimized", "toFront", "requestFocus"), asked)
        assertEquals("srv" to "trip", window.wanted.value)
        window.sessionShown("srv" to "other")
        assertEquals("srv" to "trip", window.wanted.value)
        window.sessionShown("srv" to "trip")
        assertNull(window.wanted.value)
    }
}
