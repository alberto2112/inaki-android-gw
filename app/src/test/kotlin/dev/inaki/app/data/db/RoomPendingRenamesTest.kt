package dev.inaki.app.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.inaki.core.servers.PendingRename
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

/** Renames given without network: one per session, kept until sent; version 7 migrates to hold them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoomPendingRenamesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "pending-renames-test.db"

    @After
    fun tearDown() {
        context.deleteDatabase(name)
    }

    /** Version 7 exactly as Room exported it (`schemas/.../7.json`), with a server and a session. */
    private fun createVersion7() {
        val schema = Json.parseToJsonElement(File("schemas/dev.inaki.app.data.db.InakiDatabase/7.json").readText())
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
            db.version = 7
        }
    }

    private fun open() = Room.databaseBuilder(context, InakiDatabase::class.java, name)
        .addMigrations(*InakiDatabase.MIGRATIONS)
        .allowMainThreadQueries()
        .build()

    @Test
    fun `version 7 keeps its servers, sessions and drafts and gains the pending renames`() = runTest {
        createVersion7()
        val db = open()
        try {
            assertEquals("Casa", RoomServerRepository(db).get("srv-1")?.alias)
            assertEquals(listOf("Charla"), db.sessionDao().forServer("srv-1").map { it.title })

            val renames = RoomPendingRenames(db)
            renames.put(PendingRename("srv-1", "s1", "Viaje"))
            assertEquals(listOf(PendingRename("srv-1", "s1", "Viaje")), renames.of("srv-1"))
        } finally {
            db.close()
        }
    }

    @Test
    fun `one rename per session, the last one, dropped only while it is still that title`() = runTest {
        createVersion7()
        val db = open()
        try {
            val renames = RoomPendingRenames(db)
            renames.put(PendingRename("srv-1", "s1", "Viaje"))
            renames.put(PendingRename("srv-1", "s1", "Viaje a Asturias"))
            renames.put(PendingRename("srv-1", "s2", "Compras"))
            assertEquals(
                listOf(PendingRename("srv-1", "s1", "Viaje a Asturias"), PendingRename("srv-1", "s2", "Compras")),
                renames.of("srv-1").sortedBy { it.sessionId },
            )

            renames.remove(PendingRename("srv-1", "s1", "Viaje"))
            assertEquals(2, renames.of("srv-1").size)

            renames.remove(PendingRename("srv-1", "s1", "Viaje a Asturias"))
            renames.clear("srv-1", "s2")
            assertEquals(emptyList(), renames.of("srv-1"))
        } finally {
            db.close()
        }
    }

    @Test
    fun `forgetting a server forgets its waiting renames`() = runTest {
        createVersion7()
        val db = open()
        try {
            val renames = RoomPendingRenames(db)
            renames.put(PendingRename("srv-1", "s1", "Viaje"))

            RoomServerRepository(db).delete("srv-1")

            assertEquals(emptyList(), renames.of("srv-1"))
        } finally {
            db.close()
        }
    }
}
