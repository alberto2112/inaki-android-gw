package dev.inaki.app.data.outbox

import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo
import org.junit.Test
import kotlin.test.assertEquals

class OutboxPolicyTest {
    @Test
    fun `a run going on is followed, never cut`() {
        assertEquals(ExistingWorkPolicy.APPEND_OR_REPLACE, OutboxWorker.policyFor(listOf(WorkInfo.State.RUNNING)))
    }

    @Test
    fun `a run waiting out its backoff is replaced, so the queue is tried now`() {
        assertEquals(ExistingWorkPolicy.REPLACE, OutboxWorker.policyFor(listOf(WorkInfo.State.ENQUEUED)))
        assertEquals(ExistingWorkPolicy.REPLACE, OutboxWorker.policyFor(emptyList()))
        assertEquals(ExistingWorkPolicy.REPLACE, OutboxWorker.policyFor(listOf(WorkInfo.State.SUCCEEDED)))
    }
}
