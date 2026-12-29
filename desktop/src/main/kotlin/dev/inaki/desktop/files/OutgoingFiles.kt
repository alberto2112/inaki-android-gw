package dev.inaki.desktop.files

import dev.inaki.app.ui.chat.PickedFiles
import dev.inaki.app.ui.share.SharedFile
import dev.inaki.core.api.Upload
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.asRequestBody
import java.awt.Image
import java.awt.image.BufferedImage
import java.awt.image.MultiResolutionImage
import java.awt.image.RenderedImage
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import javax.imageio.ImageIO

/** The files that go with a message, read from where they are: nothing is copied until it is sent. */
class DesktopPickedFiles : PickedFiles {
    override fun open(file: SharedFile) = Upload(file.name, file.mime, File(file.ref).asRequestBody(file.mime.toMediaTypeOrNull()))

    override fun release(files: List<SharedFile>) = files.forEach(::letGo)
}

/** [file] is not needed any more: a pasted picture is deleted, a file of the person's is theirs. */
internal fun letGo(file: SharedFile) {
    val picture = File(file.ref)
    val folder = picture.parentFile ?: return
    if (!folder.name.startsWith(PASTED) || folder.parentFile != temporary || Files.isSymbolicLink(folder.toPath())) return
    // That file and its folder once empty, never whatever else is in there.
    picture.delete()
    folder.delete()
}

/** This file as one to send. */
internal fun File.toSend(): SharedFile {
    val type = try {
        Files.probeContentType(toPath())
    } catch (_: IOException) {
        null
    }
    return SharedFile(path, name, type ?: "application/octet-stream", length())
}

/** A picture that was copied, not a file, as one: it is this app's, until [letGo] or the app ends. */
internal fun pastedPicture(picture: Image, now: LocalDateTime = LocalDateTime.now()): File {
    val folder = Files.createTempDirectory(PASTED).toFile().apply { deleteOnExit() }
    val file = folder.resolve("pasted-${DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(now)}.png").apply { deleteOnExit() }
    try {
        if (!ImageIO.write(picture.drawn(), "png", file)) throw IOException("The picture cannot be written")
    } catch (error: IOException) {
        folder.deleteRecursively()
        throw error
    }
    return file
}

private fun Image.drawn(): RenderedImage {
    // The Mac gives the same picture at several sizes.
    val largest = (this as? MultiResolutionImage)?.resolutionVariants?.maxByOrNull { it.getWidth(null) } ?: this
    if (largest is RenderedImage) return largest
    val (width, height) = largest.getWidth(null) to largest.getHeight(null)
    if (width <= 0 || height <= 0) throw IOException("The picture has no size")
    return BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB).also { copy ->
        copy.createGraphics().apply { drawImage(largest, 0, 0, null) }.dispose()
    }
}

private const val PASTED = "inaki-pasted-"
private val temporary get() = File(System.getProperty("java.io.tmpdir")).absoluteFile
