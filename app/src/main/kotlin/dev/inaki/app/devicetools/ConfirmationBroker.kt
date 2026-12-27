package dev.inaki.app.devicetools

import dev.inaki.core.devicetools.Confirmation
import dev.inaki.core.devicetools.DeviceConfirmationRequest
import dev.inaki.core.devicetools.DeviceConfirmer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** One SMS or capture waiting for the person (S9, capture-tools S4). */
data class PendingConfirmation(val id: Long, val request: DeviceConfirmationRequest)

/**
 * Holds the confirmations waiting for an answer. The in-app sheet and the notification
 * both read [pending] and both call [answer]: the first one to answer wins, the other finds
 * the request gone. A request that is cancelled (expired, or the call went away) is removed.
 */
class ConfirmationBroker : DeviceConfirmer {
    private val ids = AtomicLong()
    private val waiting = ConcurrentHashMap<Long, CompletableDeferred<Confirmation>>()
    private val state = MutableStateFlow<List<PendingConfirmation>>(emptyList())

    val pending: StateFlow<List<PendingConfirmation>> = state.asStateFlow()

    override suspend fun confirm(request: DeviceConfirmationRequest): Confirmation {
        val id = ids.incrementAndGet()
        val answer = CompletableDeferred<Confirmation>()
        waiting[id] = answer
        state.update { it + PendingConfirmation(id, request) }
        try {
            return answer.await()
        } finally {
            waiting.remove(id)
            state.update { list -> list.filterNot { it.id == id } }
        }
    }

    /** True when this answer was the one that counted. */
    fun answer(id: Long, result: Confirmation): Boolean = waiting[id]?.complete(result) == true
}
