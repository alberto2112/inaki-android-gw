package dev.inaki.app.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.inaki.core.api.Message
import dev.inaki.core.servers.SyncMark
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

/** A device on version 16 keeps its messages and its queue, and its copies catch up from the newest page. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChatSyncMigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "chat-sync-migration-test.db"

    @After
    fun tearDown() {
        context.deleteDatabase(name)
    }

    /** Version 16 exactly as Room exported it, with a kept message. */
    private fun createVersion16() {
        val schema = Json.parseToJsonElement(File("schemas/dev.inaki.app.data.db.InakiDatabase/16.json").readText())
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
                "INSERT INTO session_messages (serverId, sessionId, messageId, message) " +
                    "VALUES ('srv-1', 's1', 7, '{\"id\":7,\"role\":\"user\",\"content\":\"hola\"}')",
            )
            listOf("uno", "dos").forEach {
                db.execSQL("INSERT INTO outbox (serverId, sessionId, text, createdAt) VALUES ('srv-1', 's1', '$it', 1)")
            }
            db.version = 16
        }
    }

    @Test
    fun `version 16 keeps its messages and its queue`() = runTest {
        createVersion16()

        val db = Room.databaseBuilder(context, InakiDatabase::class.java, name)
            .addMigrations(*InakiDatabase.MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val cache = RoomMessageCache(db)
            assertEquals(listOf(Message(7, "user", "hola")), cache.recent("srv-1", "s1"))
            assertEquals(SyncMark(newest = 7), cache.mark("srv-1", "s1"))

            val waiting = RoomOutbox(db, dev.inaki.app.data.outbox.AttachmentVault(File(context.cacheDir, "vault"))).waiting()
            assertEquals(listOf("uno", "dos"), waiting.map { it.text })
            val ids = waiting.map { it.clientMessageId }
            assertEquals(2, ids.toSet().size)
            // The server takes 1..64 of these characters.
            assertEquals(true, ids.all { it != null && it.matches(Regex("[A-Za-z0-9_-]{1,64}")) }, ids.toString())
        } finally {
            db.close()
        }
    }
}
