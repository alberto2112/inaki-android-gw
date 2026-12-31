package dev.inaki.desktop.files

import androidx.compose.runtime.staticCompositionLocalOf
import dev.inaki.desktop.agents.PICTURES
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

private object ThisSystemFiles : SystemFiles {
    override suspend fun open(file: File): Boolean = withContext(Dispatchers.IO) {
        if (!readyToOpen(file)) return@withContext false
        val opener = if (System.getProperty("os.name").startsWith("Mac")) "/usr/bin/open" else "xdg-open"
        try {
            ProcessBuilder(opener, file.absolutePath)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                // Some desktops only answer when the other app ends: by then it was opened.
                .start().run { !waitFor(10, TimeUnit.SECONDS) || exitValue() == 0 }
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
