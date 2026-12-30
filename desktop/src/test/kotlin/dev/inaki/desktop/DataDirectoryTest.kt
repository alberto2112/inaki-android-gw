package dev.inaki.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class DataDirectoryTest {
    private val home = File("/home/me")

    private fun on(os: String, vararg env: Pair<String, String>) = dataDirectory(os, home, env.toMap()::get)

    @Test
    fun `each system has its own place`() {
        assertEquals(File(home, "Library/Application Support/Inaki"), on("Mac OS X"))
        assertEquals(File(home, "AppData/Local/Inaki"), on("Windows 11"))
        assertEquals(File(home, ".local/share/inaki"), on("Linux"))
    }

    @Test
    fun `the environment can move it`() {
        assertEquals(File("/data/Inaki"), on("Windows 11", "LOCALAPPDATA" to "/data"))
        assertEquals(File("/data/inaki"), on("Linux", "XDG_DATA_HOME" to "/data"))
    }

    @Test
    fun `a relative XDG_DATA_HOME is ignored`() {
        assertEquals(File(home, ".local/share/inaki"), on("Linux", "XDG_DATA_HOME" to "data"))
    }
}
