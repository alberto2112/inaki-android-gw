package dev.inaki.desktop.tools

import dev.inaki.core.devicetools.CommandRequest
import dev.inaki.core.devicetools.CommandResult
import dev.inaki.core.devicetools.CommandRunner
import dev.inaki.desktop.mac.onMac
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs commands in the shell of the person, as a terminal does when it opens: an app opened from the
 * Finder knows nothing of what their profile sets, such as where Homebrew is. There is no terminal
 * and nothing to read from, so what asks for something, like `sudo`, fails instead of waiting.
 */
class SystemCommandRunner(
    override val computer: String,
    override val os: String = "${if (onMac) "macOS" else System.getProperty("os.name")} ${System.getProperty("os.version")}",
    private val home: File = File(System.getProperty("user.home")),
    private val shell: String = usableShell(System.getenv("SHELL")),
) : CommandRunner {
    override fun folder(asked: String?): String? {
        val file = when {
            asked == null || asked == "~" -> home
            asked.startsWith("~/") -> home.resolve(asked.drop(2))
            asked.startsWith("/") -> File(asked)
            else -> return null
        }
        // The one it really is, links followed: it is what the person approves.
        return try {
            file.canonicalFile.takeIf(File::isDirectory)?.path
        } catch (_: IOException) {
            null
        }
    }

    override suspend fun run(request: CommandRequest): CommandResult = withContext(Dispatchers.IO) {
        val process = try {
            start(request)
        } catch (error: IOException) {
            return@withContext CommandResult.NotStarted(error.message ?: "The command could not be started.")
        }
        val output = Output(process.inputStream)
        val code = try {
            withTimeoutOrNull(request.timeout.toMillis()) { process.onExit().await().exitValue() }
        } finally {
            if (process.isAlive) withContext(NonCancellable) { end(process.toHandle()) }
        }
        // What it left in the background may keep the output open for ever.
        output.finish()
        val (text, truncated) = output.text()
        CommandResult.Ended(code, text, timedOut = code == null, truncated)
    }

    private fun start(request: CommandRequest): Process = ProcessBuilder(shell, "-l", "-c", request.command)
        .directory(File(request.folder))
        .redirectInput(File("/dev/null"))
        .redirectErrorStream(true)
        .apply {
            environment()["HOME"] = home.path
            // An app opened from the Finder has no language, and some commands then lose the accents.
            if (onMac && LANGUAGE.none { it in environment() }) environment()["LC_CTYPE"] = "UTF-8"
        }
        .start()

    /**
     * Asks it and all it started to end, and ends them if they do not. What one starts meanwhile is
     * looked for too, since it has no parent to be found by once that one is gone.
     */
    private suspend fun end(command: ProcessHandle) {
        val all = linkedSetOf(command)
        fun look() = all.filter(ProcessHandle::isAlive).forEach { one -> one.descendants().forEach(all::add) }
        look()
        all.forEach(ProcessHandle::destroy)
        val patience = TimeSource.Monotonic.markNow() + 1.seconds
        while (all.any(ProcessHandle::isAlive) && patience.hasNotPassedNow()) {
            look()
            delay(20.milliseconds)
        }
        // Parents first: one that goes on starting others does not get to.
        repeat(3) {
            look()
            all.filter(ProcessHandle::isAlive).forEach(ProcessHandle::destroyForcibly)
            delay(20.milliseconds)
        }
    }

    /** What a command prints, read as it comes: the beginning and the end of it. */
    private class Output(stream: InputStream) {
        private val head = ByteArray(HALF)
        private val tail = ByteArray(HALF)
        private var total = 0L

        private val reader = thread(isDaemon = true, name = "command output") {
            val chunk = ByteArray(8 * 1024)
            try {
                while (true) {
                    val read = stream.read(chunk)
                    if (read < 0) break
                    synchronized(this) { repeat(read) { add(chunk[it]) } }
                }
            } catch (_: IOException) {
                // Closed with its process.
            }
        }

        private fun add(byte: Byte) {
            if (total < HALF) head[total.toInt()] = byte else tail[((total - HALF) % HALF).toInt()] = byte
            total++
        }

        fun finish() = reader.join(LAST_OUTPUT_MS)

        fun text(): Pair<String, Boolean> {
            val (start, end, all) = synchronized(this) {
                val after = total - HALF
                val end = when {
                    after <= 0 -> ByteArray(0)
                    after <= HALF -> tail.copyOf(after.toInt())
                    else -> (after % HALF).toInt().let { tail.copyOfRange(it, HALF) + tail.copyOf(it) }
                }
                Triple(head.copyOf(minOf(total, HALF.toLong()).toInt()), end, total)
            }
            if (all <= 2 * HALF) {
                val whole = (start + end).decodeToString()
                // What is not text takes more room once it is.
                val bytes = whole.encodeToByteArray()
                return if (bytes.size <= 2 * HALF) whole to false else cut(bytes, bytes, bytes.size.toLong()) to true
            }
            val first = start.decodeToString().encodeToByteArray()
            val last = end.decodeToString().encodeToByteArray()
            return cut(first, last, all) to true
        }

        /** The beginning of [start] and the end of [end], with no character cut in two. */
        private fun cut(start: ByteArray, end: ByteArray, all: Long): String {
            val room = HALF - NOTE
            var until = minOf(room, start.size)
            while (until > 0 && until < start.size && start[until].continues()) until--
            var from = maxOf(0, end.size - room)
            while (from < end.size && end[from].continues()) from++
            val left = all - until - (end.size - from)
            return start.decodeToString(0, until) + "\n[… $left bytes left out …]\n" + end.decodeToString(from, end.size)
        }

        private fun Byte.continues() = toInt() and 0xC0 == 0x80
    }

    private companion object {
        /** Half of the 64 KiB an answer takes at most (desktop-tools S1). */
        const val HALF = 32 * 1024

        /** Room for the line that says how much is missing. */
        const val NOTE = 64
        const val LAST_OUTPUT_MS = 2_000L
        val LANGUAGE = listOf("LANG", "LC_ALL", "LC_CTYPE")
    }
}

/** [mine] when it takes `-l -c`, as tcsh does not. */
internal fun usableShell(mine: String?): String = listOfNotNull(mine?.takeIf { File(it).name in SHELLS }, "/bin/zsh").firstOrNull { File(it).canExecute() } ?: "/bin/sh"

private val SHELLS = setOf("zsh", "bash", "fish", "sh", "ksh", "dash")
