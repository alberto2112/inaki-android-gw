package dev.inaki.desktop.files

import com.sun.jna.platform.mac.XAttrUtil
import dev.inaki.app.ui.chat.FileSaver
import dev.inaki.desktop.linux.onLinux
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Marks [file] as come from the network, like a browser does: macOS asks before running it, or
 * refuses, instead of trusting it as something the person made. False when it could not be marked.
 */
internal fun markDownloaded(file: File): Boolean {
    if (!System.getProperty("os.name").startsWith("Mac")) return true
    val now = java.lang.Long.toHexString(System.currentTimeMillis() / 1_000)
    return XAttrUtil.setXAttr(file.path, "com.apple.quarantine", "0081;$now;Inaki;") == 0
}

/**
 * Leaves the cache's copy as another app should find it: marked, and read only, since what were
 * written in it would be lost. False when it must not be opened: it could not be marked, or it is
 * something Linux may run, which has no mark to ask the person first.
 */
internal fun readyToOpen(file: File, linux: Boolean = onLinux): Boolean {
    if (linux && file.extension.lowercase() in RUNS_ON_LINUX) return false
    // Opened before, it is read only already, and the mark cannot be written in one that is.
    file.setWritable(true)
    return markDownloaded(file).also { file.setReadOnly() }
}

/** Copies a downloaded file to the path the person chose, over what was there: the dialog already asked. */
class DesktopFileSaver : FileSaver {
    override suspend fun write(target: String, source: File) = withContext(Dispatchers.IO) {
        replace(File(target)) { copy -> source.inputStream().use { from -> copy.outputStream().use { from.copyTo(it) } } }
    }
}

/**
 * Puts in [target] what [write] writes, whole or not at all: until it is whole, what was there
 * stays, also if the app ends half way.
 */
internal fun replace(target: File, write: (File) -> Unit) {
    val copy = File.createTempFile("inaki-", null, folderBeside(target))
    try {
        write(copy)
        // A disk that cannot hold the mark still holds the file.
        markDownloaded(copy)
        Files.move(copy.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
    } finally {
        copy.delete()
    }
}

/**
 * A folder in the same disk as [target], where a file can be moved from at once. The system's
 * temporary one when it can be: macOS lets the app write the file chosen, not others next to it.
 */
private fun folderBeside(target: File): File {
    val temporary = File(System.getProperty("java.io.tmpdir"))
    val chosen = target.absoluteFile.parentFile
    return if (Files.getFileStore(temporary.toPath()) == Files.getFileStore(chosen.toPath())) temporary else chosen
}

/** What a desktop may run, by itself or with what the person has installed, instead of showing it. */
private val RUNS_ON_LINUX = setOf(
    "desktop", "appimage", "run", "bin", "sh", "bash", "zsh", "csh", "ksh", "fish", "py", "pyw", "pyc", "pyz", "pl", "rb", "lua", "jar", "war", "jnlp",
    "exe", "msi", "bat", "cmd", "com", "lnk", "vbs",
)
