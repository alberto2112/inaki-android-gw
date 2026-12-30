package dev.inaki.desktop.mac

import com.sun.jna.Pointer
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals

class PresenceTest {
    @Test
    fun `it tells when nobody looks, and when a window leaves full screen`() {
        assumeTrue(onMac)
        val told = mutableListOf<Boolean>()
        var left = 0
        // Opened behind another app, that is told at once.
        Presence.watch(told::add, onFullScreenLeft = { left++ }, inFront = false)
        assertEquals(listOf(true), told)

        post(Presence.center(), Presence.IN_FRONT)
        assertEquals(listOf(true, false), told)
        told.clear()

        post(ObjectiveC.send(Presence.workspace(), "notificationCenter")!!, Presence.SCREENS_OFF)
        post(Presence.center(), Presence.BEHIND)
        post(ObjectiveC.send(Presence.workspace(), "notificationCenter")!!, Presence.SCREENS_ON)
        // One of the two is still so.
        assertEquals(listOf(true, true, true), told)
        post(Presence.center(), Presence.IN_FRONT)
        assertEquals(false, told.last())

        post(Presence.center(), Presence.FULL_SCREEN_LEFT)
        assertEquals(1, left)
    }

    private fun post(center: Pointer, name: String) {
        ObjectiveC.send(center, "postNotificationName:object:", Presence.text(name), null)
    }
}
