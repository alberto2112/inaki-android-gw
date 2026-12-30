package dev.inaki.app.devicetools

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.inaki.app.InakiApplication
import dev.inaki.core.devicetools.SmsListening
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant

/**
 * Puts the SMS received into their sessions when their time comes (listen-sms S6). While the
 * process lives it waits here; [schedule] leaves a worker behind in case it does not.
 */
class SmsDeliveries(
    private val scope: CoroutineScope,
    private val listening: SmsListening,
    private val sendOutbox: () -> Unit,
    private val clock: () -> Instant,
    private val schedule: (Duration) -> Unit,
) {
    private var waiting: Job? = null

    /** Something was received: looks at what is due, now and each time more will be. */
    @Synchronized
    fun kick() {
        waiting?.cancel()
        waiting = scope.launch {
            while (true) {
                val next = once() ?: break
                val wait = Duration.between(clock(), next).coerceAtLeast(Duration.ZERO)
                schedule(wait.plus(WORKER_MARGIN))
                delay(wait.toMillis())
            }
        }
    }

    /** Delivers what is due; when there will be more, if anything waits. */
    suspend fun once(): Instant? = withContext(NonCancellable) { // Cut in between, the outbox would not know it has something to send.
        val delivery = listening.deliver()
        if (delivery.sent) sendOutbox()
        delivery.next
    }

    companion object {
        /** The worker comes after the process's own wait, and usually finds nothing left. */
        private val WORKER_MARGIN = Duration.ofSeconds(10)
    }
}

/** Delivers what waited when Android had stopped the process. */
class SmsDeliveryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        val deliveries = (applicationContext as InakiApplication).graph.await().smsDelivery
        deliveries.once()?.let {
            schedule(applicationContext, Duration.between(Instant.now(), it), ExistingWorkPolicy.APPEND_OR_REPLACE)
        }
        Result.success()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        Result.retry()
    }

    companion object {
        private const val NAME = "sms-delivery"

        fun schedule(context: Context, after: Duration, policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) {
            val request = OneTimeWorkRequestBuilder<SmsDeliveryWorker>().setInitialDelay(after.coerceAtLeast(Duration.ZERO)).build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, policy, request)
        }
    }
}
