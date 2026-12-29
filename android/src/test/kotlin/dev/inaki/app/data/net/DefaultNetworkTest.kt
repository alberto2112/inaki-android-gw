package dev.inaki.app.data.net

import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DefaultNetworkTest {
    @Test
    fun `losing the only network is offline`() {
        val network = DefaultNetwork<String>("wifi")

        network.lost("wifi")

        assertFalse(network.online)
    }

    @Test
    fun `wifi lost after cellular took over stays online`() {
        val network = DefaultNetwork<String>("wifi")

        network.available("cellular")
        network.lost("wifi")

        assertTrue(network.online)
    }

    @Test
    fun `a network coming back is online`() {
        val network = DefaultNetwork<String>(null)

        network.available("wifi")

        assertTrue(network.online)
    }

    @Test
    fun `losing the default and then getting a new one goes offline and back online`() {
        val network = DefaultNetwork<String>("wifi")

        network.lost("wifi")
        assertFalse(network.online)

        network.available("cellular")
        assertTrue(network.online)
    }

    @Test
    fun `the same network reported twice is lost with one onLost`() {
        val network = DefaultNetwork<String>(null)

        network.available("wifi")
        network.available("wifi")
        network.lost("wifi")

        assertFalse(network.online)
    }
}
