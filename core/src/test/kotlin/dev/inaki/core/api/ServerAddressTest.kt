package dev.inaki.core.api

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ServerAddressTest {
    @Test
    fun `a tunnel hostname without port keeps the scheme default`() {
        assertEquals("https://inaki.example.com/", ServerAddress.baseUrl("https://inaki.example.com", null).toString())
    }

    @Test
    fun `a lan address takes the explicit port`() {
        assertEquals("http://192.168.x.x:6498/", ServerAddress.baseUrl("http://192.168.x.x", 6498).toString())
    }

    @Test
    fun `the explicit port wins over one written in the url`() {
        assertEquals("http://pi.local:7000/", ServerAddress.baseUrl("http://pi.local:6498/", 7000).toString())
    }

    @Test
    fun `a path prefix is kept so v1 lives under it`() {
        assertEquals("https://host.example/inaki/", ServerAddress.baseUrl("https://host.example/inaki", null).toString())
    }

    @Test
    fun `a bare host defaults to https and surrounding blanks are ignored`() {
        assertEquals("https://inaki.example.com/", ServerAddress.baseUrl("  inaki.example.com ", null).toString())
    }

    @Test
    fun `invalid input is rejected`() {
        assertNull(ServerAddress.baseUrl("", null))
        assertNull(ServerAddress.baseUrl("ftp://host", null))
        assertNull(ServerAddress.baseUrl("https://host", 0))
        assertNull(ServerAddress.baseUrl("https://host", 70000))
        assertNull(ServerAddress.baseUrl("https://host?x=1", null))
    }
}
