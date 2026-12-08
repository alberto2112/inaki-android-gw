package dev.inaki.app.ui.chat

import dev.inaki.app.ui.share.SharedFile
import dev.inaki.core.api.Upload
import okhttp3.RequestBody.Companion.toRequestBody

/** Opens picked files as one-byte uploads and records the ones the chat lets go. */
class FakePickedFiles : PickedFiles {
    val released = mutableListOf<SharedFile>()

    override fun open(file: SharedFile) = Upload(file.name, file.mime, byteArrayOf(1).toRequestBody())

    override fun release(files: List<SharedFile>) {
        released += files
    }
}
