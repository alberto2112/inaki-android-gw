package dev.inaki.app.devicetools

import dev.inaki.core.devicetools.SmsConfirmation
import dev.inaki.core.devicetools.SmsConfirmationRequest
import dev.inaki.core.devicetools.SmsConfirmer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** One SMS waiting for the person (S9). */
data class PendingSms(val id: Long, val request: SmsConfirmationRequest)

/**
 * Holds the SMS confirmations waiting for an answer. The in-app sheet and the notification
 * both read [pending] and both call [answer]: the first one to answer wins, the other finds
 * the request gone. A request that is cancelled (expired, or the call went away) is removed.
 */
class SmsConfirmationBroker : SmsConfirmer {
    private val ids = AtomicLong()
    private val waiting = ConcurrentHashMap<Long, CompletableDeferred<SmsConfirmation>>()
    private val state = MutableStateFlow<List<PendingSms>>(emptyList())

    val pending: StateFlow<List<PendingSms>> = state.asStateFlow()

    override suspend fun confirm(request: SmsConfirmationRequest): SmsConfirmation {
        val id = ids.incrementAndGet()
        val answer = CompletableDeferred<SmsConfirmation>()
        waiting[id] = answer
        state.update { it + PendingSms(id, request) }
        try {
            return answer.await()
        } finally {
            waiting.remove(id)
            state.update { list -> list.filterNot { it.id == id } }
        }
    }

    /** True when this answer was the one that counted. */
    fun answer(id: Long, result: SmsConfirmation): Boolean = waiting[id]?.complete(result) == true
}
