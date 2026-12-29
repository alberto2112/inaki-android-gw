package dev.inaki.desktop.files

import com.sun.jna.platform.mac.XAttrUtil
import dev.inaki.app.ui.chat.FileSaver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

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
 * written in it would be lost. False when it could not be marked, and then it must not be opened.
 */
internal fun readyToOpen(file: File): Boolean {
    // Opened before, it is read only already, and the mark cannot be written in one that is.
    file.setWritable(true)
    return markDownloaded(file).also { file.setReadOnly() }
}

/** Copies a downloaded file to the path the person chose, over what was there: the dialog already asked. */
class DesktopFileSaver : FileSaver {
    override suspend fun write(target: String, source: File) = withContext(Dispatchers.IO) {
        val file = File(target)
        source.inputStream().use { from ->
            val to = file.outputStream()
            try {
                to.use { from.copyTo(it) }
            } catch (error: IOException) {
                // Half a file looks like a whole one.
                file.delete()
                throw error
            }
        }
        // A disk that cannot hold the mark still holds the file.
        markDownloaded(file)
        Unit
    }
}
