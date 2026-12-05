package dev.inaki.app.data.outbox

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.inaki.core.outbox.OutboxSender
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/** What the worker needs from the app: built lazily, off the main thread, like the rest. */
interface OutboxHost {
    suspend fun outboxSender(): OutboxSender
}

/**
 * Sends the offline queue once there is network (S10). WorkManager only carries the trigger:
 * the messages themselves stay in the encrypted database.
 */
class OutboxWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val host = applicationContext as OutboxHost
        // A failure here (the database not opening yet) must not drop the queue's schedule.
        val outcome = runCatching { host.outboxSender().drain() }.getOrElse { error ->
            if (error is kotlinx.coroutines.CancellationException) throw error
            OutboxSender.Outcome.RETRY
        }
        return when (outcome) {
            OutboxSender.Outcome.DONE -> Result.success()
            OutboxSender.Outcome.RETRY -> Result.retry()
        }
    }

    companion object {
        private const val NAME = "outbox"

        /**
         * A run going on is followed by another, never cut: cutting it could send a message twice.
         * Otherwise the waiting one is replaced, so a new message does not wait out its backoff.
         */
        fun policyFor(states: List<WorkInfo.State>): ExistingWorkPolicy =
            if (WorkInfo.State.RUNNING in states) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE

        /** Sends the queue as soon as the network allows (see [policyFor]). */
        fun schedule(context: Context, scope: CoroutineScope) {
            scope.launch {
                val manager = WorkManager.getInstance(context)
                val states = manager.getWorkInfosForUniqueWorkFlow(NAME).first().map { it.state }
                val request = OneTimeWorkRequestBuilder<OutboxWorker>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                    .build()
                manager.enqueueUniqueWork(NAME, policyFor(states), request)
            }
        }
    }
}
