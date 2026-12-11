package dev.inaki.app.devicetools

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** Where a confirmation shows up while the app is not on screen. */
interface SmsNotificationSurface {
    fun show(pending: PendingSms)

    fun cancel(id: Long)
}

/**
 * Keeps the notifications equal to what is pending: with the app on screen the sheet asks
 * and no notification is shown (one that was is dismissed); otherwise every pending
 * request has one, and it goes as soon as the request is answered or gone.
 */
class SmsNotificationSync(
    private val pending: Flow<List<PendingSms>>,
    private val onScreen: Flow<Boolean>,
    private val surface: SmsNotificationSurface,
) {
    suspend fun run() {
        var shown = emptyMap<Long, PendingSms>()
        combine(pending, onScreen) { list, visible -> if (visible) emptyList() else list }.collect { wanted ->
            val next = wanted.associateBy { it.id }
            (shown.keys - next.keys).forEach(surface::cancel)
            (next.keys - shown.keys).forEach { surface.show(next.getValue(it)) }
            shown = next
        }
    }
}
