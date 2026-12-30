package dev.inaki.app.ui.agents

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Setting and removing an agent's photo on its server, one change at a time. Only for operators. */
class PhotoChange(
    private val scope: CoroutineScope,
    private val isOperator: () -> Boolean,
    /** Uploads the (already shrunk) JPEG, or removes the photo when null, and re-syncs; the error, or null. */
    private val change: suspend (ByteArray?) -> AvatarError?,
) {
    private val _error = MutableStateFlow<AvatarError?>(null)

    /** Why the last change failed; cleared by the next one or [dismissError]. */
    val error: StateFlow<AvatarError?> = _error

    private val _busy = MutableStateFlow(false)

    /** A change is on its way to the server. */
    val busy: StateFlow<Boolean> = _busy

    /**
     * Sets the photo from [jpeg], an image already shrunk to fit the server's cap (see [AvatarLimits]);
     * null means the picked image could not be prepared.
     */
    fun set(jpeg: ByteArray?) = submit(jpeg, unreadable = jpeg == null)

    fun remove() = submit(null, unreadable = false)

    fun dismissError() {
        _error.value = null
    }

    private fun submit(jpeg: ByteArray?, unreadable: Boolean) {
        if (!isOperator() || _busy.value) return
        _error.value = null
        if (unreadable) {
            _error.value = AvatarError.UNREADABLE
            return
        }
        _busy.value = true
        scope.launch {
            try {
                _error.value = change(jpeg)
            } finally {
                _busy.value = false
            }
        }
    }
}
