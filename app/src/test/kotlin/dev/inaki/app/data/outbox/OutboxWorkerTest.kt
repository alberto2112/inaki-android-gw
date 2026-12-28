package dev.inaki.app.data.outbox

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.SendResult
import dev.inaki.core.api.SendState
import dev.inaki.core.outbox.Outbox
import dev.inaki.core.outbox.OutboxSender
import dev.inaki.core.outbox.QueuedMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import kotlin.test.assertEquals

/** The app as the worker sees it: only the sender it drains. */
class OutboxTestApp : Application(), OutboxHost {
    var result: ApiResult<SendResult> = ApiResult.Ok(SendResult(SendState.STARTED))
    val outbox = ListOutbox()

    override suspend fun outboxSender() = OutboxSender(outbox) { result }
}

class ListOutbox : Outbox {
    val rows = mutableListOf(QueuedMessage(1, "srv", "s1", "hola", 1))

    override fun observe(serverId: String, sessionId: String): Flow<List<QueuedMessage>> = emptyFlow()
    override suspend fun add(
        serverId: String,
        sessionId: String,
        text: String,
        now: Long,
        files: List<dev.inaki.core.api.Upload>,
        voice: dev.inaki.core.api.Upload?,
        clientMessageId: String,
    ): QueuedMessage = error("unused")
    override suspend fun parts(id: Long): dev.inaki.core.outbox.QueuedParts? = null
    override suspend fun waiting() = rows.toList()
    override suspend fun remove(id: Long) {
        rows.removeAll { it.id == id }
    }
    override suspend fun confirm(serverId: String, sessionId: String, clientMessageIds: Collection<String>) = Unit
    override suspend fun fail(id: Long, errorClass: String) = Unit
    override suspend fun retry(id: Long) = Unit
    override suspend fun delivered(serverId: String, sessionId: String, clientMessageIds: Collection<String>) = Unit
    override suspend fun returned(serverId: String, sessionId: String, clientMessageIds: Collection<String>) = false
    override suspend fun returnAll(serverId: String) = false
    override suspend fun forget(serverId: String, sessionId: String) = Unit
    override suspend fun rewrite(id: Long, text: String, clientMessageId: String) = false
    override suspend fun replaced(id: Long) = Unit
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = OutboxTestApp::class)
class OutboxWorkerTest {
    private val app: OutboxTestApp = ApplicationProvider.getApplicationContext()

    /** S10: with the network back the queue empties and the work is done. */
    @Test
    fun `the worker succeeds once the queue is sent`() = runTest {
        val outcome = TestListenableWorkerBuilder<OutboxWorker>(app).build().doWork()

        assertEquals(ListenableWorker.Result.success(), outcome)
        assertEquals(emptyList(), app.outbox.rows)
    }

    /** S10: still unreachable: WorkManager tries again later, nothing is lost. */
    @Test
    fun `the worker retries while a server cannot be reached`() = runTest {
        app.result = ApiResult.NetworkError(IOException("offline"))

        val outcome = TestListenableWorkerBuilder<OutboxWorker>(app).build().doWork()

        assertEquals(ListenableWorker.Result.retry(), outcome)
        assertEquals(1, app.outbox.rows.size)
    }
}
