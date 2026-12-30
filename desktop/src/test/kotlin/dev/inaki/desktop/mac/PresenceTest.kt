package dev.inaki.desktop.mac

import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals

class PresenceTest {
    @Test
    fun `the screen going off and on is told`() {
        assumeTrue(onMac)
        val told = mutableListOf<Boolean>()
        Presence.watch(told::add)
        val center = ObjectiveC.send(Presence.workspace(), "notificationCenter")!!

        ObjectiveC.send(center, "postNotificationName:object:", Presence.text(Presence.SCREENS_OFF), null)
        ObjectiveC.send(center, "postNotificationName:object:", Presence.text(Presence.SCREENS_ON), null)

        assertEquals(listOf(true, false), told)
    }
}
