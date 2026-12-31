package dev.inaki.desktop.files

import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DownloadedFilesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun mark(file: File) = ProcessBuilder("/usr/bin/xattr", "-p", "com.apple.quarantine", file.path)
        .start().inputStream.bufferedReader().readText().trim()

    @Test
    fun `macOS knows that a file came from the network`() {
        assumeTrue(System.getProperty("os.name").startsWith("Mac"))
        val file = folder.newFile("run.command")
        assertTrue(markDownloaded(file))
        assertTrue(Regex("0081;[0-9a-f]+;Inaki;").matches(mark(file)), mark(file))
    }

    @Test
    fun `a file is opened marked and read only, as many times as asked`() {
        val file = folder.newFile("run.command")
        repeat(2) {
            assertTrue(readyToOpen(file))
            assertFalse(file.canWrite())
        }
        if (System.getProperty("os.name").startsWith("Mac")) assertTrue("Inaki" in mark(file))
    }

    @Test
    fun `what Linux may run is not opened`() {
        for (name in listOf("photos.desktop", "app.AppImage", "do.sh", "tool.jar", "setup.exe")) {
            assertFalse(readyToOpen(folder.newFile(name), linux = true), name)
        }
        assertTrue(readyToOpen(folder.newFile("report.pdf"), linux = true))
    }

    @Test
    fun `what would install something is not opened`() {
        for (name in listOf("app.deb", "app.RPM", "app.flatpakref", "app.flatpak", "app.snap", "do.ps1", "page.php", "app.apk", "tool-1.0.pkg.tar.zst", "tool.PKG.TAR.xz", "keys.reg")) {
            assertFalse(readyToOpen(folder.newFile(name), linux = true), name)
        }
    }

    @Test
    fun `what Linux may run is known by what is inside, whatever its name says`() {
        val inside = mapOf(
            "script" to "#!/bin/sh\necho".toByteArray(),
            "program" to byteArrayOf(0x7F) + "ELF".toByteArray(),
            "launcher.odd" to "\n# Mine\n[Desktop Entry]\nExec=sh".toByteArray(),
            "windows" to "MZ".toByteArray() + byteArrayOf(0),
            "package" to "!<arch>\ndebian-binary".toByteArray(),
        )
        for ((name, bytes) in inside) {
            val file = folder.newFile(name).apply { writeBytes(bytes) }
            assertFalse(readyToOpen(file, linux = true), name)
            assertTrue(readyToOpen(file, linux = false), "$name is the Mac's to ask about")
        }
        for ((name, text) in mapOf("README" to "Read me", "notes.txt" to "MZ is a mark", "lib.rs" to "#![allow(dead_code)]", "notes.tar.zst" to "", "empty" to "")) {
            assertTrue(readyToOpen(folder.newFile(name).apply { writeText(text) }, linux = true), name)
        }
    }

    @Test
    fun `whoever opens a file and is stuck did not open it, unless it stays with the app`() {
        assumeFalse(System.getProperty("os.name").startsWith("Windows"))
        fun run(vararg command: String) = ProcessBuilder(*command).start()
        assertTrue(run("true").hasOpened(staysWithTheApp = false))
        assertFalse(run("false").hasOpened(staysWithTheApp = true))

        val stuck = run("sleep", "30")
        assertFalse(stuck.hasOpened(staysWithTheApp = false, waitMs = 50))
        assertTrue(stuck.waitFor(5, TimeUnit.SECONDS), "it was left there")

        val stays = run("sleep", "30")
        try {
            assertTrue(stays.hasOpened(staysWithTheApp = true, waitMs = 50))
            assertTrue(stays.isAlive, "the app that shows the file would go with it")
        } finally {
            stays.destroy()
        }
    }

    @Test
    fun `a save that fails half way leaves what was there`() {
        val kept = folder.newFile("report.pdf").apply { writeText("mine") }
        assertFailsWith<IOException> {
            replace(kept) { copy ->
                copy.writeText("ha")
                assertEquals("mine", kept.readText(), "nothing changes until the copy is whole")
                throw IOException("disk full")
            }
        }
        assertEquals("mine", kept.readText())
        assertEquals(listOf("report.pdf"), folder.root.list()!!.toList())
    }

    @Test
    fun `saving replaces what was there with a file of the person's own`() {
        val source = folder.newFile("source.txt").apply { writeText("new"); setReadOnly() }
        val target = folder.newFile("target.txt").apply { writeText("something longer") }
        runBlocking { DesktopFileSaver().write(target.path, source) }
        assertEquals("new", target.readText())
        assertTrue(target.canWrite(), "the cache's copy is read only, the saved one is not")
        if (System.getProperty("os.name").startsWith("Mac")) assertTrue("Inaki" in mark(target))
    }

    @Test
    fun `a new file is writable too`() {
        val source = folder.newFile("source.txt").apply { writeText("new"); setReadOnly() }
        val target = folder.root.resolve("other.txt")
        runBlocking { DesktopFileSaver().write(target.path, source) }
        assertTrue(target.canWrite())
    }

    @Test
    fun `a place that cannot be written is told`() {
        val source = folder.newFile("source.txt")
        assertFailsWith<IOException> { runBlocking { DesktopFileSaver().write(folder.root.resolve("missing/target.txt").path, source) } }
    }
}
