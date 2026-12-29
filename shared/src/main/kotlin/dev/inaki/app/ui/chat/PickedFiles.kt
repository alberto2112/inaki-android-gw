package dev.inaki.app.ui.chat

import dev.inaki.app.ui.share.SharedFile
import dev.inaki.core.api.Upload

/** How the chats read what the person picked or shared, and let it go once sent (S17). */
interface PickedFiles {
    /** Read from its content uri while it is uploaded: nothing is copied. */
    fun open(file: SharedFile): Upload

    /** Done with [files]: the server has them, or a sealed copy waits in the outbox. */
    fun release(files: List<SharedFile>)
}
