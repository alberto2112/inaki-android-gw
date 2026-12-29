package dev.inaki.app.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.inaki.core.servers.SessionInstructions
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Each session's instructions kept on the device, sent or waiting; version 9 migrates to hold them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoomSessionInstructionsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "session-instructions-test.db"

    @After
    fun tearDown() {
        context.deleteDatabase(name)
    }

    /** Version 9 exactly as Room exported it (`schemas/.../9.json`), with a server and a session. */
    private fun createVersion9() {
        val schema = Json.parseToJsonElement(File("schemas/dev.inaki.app.data.db.InakiDatabase/9.json").readText())
            .jsonObject.getValue("database").jsonObject
        val file = context.getDatabasePath(name).also { it.parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            schema.getValue("entities").jsonArray.forEach { entity ->
                val table = entity.jsonObject.getValue("tableName").jsonPrimitive.content
                db.execSQL(entity.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                entity.jsonObject["indices"]?.jsonArray?.forEach { index ->
                    db.execSQL(index.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                }
            }
            schema.getValue("setupQueries").jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            db.execSQL("INSERT INTO servers (id, alias, url) VALUES ('srv-1', 'Casa', 'https://a')")
            db.execSQL(
                "INSERT INTO sessions (serverId, sessionId, agentId, kind, title, createdAt, updatedAt, unread, working) " +
                    "VALUES ('srv-1', 's1', 'inaki', 'persistente', 'Charla', 't0', 't1', 2, 0)",
            )
            db.version = 9
        }
    }

    private fun open() = Room.databaseBuilder(context, InakiDatabase::class.java, name)
        .addMigrations(*InakiDatabase.MIGRATIONS)
        .allowMainThreadQueries()
        .build()

    @Test
    fun `version 9 keeps its servers and sessions and gains the session instructions`() = runTest {
        createVersion9()
        val db = open()
        try {
            assertEquals("Casa", RoomServerRepository(db).get("srv-1")?.alias)
            assertEquals(listOf("Charla"), db.sessionDao().forServer("srv-1").map { it.title })

            val book = RoomSessionInstructions(db)
            book.put(SessionInstructions("srv-1", "s1", "Sé breve."))
            assertEquals(SessionInstructions("srv-1", "s1", "Sé breve."), book.get("srv-1", "s1"))
            assertNull(book.get("srv-1", "s2"))
        } finally {
            db.close()
        }
    }

    @Test
    fun `one copy per session, and only the waiting ones are pending`() = runTest {
        createVersion9()
        val db = open()
        try {
            val book = RoomSessionInstructions(db)
            book.put(SessionInstructions("srv-1", "s1", "Vieja"))
            book.put(SessionInstructions("srv-1", "s1", "Nueva", pending = true))
            book.put(SessionInstructions("srv-1", "s2", "Enviada"))

            assertEquals(SessionInstructions("srv-1", "s1", "Nueva", pending = true), book.get("srv-1", "s1"))
            assertEquals(listOf(SessionInstructions("srv-1", "s1", "Nueva", pending = true)), book.pending("srv-1"))
        } finally {
            db.close()
        }
    }

    @Test
    fun `settling touches only the text still waiting`() = runTest {
        createVersion9()
        val db = open()
        try {
            val book = RoomSessionInstructions(db)
            val sent = SessionInstructions("srv-1", "s1", "Primera", pending = true)
            book.put(sent)
            book.put(SessionInstructions("srv-1", "s1", "Segunda", pending = true))

            book.settle(sent, "Primera")
            assertEquals(SessionInstructions("srv-1", "s1", "Segunda", pending = true), book.get("srv-1", "s1"))

            val second = SessionInstructions("srv-1", "s1", "Segunda", pending = true)
            book.settle(second, "Segunda")
            assertEquals(SessionInstructions("srv-1", "s1", "Segunda"), book.get("srv-1", "s1"))

            val third = SessionInstructions("srv-1", "s2", "Tercera", pending = true)
            book.put(third)
            book.settle(third, null)
            assertNull(book.get("srv-1", "s2"))
        } finally {
            db.close()
        }
    }

    @Test
    fun `removing a session or forgetting its server forgets its instructions`() = runTest {
        createVersion9()
        val db = open()
        try {
            val book = RoomSessionInstructions(db)
            book.put(SessionInstructions("srv-1", "s1", "Sé breve."))
            book.put(SessionInstructions("srv-1", "s2", "Otra", pending = true))

            RoomSessionStore(db).remove("srv-1", "s1")
            assertNull(book.get("srv-1", "s1"))

            RoomServerRepository(db).delete("srv-1")
            assertNull(book.get("srv-1", "s2"))
        } finally {
            db.close()
        }
    }
}
