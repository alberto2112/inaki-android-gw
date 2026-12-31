package dev.inaki.desktop.files

import androidx.compose.runtime.staticCompositionLocalOf
import dev.inaki.desktop.agents.PICTURES
import dev.inaki.desktop.linux.onLinux
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.dialogs.FileKitMode
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.openFilePicker
import io.github.vinceglb.filekit.dialogs.openFileSaver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** What the screens ask the system to do with files. A dialog that cannot be shown is an [IOException]. */
interface SystemFiles {
    /** Opens [file] with the app the person has for it; false when there is none. */
    suspend fun open(file: File): Boolean

    /** The system's dialog to save a file called [name]: the place chosen, or null. */
    suspend fun askWhereToSave(name: String): File?

    /** The system's dialog to choose the files to send: none when it is cancelled. */
    suspend fun askWhatToSend(): List<File>

    /** The system's dialog to choose one picture, or null. */
    suspend fun askForPicture(): File?

    /** What gives the files, or the picture, copied in another app; null when it is text or nothing. */
    fun copied(): (() -> List<File>)?
}

val LocalSystemFiles = staticCompositionLocalOf<SystemFiles> { ThisSystemFiles }

/**
 * Whether what was asked to open a file did. One that is still there after [waitMs] is stuck and is
 * ended, unless it [staysWithTheApp]: on some Linux desktops it ends when the app that shows the
 * file does, and it would take it along.
 */
internal fun Process.hasOpened(staysWithTheApp: Boolean, waitMs: Long = 10_000): Boolean {
    if (waitFor(waitMs, TimeUnit.MILLISECONDS)) return exitValue() == 0
    if (!staysWithTheApp) destroy()
    return staysWithTheApp
}

private object ThisSystemFiles : SystemFiles {
    override suspend fun open(file: File): Boolean = withContext(Dispatchers.IO) {
        val opener = if (System.getProperty("os.name").startsWith("Mac")) "/usr/bin/open" else "xdg-open"
        try {
            if (!readyToOpen(file)) return@withContext false
            ProcessBuilder(opener, file.absolutePath)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start().hasOpened(staysWithTheApp = onLinux)
        } catch (_: IOException) {
            false
        }
    }

    override suspend fun askWhereToSave(name: String): File? = dialog { FileKit.openFileSaver(suggestedName = name, defaultExtension = null)?.file }

    override suspend fun askWhatToSend(): List<File> = dialog { FileKit.openFilePicker(mode = FileKitMode.Multiple()).orEmpty().map { it.file } }

    override suspend fun askForPicture(): File? = dialog { FileKit.openFilePicker(type = FileKitType.File(PICTURES))?.file }

    override fun copied() = copiedFiles()

    /** Whatever the system fails with, the screens tell it: it would close the window otherwise. */
    private suspend fun <T> dialog(ask: suspend () -> T): T = try {
        ask()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        throw IOException("The dialog could not be shown", failure)
    } catch (missing: LinkageError) {
        // A library that this Linux does not have.
        throw IOException("The dialog could not be shown", missing)
    }
}
