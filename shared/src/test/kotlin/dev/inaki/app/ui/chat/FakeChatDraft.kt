package dev.inaki.app.ui.chat

/** A draft kept in memory, as the encrypted store would keep it. */
class FakeChatDraft(var saved: String = "") : ChatDraft {
    override suspend fun read() = saved
    override suspend fun write(text: String) {
        saved = text
    }
}
