package dev.inaki.desktop.artifacts

import com.sun.jna.Callback
import com.sun.jna.Pointer
import dev.inaki.desktop.mac.ObjectiveC
import dev.inaki.desktop.mac.onMac
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** Only the pieces: that a real page is refused has to be seen in the app. */
class PageGuardTest {
    private interface Decision : Callback {
        fun invoke(block: Pointer, decision: Long)
    }

    @Before
    fun `only on the Mac`() = assumeTrue(onMac)

    @Test
    fun `whoever asks for the microphone or the camera is refused`() {
        val decisions = mutableListOf<Long>()
        val answer = ObjectiveC.blockOf(object : Decision {
            override fun invoke(block: Pointer, decision: Long) {
                decisions += decision
            }
        })
        for (kind in 0L..2L) ObjectiveC.send(PageGuard.delegate, PageGuard.ASKED, null, null, null, kind, answer)
        assertEquals(List(3) { PageGuard.DENY }, decisions)
    }

    @Test
    fun `every web view is given the guard, and only once`() {
        // Also when somebody gives it another one of the kind that answers.
        val methods = listOf("setNavigationDelegate:", "setUIDelegate:")
        val before = methods.map(::code)
        PageGuard.install()
        val after = methods.map(::code)
        methods.indices.forEach { assertNotEquals(before[it], after[it], methods[it]) }
        PageGuard.install()
        assertEquals(after, methods.map(::code))
    }

    private fun code(method: String): Pointer = ObjectiveC.function("class_getMethodImplementation")
        .invokePointer(arrayOf(ObjectiveC.type("WebKit", "WKWebView"), ObjectiveC.selector(method)))
}
