package dev.inaki.app.ui.instructions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.inaki.core.servers.ServerResult
import dev.inaki.core.servers.SessionDirectory
import dev.inaki.core.servers.SessionInstructions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Whether [draft] can be saved over the session's [current] instructions: changed and within the limit. */
internal fun canSaveInstructions(draft: String, current: String): Boolean {
    val trimmed = draft.trim()
    return trimmed.length <= SessionDirectory.MAX_INSTRUCTIONS && trimmed != current.trim()
}

/** The editor shows the raw Markdown, or how it reads. */
enum class InstructionsMode { EDIT, PREVIEW }

/** What a save said, shown once in a snackbar. */
enum class InstructionsNotice { SAVED, QUEUED, SAVE_FAILED }

data class InstructionsState(
    val loading: Boolean = true,
    val loadFailed: Boolean = false,
    /** What the server (or, without network, the device) holds; null until read. */
    val saved: SessionInstructions? = null,
    val draft: String = "",
    val mode: InstructionsMode = InstructionsMode.EDIT,
    val saving: Boolean = false,
    val notice: InstructionsNotice? = null,
    /** Going back with unsaved changes: ask first. */
    val confirmDiscard: Boolean = false,
    /** Close the editor. */
    val leave: Boolean = false,
) {
    val dirty: Boolean get() = saved != null && draft.trim() != saved.text.trim()
    val canSave: Boolean get() = saved != null && !saving && canSaveInstructions(draft, saved.text)
}

/**
 * The full-screen editor of a session's own instructions: reads them, edits them as
 * Markdown with a preview and saves them (kept to send later without network).
 */
class SessionInstructionsViewModel(
    private val read: suspend () -> ServerResult<SessionInstructions>,
    private val save: suspend (text: String) -> ServerResult<SessionInstructions>,
) : ViewModel() {
    private val mutable = MutableStateFlow(InstructionsState())
    val state: StateFlow<InstructionsState> = mutable.asStateFlow()

    init {
        load()
    }

    fun retry() {
        if (mutable.value.loading) return
        mutable.update { it.copy(loading = true, loadFailed = false) }
        load()
    }

    private fun load() {
        viewModelScope.launch {
            val result = read()
            mutable.update {
                when (result) {
                    is ServerResult.Ok -> it.copy(loading = false, saved = result.value, draft = result.value.text)
                    is ServerResult.Err -> it.copy(loading = false, loadFailed = true)
                }
            }
        }
    }

    fun setDraft(text: String) {
        if (text.length > SessionDirectory.MAX_INSTRUCTIONS) return
        mutable.update { if (it.saving || it.saved == null) it else it.copy(draft = text) }
    }

    fun setMode(mode: InstructionsMode) = mutable.update { it.copy(mode = mode) }

    fun save() {
        val current = mutable.value
        if (!current.canSave) return
        mutable.update { it.copy(saving = true) }
        viewModelScope.launch {
            val result = save(current.draft)
            mutable.update {
                when (result) {
                    is ServerResult.Ok -> it.copy(
                        saving = false,
                        saved = result.value,
                        draft = result.value.text,
                        notice = if (result.value.pending) InstructionsNotice.QUEUED else InstructionsNotice.SAVED,
                    )
                    is ServerResult.Err -> it.copy(saving = false, notice = InstructionsNotice.SAVE_FAILED)
                }
            }
        }
    }

    fun noticeShown() = mutable.update { it.copy(notice = null) }

    fun back() = mutable.update { if (it.dirty) it.copy(confirmDiscard = true) else it.copy(leave = true) }

    fun keepEditing() = mutable.update { it.copy(confirmDiscard = false) }

    fun discard() = mutable.update { it.copy(confirmDiscard = false, leave = true) }
}
