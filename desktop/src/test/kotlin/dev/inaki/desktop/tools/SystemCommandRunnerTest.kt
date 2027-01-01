package dev.inaki.desktop.tools

import dev.inaki.core.devicetools.CommandRequest
import dev.inaki.core.devicetools.CommandResult
import java.io.File
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Real commands in a real shell, with a home of their own. */
class SystemCommandRunnerTest {
    @get:Rule val folder = TemporaryFolder()

    private val home: File by lazy { folder.root.canonicalFile }
    private val runner by lazy { SystemCommandRunner(home = home, shell = "/bin/sh") }

    @Before
    fun aShell() = assumeTrue(File("/bin/sh").canExecute())

    private suspend fun run(command: String, seconds: Long = 20, where: File = home) =
        runner.run(CommandRequest(command, where.path, Duration.ofSeconds(seconds)))

    private fun ended(command: String, seconds: Long = 20, where: File = home) =
        runBlocking { assertIs<CommandResult.Ended>(run(command, seconds, where)) }

    private fun alive(pid: String) = ProcessHandle.of(pid.trim().toLong()).map { it.isAlive }.orElse(false)

    private suspend fun gone(pid: String): Boolean {
        repeat(40) {
            if (!alive(pid)) return true
            delay(50)
        }
        return false
    }

    @Test
    fun `it answers with what was printed on both outputs and with the exit code`() {
        assertEquals(CommandResult.Ended(3, "one\ntwo\nñ\n", timedOut = false, truncated = false), ended("echo one; echo two >&2; echo ñ; exit 3"))
    }

    @Test
    fun `it runs in its folder, with what the profile of the person sets`() {
        home.resolve(".profile").writeText("export FROM_PROFILE=yes\n")
        val inside = home.resolve("a b").apply { mkdir() }

        assertEquals("${inside.path} yes\n", ended("echo \"$(pwd) \$FROM_PROFILE\"", where = inside).output)
    }

    @Test
    fun `what asks for something gets nothing instead of waiting`() {
        assertEquals("[]\n", ended("read answer; echo \"[\$answer]\"").output)
    }

    @Test
    fun `at its time it ends, with everything it started, and tells what it had printed`() = runBlocking {
        val started = System.nanoTime()
        val result = assertIs<CommandResult.Ended>(run("sleep 300 & echo $!; sh -c 'sleep 301 & echo $!; wait'; echo never", seconds = 1))

        assertTrue(Duration.ofNanos(System.nanoTime() - started) < Duration.ofSeconds(8))
        assertEquals(null to true, result.exitCode to result.timedOut)
        val pids = result.output.lines().filter(String::isNotBlank)
        assertEquals(2, pids.size, result.output)
        for (pid in pids) assertTrue(gone(pid), pid)
    }

    @Test
    fun `what lost the one that started it is ended too`() = runBlocking {
        val result = assertIs<CommandResult.Ended>(run("(sleep 302 & echo $!); sleep 303", seconds = 1))

        assertTrue(result.timedOut)
        assertTrue(gone(result.output), result.output)
    }

    @Test
    fun `one that refuses to end is ended anyway`() = runBlocking {
        val result = assertIs<CommandResult.Ended>(run("trap '' TERM; echo $$; while :; do sleep 0.2; done", seconds = 1))

        assertTrue(result.timedOut)
        assertTrue(gone(result.output))
    }

    @Test
    fun `cancelled, it is over with its children when it returns`() = runBlocking {
        val told = home.resolve("pid")
        val running = launch(Dispatchers.Default) { run("sleep 300 & echo $! > pid.new; mv pid.new pid; wait") }
        while (!told.exists()) delay(20)

        running.cancelAndJoin()

        assertTrue(gone(told.readText()))
    }

    @Test
    fun `what stays in the background does not hold the answer`() = runBlocking {
        val started = System.nanoTime()
        val result = assertIs<CommandResult.Ended>(run("sleep 30 & echo $!"))

        assertEquals(0, result.exitCode)
        assertTrue(Duration.ofNanos(System.nanoTime() - started) < Duration.ofSeconds(10))
        // As in a terminal, it goes on.
        assertTrue(alive(result.output))
        ProcessHandle.of(result.output.trim().toLong()).ifPresent { it.destroyForcibly() }
    }

    @Test
    fun `of a huge output the beginning and the end are kept`() {
        val result = ended("echo start; yes ñandú | head -n 200000; echo finish")

        assertTrue(result.truncated)
        assertTrue(result.output.startsWith("start\nñandú\n"))
        assertTrue(result.output.endsWith("ñandú\nfinish\n"))
        assertTrue(result.output.encodeToByteArray().size <= 64 * 1024, "${result.output.encodeToByteArray().size}")
        assertFalse('\uFFFD' in result.output)
    }

    @Test
    fun `bytes that are not text do not make it larger than its limit`() {
        val result = ended("head -c 60000 /dev/zero | tr '\\0' '\\377'")

        assertTrue(result.truncated)
        assertTrue(result.output.encodeToByteArray().size <= 64 * 1024)
    }

    @Test
    fun `the folders it takes`() {
        val inside = home.resolve("src").apply { mkdir() }
        home.resolve("file").writeText("")

        assertEquals(home.path, runner.folder(null))
        assertEquals(home.path, runner.folder("~"))
        assertEquals(inside.path, runner.folder("~/src"))
        assertEquals(inside.path, runner.folder("${inside.path}/../src"))
        for (wrong in listOf("src", "./src", "~/none", "~other", "${home.path}/file", "", "a\u0000b")) assertNull(runner.folder(wrong), wrong)
    }

    @Test
    fun `a folder that went away or a command the system refuses are told`() {
        runBlocking {
            assertIs<CommandResult.NotStarted>(run("ls", where = home.resolve("gone")))
            assertIs<CommandResult.NotStarted>(run("ls\u0000-l"))
        }
    }

    @Test
    fun `only a shell that takes these options is used`() {
        assertEquals("/bin/sh", usableShell("/bin/sh"))
        for (other in listOf(null, "", "/bin/tcsh", "/nowhere/zsh")) assertTrue(File(usableShell(other)).name in listOf("zsh", "sh"), other)
    }

    @Test
    fun `the Mac and Linux run commands, Windows does not`() {
        assertEquals(listOf(true, true, false), listOf("Mac OS X", "Linux", "Windows 11").map { commandRunner(it) != null })
    }

    @Test
    fun `the libraries of the app, and those of the folder of the command, are not for the command`() {
        val launcher = "/opt/inaki-desktop/bin/inaki-desktop"

        assertNull(libraryPath(null, launcher))
        // What the launcher of the package leaves when there was nothing: an empty one is the current folder.
        assertNull(libraryPath(":/opt/inaki-desktop/lib/app", launcher))
        assertEquals("/mine:/other", libraryPath("/mine:/other:/opt/inaki-desktop/lib/app", launcher))
        assertEquals("/mine", libraryPath("/mine", launcher = null))
    }
}
