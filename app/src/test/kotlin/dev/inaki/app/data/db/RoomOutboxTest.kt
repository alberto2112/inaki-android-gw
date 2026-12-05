package dev.inaki.app.data.db

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.inaki.core.servers.Server
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoomOutboxTest {
    private lateinit var db: InakiDatabase
    private lateinit var repo: RoomServerRepository
    private lateinit var outbox: RoomOutbox

    @Before
    fun setUp() = runTest {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), InakiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = RoomServerRepository(db)
        outbox = RoomOutbox(db)
        repo.insert(Server("srv-1", "Casa", "https://a", null, null))
        repo.insert(Server("srv-2", "Oficina", "https://b", null, null))
    }

    @After
    fun tearDown() = db.close()

    /** S10: a queued message is shown in its own session, and waits to be sent oldest first. */
    @Test
    fun `queued messages are kept per session, oldest first`() = runTest {
        outbox.add("srv-1", "s1", "uno", now = 1)
        outbox.add("srv-2", "s9", "otro", now = 2)
        outbox.add("srv-1", "s1", "dos", now = 3)

        assertEquals(listOf("uno", "dos"), outbox.observe("srv-1", "s1").first().map { it.text })
        assertEquals(listOf("uno", "otro", "dos"), outbox.waiting().map { it.text })
    }

    /** S10: a message the server refused for good is shown as failed and no longer sent. */
    @Test
    fun `a failed message is kept but no longer waiting`() = runTest {
        val first = outbox.add("srv-1", "s1", "uno", now = 1)
        outbox.add("srv-1", "s1", "dos", now = 2)

        outbox.fail(first.id, "sesion_no_encontrada")

        assertEquals(listOf("dos"), outbox.waiting().map { it.text })
        assertEquals(listOf("sesion_no_encontrada", null), outbox.observe("srv-1", "s1").first().map { it.failure })
    }

    /** S10: a refused message the person tries again waits to be sent, in its place. */
    @Test
    fun `a failed message tried again waits to be sent`() = runTest {
        val first = outbox.add("srv-1", "s1", "uno", now = 1)
        outbox.add("srv-1", "s1", "dos", now = 2)
        outbox.fail(first.id, "no_autenticado")

        outbox.retry(first.id)

        assertEquals(listOf("uno", "dos"), outbox.waiting().map { it.text })
        assertEquals(listOf(null, null), outbox.observe("srv-1", "s1").first().map { it.failure })
    }

    /** S10: cancelling (or sending) takes it out of the queue. */
    @Test
    fun `a removed message is gone`() = runTest {
        val queued = outbox.add("srv-1", "s1", "uno", now = 1)

        outbox.remove(queued.id)

        assertEquals(emptyList(), outbox.waiting())
    }

    /** S7: removing or unpairing a server drops its queue with the rest of its data. */
    @Test
    fun `a server's queue goes with its account data`() = runTest {
        outbox.add("srv-1", "s1", "uno", now = 1)
        outbox.add("srv-2", "s9", "otro", now = 2)

        repo.clearAccountData("srv-1")
        repo.delete("srv-2")

        assertEquals(emptyList(), outbox.waiting())
    }
}
