package dev.inaki.app.devicetools

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** Where a confirmation shows up while the app is not on screen. */
interface ConfirmationNotificationSurface {
    fun show(pending: PendingConfirmation)

    fun cancel(id: Long)
}

/**
 * Keeps the notifications equal to what is pending: with the app on screen the sheet asks
 * and no notification is shown (one that was is dismissed); otherwise every pending
 * request has one, and it goes as soon as the request is answered or gone.
 */
class ConfirmationNotificationSync(
    private val pending: Flow<List<PendingConfirmation>>,
    private val onScreen: Flow<Boolean>,
    private val surface: ConfirmationNotificationSurface,
) {
    suspend fun run() {
        var shown = emptyMap<Long, PendingConfirmation>()
        combine(pending, onScreen) { list, visible -> if (visible) emptyList() else list }.collect { wanted ->
            val next = wanted.associateBy { it.id }
            (shown.keys - next.keys).forEach(surface::cancel)
            (next.keys - shown.keys).forEach { surface.show(next.getValue(it)) }
            shown = next
        }
    }
}
