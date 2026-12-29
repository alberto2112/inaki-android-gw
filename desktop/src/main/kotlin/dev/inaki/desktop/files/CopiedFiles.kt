package dev.inaki.desktop.files

import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.File
import java.io.IOException

/**
 * What gives the files that were copied in another app, or the picture as one; null when the text
 * field pastes it. Asking is quick, reading them may take a while. What has text goes as text: some
 * apps add a picture of it.
 */
internal fun copiedFiles(clipboard: Clipboard = Toolkit.getDefaultToolkit().systemClipboard): (() -> List<File>)? = try {
    when {
        clipboard.isDataFlavorAvailable(DataFlavor.javaFileListFlavor) -> ({ reading { clipboard.getContents(null)?.files().orEmpty() } })
        clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor) -> null
        clipboard.isDataFlavorAvailable(DataFlavor.imageFlavor) ->
            ({ listOf(pastedPicture(reading { clipboard.getData(DataFlavor.imageFlavor) as Image })) })
        else -> null
    }
} catch (_: IllegalStateException) {
    // Another app is using it.
    null
}

/** The files that are copied or dragged. */
internal fun Transferable.files(): List<File> =
    if (isDataFlavorSupported(DataFlavor.javaFileListFlavor)) (getTransferData(DataFlavor.javaFileListFlavor) as List<*>).filterIsInstance<File>() else emptyList()

private fun <T> reading(read: () -> T): T = try {
    read()
} catch (gone: UnsupportedFlavorException) {
    throw IOException("What was copied is not there any more", gone)
} catch (busy: IllegalStateException) {
    throw IOException("Another app is using the clipboard", busy)
}
