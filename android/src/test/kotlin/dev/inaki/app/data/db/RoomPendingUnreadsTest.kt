package dev.inaki.app.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.inaki.core.servers.PendingUnread
import kotlinx.coroutines.flow.first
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

/** Unread marks set without network: one per session, kept until sent; version 8 migrates to hold them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoomPendingUnreadsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "pending-unreads-test.db"

    @After
    fun tearDown() {
        context.deleteDatabase(name)
    }

    /** Version 8 exactly as Room exported it (`schemas/.../8.json`), with a server and a session. */
    private fun createVersion8() {
        val schema = Json.parseToJsonElement(File("schemas/dev.inaki.app.data.db.InakiDatabase/8.json").readText())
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
            db.version = 8
        }
    }

    private fun open() = Room.databaseBuilder(context, InakiDatabase::class.java, name)
        .addMigrations(*InakiDatabase.MIGRATIONS)
        .allowMainThreadQueries()
        .build()

    @Test
    fun `version 8 keeps its servers and sessions and gains the pending unread marks`() = runTest {
        createVersion8()
        val db = open()
        try {
            assertEquals("Casa", RoomServerRepository(db).get("srv-1")?.alias)
            assertEquals(listOf("Charla"), db.sessionDao().forServer("srv-1").map { it.title })

            val unreads = RoomPendingUnreads(db)
            unreads.put(PendingUnread("srv-1", "s1", true))
            assertEquals(listOf(PendingUnread("srv-1", "s1", true)), unreads.of("srv-1"))
            assertEquals(listOf(PendingUnread("srv-1", "s1", true)), unreads.observe().first())
        } finally {
            db.close()
        }
    }

    @Test
    fun `one mark per session, the last one, dropped only while it is still that state`() = runTest {
        createVersion8()
        val db = open()
        try {
            val unreads = RoomPendingUnreads(db)
            unreads.put(PendingUnread("srv-1", "s1", true))
            unreads.put(PendingUnread("srv-1", "s1", false))
            unreads.put(PendingUnread("srv-1", "s2", true))
            assertEquals(
                listOf(PendingUnread("srv-1", "s1", false), PendingUnread("srv-1", "s2", true)),
                unreads.of("srv-1").sortedBy { it.sessionId },
            )

            unreads.remove(PendingUnread("srv-1", "s1", true))
            assertEquals(2, unreads.of("srv-1").size)

            unreads.remove(PendingUnread("srv-1", "s1", false))
            unreads.clear("srv-1", "s2")
            assertEquals(emptyList(), unreads.of("srv-1"))
        } finally {
            db.close()
        }
    }

    @Test
    fun `forgetting a server forgets its waiting marks`() = runTest {
        createVersion8()
        val db = open()
        try {
            val unreads = RoomPendingUnreads(db)
            unreads.put(PendingUnread("srv-1", "s1", true))

            RoomServerRepository(db).delete("srv-1")

            assertEquals(emptyList(), unreads.of("srv-1"))
        } finally {
            db.close()
        }
    }
}
