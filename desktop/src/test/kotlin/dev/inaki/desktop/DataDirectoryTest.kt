package dev.inaki.desktop

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.Assume.assumeFalse

class DataDirectoryTest {
    private val home = File("/home/me")

    /** Also where the tests run: on Windows, one with its drive. */
    private val absolute = File("/data").absoluteFile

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
        assertEquals(File(absolute, "inaki"), on("Linux", "XDG_DATA_HOME" to absolute.path))
    }

    @Test
    fun `what can be downloaded again is kept apart`() {
        val cache = { os: String, env: Map<String, String> -> cacheDirectory(os, home, env::get) }
        assertEquals(File(home, "Library/Caches/Inaki"), cache("Mac OS X", emptyMap()))
        assertEquals(File(home, "AppData/Local/Inaki/Cache"), cache("Windows 11", emptyMap()))
        assertEquals(File(home, ".cache/inaki"), cache("Linux", emptyMap()))
        assertEquals(File(absolute, "inaki"), cache("Linux", mapOf("XDG_CACHE_HOME" to absolute.path)))
    }

    @Test
    fun `a relative XDG_DATA_HOME is ignored`() {
        assertEquals(File(home, ".local/share/inaki"), on("Linux", "XDG_DATA_HOME" to "data"))
    }

    @Test
    fun `only its owner can look into it`() {
        assumeFalse(System.getProperty("os.name").startsWith("Windows"))
        val folder = File(Files.createTempDirectory("inaki").toFile(), "data/inaki")
        keepPrivate(folder)
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(folder.toPath())))
        folder.parentFile.parentFile.deleteRecursively()
    }
}
