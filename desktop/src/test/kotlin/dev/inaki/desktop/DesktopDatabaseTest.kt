package dev.inaki.desktop

import dev.inaki.app.data.db.RoomServerRepository
import dev.inaki.app.data.db.SessionEntity
import dev.inaki.core.servers.Server
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails

/** The shared stores on the desktop's SQLite. */
class DesktopDatabaseTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val file by lazy { folder.root.resolve("new/inaki.db") }
    private val home = Server("home", "Home", "https://home", null, null)

    private fun <T> withDatabase(block: suspend (DesktopDatabase) -> T): T = runBlocking {
        val database = DesktopDatabase.open(file)
        try {
            block(database)
        } finally {
            database.close()
        }
    }

    private fun session(server: String, id: String) = SessionEntity(server, id, "atlas", "persistent", null, "c", "u", 0, false)

    @Test
    fun `what is stored is there after opening it again`() {
        withDatabase { RoomServerRepository(it).insert(home) }

        assertEquals(listOf(home), withDatabase { RoomServerRepository(it).observe().first() })
    }

    @Test
    fun `a failed transaction leaves everything as it was`() = withDatabase { database ->
        RoomServerRepository(database).insert(home)
        database.sessionDao().replace("home", listOf(session("home", "a")))

        assertFails { database.sessionDao().replace("home", listOf(session("nowhere", "b"))) }

        assertEquals(listOf("a"), database.sessionDao().observeAll().first().map { it.sessionId })
    }

    @Test
    fun `deleting a server deletes its sessions`() = withDatabase { database ->
        val servers = RoomServerRepository(database)
        servers.insert(home)
        database.sessionDao().replace("home", listOf(session("home", "a")))

        servers.delete("home")

        assertEquals(emptyList(), database.sessionDao().observeAll().first())
    }
}
