package dev.inaki.app.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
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

/** A device on version 20 keeps what waits to be sent, with its files, still waiting (message-queue). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OutboxOnServerMigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "outbox-on-server-migration-test.db"

    @After
    fun tearDown() {
        context.deleteDatabase(name)
    }

    /** Version 20 exactly as Room exported it, with a message waiting and another refused. */
    private fun createVersion20() {
        val schema = Json.parseToJsonElement(File("schemas/dev.inaki.app.data.db.InakiDatabase/20.json").readText())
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
            listOf("uno", "dos").forEachIndexed { i, text ->
                val failure = if (i == 0) "NULL" else "'no_autenticado'"
                db.execSQL("INSERT INTO outbox (serverId, sessionId, text, createdAt, failure, clientMessageId) VALUES ('srv-1', 's1', '$text', 1, $failure, 'c-$i')")
            }
            db.execSQL("INSERT INTO outbox_files (messageId, position, fileName, mimeType, voice, blob, `key`, size) VALUES (1, 0, 'a.jpg', 'image/jpeg', 0, 'b', x'00', 2)")
            db.version = 20
        }
    }

    @Test
    fun `version 20 keeps its queue and its files`() = runTest {
        createVersion20()

        val db = Room.databaseBuilder(context, InakiDatabase::class.java, name)
            .addMigrations(*InakiDatabase.MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val outbox = RoomOutbox(db, dev.inaki.app.data.outbox.AttachmentVault(File(context.cacheDir, "vault")))
            val rows = outbox.observe("srv-1", "s1").first()

            assertEquals(listOf("uno" to "c-0", "dos" to "c-1"), rows.map { it.text to it.clientMessageId })
            assertEquals(listOf(null, "no_autenticado"), rows.map { it.failure })
            assertEquals(listOf(false to null, false to null), rows.map { it.onServer to it.replaces })
            assertEquals(listOf("a.jpg"), rows.first().files.map { it.name })
            assertEquals(listOf("uno"), outbox.waiting().map { it.text })
        } finally {
            db.close()
        }
    }
}
