package dev.inaki.app.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.inaki.app.data.outbox.AttachmentVault
import dev.inaki.core.journal.JournalEntry
import dev.inaki.core.journal.JournalOutcome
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
import java.time.Instant
import kotlin.test.assertEquals

/** A device on version 4 keeps everything it had and gains the device tools journal. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class JournalMigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "journal-migration-test.db"

    @After
    fun tearDown() {
        context.deleteDatabase(name)
    }

    /** Version 4 exactly as Room exported it (`schemas/.../4.json`), with a server and a queued message. */
    private fun createVersion4() {
        val schema = Json.parseToJsonElement(File("schemas/dev.inaki.app.data.db.InakiDatabase/4.json").readText())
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
            db.execSQL("INSERT INTO outbox (serverId, sessionId, text, createdAt) VALUES ('srv-1', 's1', 'escrito sin red', 5)")
            db.version = 4
        }
    }

    @Test
    fun `version 4 keeps its servers and queue and gains the journal`() = runTest {
        createVersion4()

        val db = Room.databaseBuilder(context, InakiDatabase::class.java, name)
            .addMigrations(*InakiDatabase.MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            assertEquals("Casa", RoomServerRepository(db).get("srv-1")?.alias)
            val outbox = RoomOutbox(db, AttachmentVault(File(context.cacheDir, "vault")))
            assertEquals(listOf("escrito sin red"), outbox.waiting().map { it.text })

            val journal = RoomJournalStore(db)
            assertEquals(emptyList(), journal.entriesSince(Instant.EPOCH))
            journal.insert(
                JournalEntry(
                    at = Instant.parse("2026-12-10T12:00:00Z"),
                    server = "Casa",
                    tool = "send_sms",
                    outcome = JournalOutcome.REFUSED,
                    summary = "Rejected by you",
                    detail = "Hola, llego tarde",
                ),
            )
            assertEquals(listOf("send_sms"), journal.entriesSince(Instant.EPOCH).map { it.tool })
        } finally {
            db.close()
        }
    }
}
