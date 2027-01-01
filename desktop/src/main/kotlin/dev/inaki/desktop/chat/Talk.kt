package dev.inaki.desktop.chat

import dev.inaki.app.ui.chat.ChatViewModel
import dev.inaki.app.ui.share.SharedFile
import dev.inaki.core.api.Upload

/** What the person does in a conversation, whatever keeps it. */
internal interface Talk {
    /** What is written now and not sent. */
    val draft: String
    fun setDraft(text: String)
    fun send()
    fun sendShared(text: String, files: List<SharedFile>)
    fun sendVoice(note: Upload)

    /** Ends the running turn. */
    fun stop()

    /** The list of devices is about to be looked at. */
    fun refreshDevices()

    /** Uses a device of the person in this chat besides this computer, or stops using it. */
    fun chooseDevice(id: String, use: Boolean)

    /** Takes out a message that waits, by its id. */
    fun cancelQueued(id: Long)

    // Only a conversation the server keeps has more to load, and messages that can be written again.
    fun retryQueued(id: Long) = Unit
    fun startEdit(clientMessageId: String) = Unit
    fun cancelEdit() = Unit
    fun startRewind(key: String) = Unit
    fun cancelRewind() = Unit
    fun loadOlder() = Unit
    fun loadNewer() = Unit
    fun goToNewest() = Unit
    fun unreadHandled() = Unit
    fun focusHandled() = Unit
}

internal class SessionTalk(private val chat: ChatViewModel) : Talk {
    override val draft get() = chat.state.value.draft
    override fun setDraft(text: String) = chat.setDraft(text)
    override fun send() = chat.send()
    override fun sendShared(text: String, files: List<SharedFile>) = chat.sendShared(text, files)
    override fun sendVoice(note: Upload) = chat.sendVoice(note)
    override fun stop() = chat.stop()
    override fun refreshDevices() = chat.refreshDevices()
    override fun chooseDevice(id: String, use: Boolean) = chat.chooseDevice(id, use)
    override fun cancelQueued(id: Long) = chat.cancelQueued(id)
    override fun retryQueued(id: Long) = chat.retryQueued(id)
    override fun startEdit(clientMessageId: String) = chat.startEdit(clientMessageId)
    override fun cancelEdit() = chat.cancelEdit()
    override fun startRewind(key: String) = chat.startRewind(key)
    override fun cancelRewind() = chat.cancelRewind()
    override fun loadOlder() = chat.loadOlder()
    override fun loadNewer() = chat.loadNewer()
    override fun goToNewest() = chat.goToNewest()
    override fun unreadHandled() = chat.unreadHandled()
    override fun focusHandled() = chat.focusHandled()
}
