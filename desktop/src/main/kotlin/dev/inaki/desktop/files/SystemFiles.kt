package dev.inaki.desktop.files

import androidx.compose.runtime.staticCompositionLocalOf
import dev.inaki.desktop.agents.PICTURES
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.dialogs.FileKitMode
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.openFilePicker
import io.github.vinceglb.filekit.dialogs.openFileSaver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** What the screens ask the system to do with files. */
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
                .start().waitFor() == 0
        } catch (_: IOException) {
            false
        }
    }

    override suspend fun askWhereToSave(name: String): File? = FileKit.openFileSaver(suggestedName = name, defaultExtension = null)?.file

    override suspend fun askWhatToSend(): List<File> = FileKit.openFilePicker(mode = FileKitMode.Multiple()).orEmpty().map { it.file }

    override suspend fun askForPicture(): File? = FileKit.openFilePicker(type = FileKitType.File(PICTURES))?.file

    override fun copied() = copiedFiles()
}
