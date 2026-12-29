package dev.inaki.app.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.inaki.core.api.Message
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

/** A device on version 5 keeps everything it had and gains the offline copy of session messages. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SessionMessagesMigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "session-messages-migration-test.db"

    @After
    fun tearDown() {
        context.deleteDatabase(name)
    }

    /** Version 5 exactly as Room exported it (`schemas/.../5.json`), with a server and a session. */
    private fun createVersion5() {
        val schema = Json.parseToJsonElement(File("schemas/dev.inaki.app.data.db.InakiDatabase/5.json").readText())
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
            db.version = 5
        }
    }

    @Test
    fun `version 5 keeps its servers and sessions and gains the message copy`() = runTest {
        createVersion5()

        val db = Room.databaseBuilder(context, InakiDatabase::class.java, name)
            .addMigrations(*InakiDatabase.MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            assertEquals("Casa", RoomServerRepository(db).get("srv-1")?.alias)
            assertEquals(listOf("s1"), db.sessionDao().forServer("srv-1").map { it.sessionId })

            val cache = RoomMessageCache(db)
            cache.keep("srv-1", "s1", listOf(Message(1, "user", "hola")))
            assertEquals(listOf("hola"), cache.recent("srv-1", "s1").map { it.content })

            val draft = RoomDraftStore(db).session("srv-1", "s1")
            draft.write("sin enviar")
            assertEquals("sin enviar", draft.read())
        } finally {
            db.close()
        }
    }
}
