package dev.inaki.app.data.outbox

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.inaki.core.outbox.OutboxSender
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
         * Sends the queue as soon as the network allows. A run already going is followed by
         * another, never cut: cutting it could send a message twice.
         */
        fun schedule(context: Context) {
            val request = OneTimeWorkRequestBuilder<OutboxWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}
