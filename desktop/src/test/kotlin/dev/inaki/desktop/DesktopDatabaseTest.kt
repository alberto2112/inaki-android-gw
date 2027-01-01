package dev.inaki.desktop

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import dev.inaki.app.data.db.RoomServerRepository
import dev.inaki.app.data.db.RoomSessionFolders
import dev.inaki.app.data.db.SessionEntity
import dev.inaki.app.data.folders.FolderBook
import dev.inaki.app.data.folders.FolderItem
import dev.inaki.core.servers.Server
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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

    /** Version 1 exactly as Room exported it, with something in every kind of row a person would miss. */
    private fun createVersion1() {
        file.parentFile.mkdirs()
        val schema = Json.parseToJsonElement(File("schemas/dev.inaki.desktop.DesktopDatabase/1.json").readText()).jsonObject.getValue("database").jsonObject
        val connection = BundledSQLiteDriver().open(file.path)
        schema.getValue("entities").jsonArray.map { it.jsonObject }.forEach { entity ->
            val table = entity.getValue("tableName").jsonPrimitive.content
            (listOf(entity) + entity["indices"]?.jsonArray.orEmpty().map { it.jsonObject }).forEach {
                connection.execSQL(it.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
            }
        }
        schema.getValue("setupQueries").jsonArray.forEach { connection.execSQL(it.jsonPrimitive.content) }
        listOf(
            "INSERT INTO servers (id, alias, url) VALUES ('home', 'Home', 'https://home')",
            "INSERT INTO sessions VALUES ('home', 'a', 'atlas', 'persistente', 'Garden', 'c', 'u', 2, 0)",
            "INSERT INTO ephemerals VALUES ('home', 'e', 'atlas', 'Loose', NULL, 1, 1)",
            "INSERT INTO drafts VALUES ('home/a', 'Half written')",
            "INSERT INTO folders VALUES (1, 'Trip', 0, 1)",
            "INSERT INTO folder_items VALUES ('home', 'a', 0, 1)",
            "INSERT INTO folder_items VALUES ('home', 'e', 1, 1)",
            "PRAGMA user_version = 1",
        ).forEach(connection::execSQL)
        connection.close()
    }

    /** folder-sync S6. */
    @Test
    fun `version 1 loses its folders and nothing else`() {
        createVersion1()

        withDatabase { database ->
            val folders = RoomSessionFolders(database) {}
            assertEquals(FolderBook(), folders.observe().first())
            assertEquals(listOf("Garden" to 2), database.sessionDao().observeAll().first().map { it.title to it.unread })
            assertEquals(listOf("Loose"), database.ephemeralDao().observeAll().first().map { it.title })
            assertEquals(listOf(home), RoomServerRepository(database).all())

            folders.create("Trip", FolderItem("home", "a"))
            assertEquals("Trip", folders.observe().first().folderOf(FolderItem("home", "a"))?.name)
        }
        val connection = BundledSQLiteDriver().open(file.path)
        connection.prepare("SELECT text FROM drafts").use { assertTrue(it.step()); assertEquals("Half written", it.getText(0)) }
        connection.close()
    }

    /** SQLite whose answers to [question] wait to be let go. */
    private class SlowDriver(private val question: String, private val real: SQLiteDriver = BundledSQLiteDriver()) : SQLiteDriver by real {
        val asked = CountDownLatch(1)
        val answer = CountDownLatch(1)

        @Volatile
        var closedWhileAnswering = false

        override fun open(fileName: String): SQLiteConnection {
            val connection = real.open(fileName)
            var answering = false
            return object : SQLiteConnection by connection {
                override fun prepare(sql: String): SQLiteStatement {
                    val statement = connection.prepare(sql)
                    if (question !in sql) return statement
                    return object : SQLiteStatement by statement {
                        override fun step(): Boolean {
                            answering = true
                            asked.countDown()
                            answer.await(10, TimeUnit.SECONDS)
                            return statement.step().also { answering = false }
                        }

                        override fun close() {
                            if (answering) closedWhileAnswering = true
                            statement.close()
                        }
                    }
                }

                override fun close() {
                    if (answering) closedWhileAnswering = true
                    connection.close()
                }
            }
        }
    }

    @Test
    fun `closing waits for the answer SQLite is giving`() {
        val driver = SlowDriver("FROM servers")
        val database = DesktopDatabase.open(file, driver)
        val reader = thread { runCatching { runBlocking { RoomServerRepository(database).all() } } }
        assertTrue(driver.asked.await(10, TimeUnit.SECONDS), "nothing was asked")

        val closer = thread { database.close() }
        // Either it waits, or it already took away what is in use.
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (closer.state != Thread.State.WAITING && closer.isAlive && !driver.closedWhileAnswering && System.nanoTime() < deadline) Thread.sleep(5)
        driver.answer.countDown()
        listOf(reader, closer).forEach { it.join(10_000) }

        assertFalse(driver.closedWhileAnswering, "closed under a query")
        assertFalse(reader.isAlive || closer.isAlive, "it never ended")
    }
}
