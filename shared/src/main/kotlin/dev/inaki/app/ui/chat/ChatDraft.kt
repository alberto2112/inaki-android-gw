package dev.inaki.app.ui.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the person wrote in one chat and has not sent yet. Lives only on this device. */
interface ChatDraft {
    suspend fun read(): String

    /** Keeps [text]; an empty text forgets the draft. */
    suspend fun write(text: String)
}

/**
 * Gives back the saved draft through [restore], then keeps every change of [current] until the
 * view model goes away. [restore] must not overwrite text written in the meantime.
 */
internal fun CoroutineScope.keepDraft(draft: ChatDraft?, current: Flow<String>, restore: (String) -> Unit) {
    if (draft == null) return
    launch {
        val saved = draft.read()
        if (saved.isNotEmpty()) restore(saved)
        current.distinctUntilChanged().collect { withContext(NonCancellable) { draft.write(it) } }
    }
}
